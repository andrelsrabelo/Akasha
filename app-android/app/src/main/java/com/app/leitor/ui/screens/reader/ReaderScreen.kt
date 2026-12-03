package com.app.leitor.ui.screens.reader

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.BrightnessMedium
import androidx.compose.material.icons.outlined.ChromeReaderMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.leitor.data.local.datastore.ReadingMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(onBack: () -> Unit, vm: ReaderViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (ui is ReaderUi.Book) {
        com.app.leitor.ui.screens.reader.book.BookReaderScreen(onBack = onBack)
        return
    }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val current by vm.currentIndex.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()
    val series by vm.series.collectAsStateWithLifecycle()
    val annotations by vm.annotations.collectAsStateWithLifecycle()

    var controls by remember { mutableStateOf(true) }
    var menuOpen by remember { mutableStateOf(false) }
    var brightnessOpen by remember { mutableStateOf(false) }
    var noteOpen by remember { mutableStateOf(false) }
    var listOpen by remember { mutableStateOf(false) }
    var resetOpen by remember { mutableStateOf(false) }
    var seek by remember { mutableStateOf<SeekRequest?>(null) }
    // Em segundo plano a composição das páginas é descartada (solta os Bitmaps) e refeita ao voltar.
    var active by remember { mutableStateOf(true) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { active = false; vm.onBackground() }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { active = true; vm.onForeground() }
    var nonce by remember { mutableIntStateOf(0) }

    fun goTo(index: Int, animate: Boolean) {
        nonce++
        seek = SeekRequest(index, animate, nonce)
    }

    // ---- Modo imersivo, tela ligada e brilho (restaurados ao sair) ----
    val view = LocalView.current
    val window = (LocalContext.current as Activity).window
    val insets = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(controls) {
        if (controls) insets.show(WindowInsetsCompat.Type.systemBars())
        else {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            insets.show(WindowInsetsCompat.Type.systemBars())
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    val brightness = settings?.readerBrightness ?: -1f
    LaunchedEffect(brightness) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (brightness < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else brightness
        }
    }

    val mode = settings?.readingMode ?: ReadingMode.LTR
    val rtl = mode == ReadingMode.RTL

    fun handleTap(zone: TapZone) {
        val count = (ui as? ReaderUi.Ready)?.pageCount ?: return
        if (zone == TapZone.CENTER) { controls = !controls; return }
        var delta = if (zone == TapZone.LEFT) -1 else 1
        if (rtl) delta = -delta
        goTo((current + delta).coerceIn(0, count - 1), animate = true)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (val state = ui) {
            is ReaderUi.Loading -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (state.progress != null) "Baixando edição…" else "Abrindo edição…",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (state.progress != null) {
                    LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
                } else {
                    CircularProgressIndicator(Modifier.padding(top = 16.dp))
                }
            }

            ReaderUi.Book -> Unit

            is ReaderUi.Error -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(state.message, color = Color.White, textAlign = TextAlign.Center)
                Button(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) { Text("Voltar") }
            }

            is ReaderUi.Ready -> if (settings != null && active) {
                // key(mode): trocar o modo recria o leitor já na página atual.
                androidx.compose.runtime.key(mode, state.version) {
                    val start = vm.currentIndex.value
                    if (mode == ReadingMode.WEBTOON) {
                        WebtoonReader(vm, state.pageCount, start, seek, onTap = { controls = !controls })
                    } else {
                        PagerReader(vm, state.pageCount, start, rtl, seek, onTap = ::handleTap)
                    }
                }
            }
        }

        // ---- Barra superior ----
        val ready = ui as? ReaderUi.Ready
        AnimatedVisibility(
            visible = controls && ready != null,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            val count = ready?.pageCount ?: 1
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ControlTile(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar", onClick = onBack)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                        Text(
                            "Página ${current + 1} de $count" + (series?.title?.let { " · $it" } ?: ""),
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                val bookmarked = annotations.any { it.page == current + 1 && it.isBookmark }
                ControlTile(
                    if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    "Marcar página",
                    active = bookmarked,
                    onClick = vm::toggleBookmark,
                )
                ControlTile(Icons.Outlined.LightMode, "Brilho", Modifier.padding(start = 6.dp)) { brightnessOpen = true }
                Box(Modifier.padding(start = 6.dp)) {
                    ControlTile(Icons.Outlined.Tune, "Mais opções") { menuOpen = true }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        val fav = series?.inCollection == true
                        DropdownMenuItem(
                            text = { Text(if (fav) "Remover da coleção" else "Adicionar à coleção") },
                            leadingIcon = { Icon(if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null) },
                            onClick = { menuOpen = false; vm.toggleFavorite() },
                        )
                        DropdownMenuItem(
                            text = { Text("Anotação desta página…") },
                            leadingIcon = { Icon(Icons.Outlined.StickyNote2, null) },
                            onClick = { menuOpen = false; noteOpen = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Marcadores e notas (${annotations.size})") },
                            leadingIcon = { Icon(Icons.Outlined.Bookmarks, null) },
                            onClick = { menuOpen = false; listOpen = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Resetar leitura") },
                            leadingIcon = { Icon(Icons.Outlined.RestartAlt, null) },
                            onClick = { menuOpen = false; resetOpen = true },
                        )
                    }
                }
            }
        }

        // ---- Painel inferior: navegação, modo de leitura, ajustes e status ----
        AnimatedVisibility(
            visible = controls && ready != null,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val count = ready?.pageCount ?: 1
            var dragging by remember { mutableStateOf<Float?>(null) }
            // RTL: slider espelhado (início do slider = última página).
            val shown = dragging ?: (if (rtl) (count - 1 - current) else current).toFloat()
            Column(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(8.dp)
                    .clip(RoundedCornerShape(24.dp)).background(PanelColor)
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val shownPage = (if (rtl) count - 1 - shown.toInt() else shown.toInt()) + 1
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ControlTile(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Página à esquerda") { handleTap(TapZone.LEFT) }
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        if (count > 1) {
                            Slider(
                                value = shown,
                                onValueChange = { dragging = it },
                                onValueChangeFinished = {
                                    dragging?.let { v -> goTo(if (rtl) count - 1 - v.toInt() else v.toInt(), animate = false) }
                                    dragging = null
                                },
                                valueRange = 0f..(count - 1).toFloat(),
                                modifier = Modifier.height(28.dp),
                            )
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (rtl) "Pg $count" else "Pg 01", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
                            Text(
                                "$shownPage / $count",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f),
                            )
                            Text(if (rtl) "Pg 01" else "Pg $count", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    ControlTile(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Página à direita") { handleTap(TapZone.RIGHT) }
                }

                // Modo de leitura (segmentado).
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.4f)).padding(4.dp),
                ) {
                    listOf(
                        Triple(ReadingMode.LTR, "HQ", Icons.Outlined.ChromeReaderMode),
                        Triple(ReadingMode.RTL, "Mangá", Icons.Outlined.SwapHoriz),
                        Triple(ReadingMode.WEBTOON, "Webtoon", Icons.Outlined.SwapVert),
                    ).forEach { (m, label, icon) ->
                        val on = m == mode
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable { vm.setMode(m) }.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }

                // Ajustes rápidos.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickChip(
                        Icons.Outlined.BrightnessMedium,
                        if (brightness < 0f) "Auto" else "${(brightness * 100).toInt()}%",
                    ) { brightnessOpen = true }
                    if (ready?.reflowable == true) {
                        QuickChip(Icons.Outlined.TextDecrease, "A−") { vm.changeFontSize(-0.1f) }
                        QuickChip(Icons.Outlined.TextIncrease, "A+") { vm.changeFontSize(0.1f) }
                    }
                    QuickChip(Icons.Outlined.Bookmarks, "Notas (${annotations.size})", Modifier.weight(1f)) { listOpen = true }
                }

                // Status: hora, % lido e bateria.
                ReaderStatusRow(percent = ((current + 1) * 100 / count.coerceAtLeast(1)))
            }
        }
    }

    // ---- Diálogos ----
    if (brightnessOpen) {
        AlertDialog(
            onDismissRequest = { brightnessOpen = false },
            title = { Text("Brilho") },
            text = {
                Column {
                    Slider(
                        value = if (brightness < 0f) 0.5f else brightness,
                        onValueChange = vm::setBrightness,
                        valueRange = 0.05f..1f,
                    )
                    TextButton(onClick = { vm.setBrightness(-1f) }) { Text("Automático (sistema)") }
                }
            },
            confirmButton = { TextButton(onClick = { brightnessOpen = false }) { Text("OK") } },
        )
    }

    if (resetOpen) {
        AlertDialog(
            onDismissRequest = { resetOpen = false },
            title = { Text("Resetar leitura?") },
            text = { Text("Esta edição volta a ficar como não lida e o leitor vai para a primeira página. Leituras concluídas continuam no calendário.") },
            confirmButton = {
                TextButton(onClick = { resetOpen = false; vm.resetReading(); goTo(0, animate = false) }) {
                    Text("Resetar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { resetOpen = false }) { Text("Cancelar") } },
        )
    }

    if (noteOpen) {
        val page = current + 1
        val existing = annotations.firstOrNull { it.page == page && !it.isBookmark }
        var text by remember(page) { mutableStateOf(existing?.note.orEmpty()) }
        AlertDialog(
            onDismissRequest = { noteOpen = false },
            title = { Text("Anotação — página $page") },
            text = {
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            },
            confirmButton = { TextButton(onClick = { vm.saveNote(text); noteOpen = false }) { Text("Salvar") } },
            dismissButton = { TextButton(onClick = { noteOpen = false }) { Text("Cancelar") } },
        )
    }

    if (listOpen) {
        ModalBottomSheet(onDismissRequest = { listOpen = false }) {
            Text("Marcadores e notas", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            if (annotations.isEmpty()) {
                Text("Nada por aqui ainda.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            }
            LazyColumn(Modifier.padding(bottom = 24.dp)) {
                items(annotations.sortedBy { it.page }, key = { it.id }) { a ->
                    Row(
                        Modifier.fillMaxWidth().clickable { goTo(a.page - 1, animate = false); listOpen = false }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (a.isBookmark) Icons.Filled.Bookmark else Icons.Outlined.StickyNote2, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text("Página ${a.page}", style = MaterialTheme.typography.titleMedium)
                            if (a.note.isNotBlank()) Text(a.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { vm.deleteAnnotation(a) }) { Icon(Icons.Outlined.Delete, "Excluir") }
                    }
                }
            }
        }
    }
}

private val PanelColor = Color(0xE6101218)

/** Botão quadrado arredondado dos controles do leitor. */
@Composable
private fun ControlTile(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
            .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = if (active) MaterialTheme.colorScheme.primary else Color.White)
    }
}

@Composable
private fun QuickChip(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp), maxLines = 1)
    }
}

/** Hora, % lido e bateria (atualiza a cada 30 s enquanto os controles estão visíveis). */
@Composable
private fun ReaderStatusRow(percent: Int) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(java.time.LocalTime.now()) }
    var battery by remember { mutableIntStateOf(-1) }
    LaunchedEffect(Unit) {
        val bm = context.getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager
        while (true) {
            now = java.time.LocalTime.now()
            battery = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            kotlinx.coroutines.delay(30_000)
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Schedule, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
        Text(
            "%02d:%02d".format(now.hour, now.minute),
            color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(start = 4.dp),
        )
        Text(
            "$percent% LIDO",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        if (battery in 0..100) {
            Text("$battery%", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium)
            Icon(Icons.Outlined.BatteryStd, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(start = 2.dp).size(16.dp))
        }
    }
}
