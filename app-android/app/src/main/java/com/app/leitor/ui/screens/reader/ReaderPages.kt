package com.app.leitor.ui.screens.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.distinctUntilChanged

enum class TapZone { LEFT, CENTER, RIGHT }

/** Pedido de navegação vindo de slider/toque/anotações. [nonce] garante reação a pedidos repetidos. */
data class SeekRequest(val index: Int, val animate: Boolean, val nonce: Int)

sealed interface PageResult {
    data object Loading : PageResult
    data object Failed : PageResult
    data class Loaded(val bitmap: Bitmap) : PageResult
}

@Composable
private fun pageResult(vm: ReaderViewModel, index: Int): State<PageResult> =
    produceState<PageResult>(
        initialValue = vm.peekPage(index)?.let { PageResult.Loaded(it) } ?: PageResult.Loading,
        key1 = index,
    ) {
        value = vm.loadPage(index)?.let { PageResult.Loaded(it) } ?: PageResult.Failed
    }

private fun zoneOf(x: Float, width: Int): TapZone = when {
    x < width * 0.3f -> TapZone.LEFT
    x > width * 0.7f -> TapZone.RIGHT
    else -> TapZone.CENTER
}

// ------------------------------------------------------------------ Página única (LTR / RTL)

@Composable
fun PagerReader(
    vm: ReaderViewModel,
    pageCount: Int,
    startIndex: Int,
    rtl: Boolean,
    seek: SeekRequest?,
    onTap: (TapZone) -> Unit,
) {
    val state = rememberPagerState(initialPage = startIndex) { pageCount }
    var zoomed by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        snapshotFlow { state.currentPage }.distinctUntilChanged().collect { vm.onPageChanged(it) }
    }
    LaunchedEffect(seek) {
        seek?.let {
            val target = it.index.coerceIn(0, pageCount - 1)
            if (it.animate) state.animateScrollToPage(target) else state.scrollToPage(target)
        }
    }

    HorizontalPager(
        state = state,
        reverseLayout = rtl, // RTL (mangá): próxima página à esquerda
        userScrollEnabled = !zoomed,
        beyondViewportPageCount = 1,
        key = { it },
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        val result by pageResult(vm, page)
        ZoomablePage(
            result = result,
            onZoomedChange = { if (state.currentPage == page) zoomed = it },
            onTap = onTap,
            loadHiRes = { vm.loadPageHiRes(page) },
        )
    }
}

/** Página com pinch-to-zoom, pan e duplo toque inteligente. */
@Composable
fun ZoomablePage(
    result: PageResult,
    onZoomedChange: (Boolean) -> Unit,
    onTap: (TapZone) -> Unit,
    loadHiRes: (suspend () -> Bitmap?)? = null,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val zoomed = scale > 1.01f
    LaunchedEffect(zoomed) { onZoomedChange(zoomed) }
    DisposableEffect(Unit) { onDispose { onZoomedChange(false) } }

    // Página dupla (mais larga que alta) com zoom > 2x: troca por uma versão 2x maior só enquanto durar
    // o zoom (Plano §8.3). Fora do cache; some ao tirar o zoom ou sair da página, para poupar RAM.
    var hiRes by remember { mutableStateOf<Bitmap?>(null) }
    val base = (result as? PageResult.Loaded)?.bitmap
    val wantHiRes = loadHiRes != null && base != null && base.width > base.height && scale > 2f
    LaunchedEffect(wantHiRes) {
        if (wantHiRes && hiRes == null) hiRes = loadHiRes?.invoke()?.takeIf { it.width > base!!.width }
    }
    LaunchedEffect(zoomed) { if (!zoomed) hiRes = null }

    fun clamp(o: Offset, s: Float, box: IntSize): Offset {
        val maxX = (box.width * s - box.width) / 2f
        val maxY = (box.height * s - box.height) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    val bmp = (result as? PageResult.Loaded)?.bitmap
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(bmp) {
                detectTapGestures(
                    onTap = { onTap(zoneOf(it.x, size.width)) },
                    onDoubleTap = { pos ->
                        if (scale > 1.05f) {
                            scale = 1f; offset = Offset.Zero
                        } else {
                            // Duplo toque inteligente: em página "estreita" (barras laterais) preenche a largura;
                            // senão aproxima 2.5x no ponto tocado.
                            val boxAspect = size.width.toFloat() / size.height
                            val imgAspect = bmp?.let { it.width.toFloat() / it.height }
                            val target = if (imgAspect != null && imgAspect < boxAspect * 0.9f)
                                (boxAspect / imgAspect).coerceIn(1.6f, 3.5f) else 2.5f
                            val c = Offset(pos.x - size.width / 2f, pos.y - size.height / 2f)
                            scale = target
                            offset = clamp(c * (1f - target), target, size)
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        // Só captura o gesto com 2+ dedos ou já com zoom; senão o pager rola normalmente.
                        if (pressed > 1 || scale > 1.01f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            val c = if (centroid.isSpecified) Offset(centroid.x - size.width / 2f, centroid.y - size.height / 2f) else Offset.Zero
                            val ratio = newScale / scale
                            offset = clamp(c - (c - offset) * ratio + pan, newScale, size)
                            scale = newScale
                            if (scale <= 1.01f) { scale = 1f; offset = Offset.Zero }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x; translationY = offset.y
            },
        contentAlignment = Alignment.Center,
    ) {
        when (result) {
            PageResult.Loading -> CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            PageResult.Failed -> Text("Falha ao carregar a página", color = MaterialTheme.colorScheme.onSurfaceVariant)
            is PageResult.Loaded -> {
                val shown = hiRes ?: result.bitmap
                val image = remember(shown) { shown.asImageBitmap() }
                Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

// ------------------------------------------------------------------ Webtoon (rolagem vertical contínua)

@Composable
fun WebtoonReader(
    vm: ReaderViewModel,
    pageCount: Int,
    startIndex: Int,
    seek: SeekRequest?,
    onTap: () -> Unit,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = startIndex)
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    val aspects = remember { HashMap<Int, Float>() }

    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.firstOrNull { it.offset <= center && it.offset + it.size >= center }?.index
                ?: listState.firstVisibleItemIndex
        }.distinctUntilChanged().collect { vm.onPageChanged(it) }
    }
    LaunchedEffect(seek) {
        seek?.let { listState.scrollToItem(it.index.coerceIn(0, pageCount - 1)) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1.05f) { scale = 1f; offsetX = 0f } else scale = 2f
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed > 1) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            scale = (scale * zoom).coerceIn(1f, 3f)
                            val maxX = size.width * (scale - 1f) / 2f
                            offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                            if (scale <= 1.01f) { scale = 1f; offsetX = 0f }
                            event.changes.forEach { if (it.positionChanged()) it.consume() } // 2 dedos não rolam a lista
                        } else if (scale > 1.01f) {
                            // 1 dedo com zoom: pan horizontal; a rolagem vertical segue para a lista.
                            val maxX = size.width * (scale - 1f) / 2f
                            offsetX = (offsetX + event.calculatePan().x).coerceIn(-maxX, maxX)
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offsetX },
    ) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(pageCount, key = { it }) { index ->
                val result by pageResult(vm, index)
                when (val r = result) {
                    is PageResult.Loaded -> {
                        aspects[index] = r.bitmap.width.toFloat() / r.bitmap.height
                        val image = remember(r.bitmap) { r.bitmap.asImageBitmap() }
                        Image(image, contentDescription = null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
                    }
                    else -> Box(
                        modifier = Modifier.fillMaxWidth().aspectRatio(aspects[index] ?: 0.7f),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (r is PageResult.Failed) Text("Falha ao carregar a página", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
