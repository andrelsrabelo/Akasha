package com.app.leitor.ui.screens.reader.book

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.BrightnessMedium
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.leitor.data.local.datastore.BookTheme
import com.app.leitor.data.local.datastore.OrientationPref
import com.app.leitor.data.local.db.entity.AnnotationEntity

private val PanelColor = Color(0xE6101218)

/** Leitor de livros EPUB: texto refluível com tipografia, temas, anotações, busca e consulta. */
@Composable
fun BookReaderScreen(onBack: () -> Unit, vm: BookReaderViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val prefs by vm.bookPrefs.collectAsStateWithLifecycle()
    val brightness by vm.brightness.collectAsStateWithLifecycle()
    val annotations by vm.annotations.collectAsStateWithLifecycle()
    val series by vm.series.collectAsStateWithLifecycle()
    val lookup by vm.lookup.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as Activity
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { vm.onBackground() }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { vm.onForeground() }

    var controls by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<BookSheet?>(null) }
    var noteFor by remember { mutableStateOf<Selection?>(null) }
    var tapped by remember { mutableStateOf<AnnotationEntity?>(null) }

    val theme = prefs.theme
    val bg = Color(theme.background)
    val fg = Color(theme.text)
    val rtl = vm.effectiveRtl(prefs)

    // ---- Eventos do leitor ----
    LaunchedEffect(Unit) {
        vm.events.collect { e ->
            when (e) {
                BookEvent.ToggleControls -> controls = !controls
                is BookEvent.OpenUrl -> runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                is BookEvent.HighlightTapped -> tapped = e.annotation
                is BookEvent.Message -> Toast.makeText(context, e.text, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- Tela: colunas automáticas dependem da largura/orientação ----
    val config = LocalConfiguration.current
    LaunchedEffect(config.screenWidthDp, config.orientation) {
        vm.onScreenChanged(config.screenWidthDp, config.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    // ---- Imersivo, tela ligada, brilho e orientação (restaurados ao sair) ----
    val view = LocalView.current
    val window = activity.window
    val insets = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(controls) {
        if (controls) insets.show(WindowInsetsCompat.Type.systemBars())
        else {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(theme.dark) { insets.isAppearanceLightStatusBars = false }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            insets.show(WindowInsetsCompat.Type.systemBars())
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LaunchedEffect(brightness) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (brightness < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else brightness
        }
    }
    LaunchedEffect(prefs.orientation) {
        activity.requestedOrientation = when (prefs.orientation) {
            OrientationPref.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            OrientationPref.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            OrientationPref.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    Box(Modifier.fillMaxSize().background(bg)) {
        when {
            ui.error != null -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(ui.error!!, color = fg, textAlign = TextAlign.Center)
                Button(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) { Text("Voltar") }
            }

            ui.loading -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val p = ui.downloadProgress
                Text(if (p != null) "Baixando livro…" else "Abrindo livro…", color = fg, style = MaterialTheme.typography.titleMedium)
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
                else CircularProgressIndicator(Modifier.padding(top = 16.dp))
            }

            else -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    BookPage(
                        vm = vm,
                        background = bg,
                        volumeKeys = prefs.volumeKeys,
                        rtl = rtl,
                        onSelection = { action, sel ->
                            when (action) {
                                SelectionAction.HIGHLIGHT -> vm.addHighlight(sel)
                                SelectionAction.NOTE -> noteFor = sel
                                SelectionAction.DEFINE -> vm.startLookup(sel, LookupMode.DEFINE)
                                SelectionAction.TRANSLATE -> vm.startLookup(sel, LookupMode.TRANSLATE)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (ui.chapterLoading) {
                        Box(Modifier.fillMaxSize().background(bg), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = fg.copy(alpha = 0.5f), modifier = Modifier.size(28.dp))
                        }
                    }
                }
                if (prefs.showProgress || prefs.showClock || prefs.showBattery) {
                    ReadingFooter(ui, prefs.showProgress, prefs.showClock, prefs.showBattery, fg.copy(alpha = 0.55f))
                }
            }
        }

        // ---- Barra superior ----
        // HUD da pinça (Plano §5): percentual da fonte no centro enquanto os dedos se movem.
        val pinch by vm.pinchPercent.collectAsStateWithLifecycle()
        pinch?.let { pct ->
            Text(
                "$pct%",
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
        val ready = !ui.loading && ui.error == null
        AnimatedVisibility(
            visible = controls && ready,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            val bookmarked = vm.bookmarksOnPage(annotations, ui).isNotEmpty()
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tile(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar", onClick = onBack)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(ui.title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ui.chapterTitle, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Tile(Icons.Outlined.Search, "Buscar no livro") { sheet = BookSheet.SEARCH }
                Tile(
                    if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    "Marcar página",
                    Modifier.padding(start = 6.dp),
                    active = bookmarked,
                    onClick = vm::toggleBookmark,
                )
                Tile(Icons.AutoMirrored.Outlined.List, "Sumário e anotações", Modifier.padding(start = 6.dp)) { sheet = BookSheet.CONTENTS }
            }
        }

        // ---- Painel inferior ----
        AnimatedVisibility(
            visible = controls && ready,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            var dragging by remember { mutableStateOf<Float?>(null) }
            Column(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(8.dp)
                    .clip(RoundedCornerShape(24.dp)).background(PanelColor)
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tile(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Capítulo anterior") { if (rtl) vm.nextChapter() else vm.prevChapter() }
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        val shown = dragging ?: ui.progression
                        Slider(
                            value = if (rtl) 1f - shown else shown,
                            onValueChange = { dragging = if (rtl) 1f - it else it },
                            onValueChangeFinished = { dragging?.let(vm::seekTo); dragging = null },
                            modifier = Modifier.height(28.dp),
                        )
                        Text(
                            "${(shown * 100).toInt()}% · pág. ${if (dragging != null) (shown * ui.virtualTotal).toInt().coerceAtLeast(1) else ui.virtualPage} de ${ui.virtualTotal}",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Tile(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Próximo capítulo") { if (rtl) vm.prevChapter() else vm.nextChapter() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(Icons.Outlined.FormatSize, "Texto", Modifier.weight(1f)) { sheet = BookSheet.SETTINGS_TEXT }
                    Chip(Icons.Outlined.Palette, "Tema", Modifier.weight(1f)) { sheet = BookSheet.SETTINGS_THEME }
                    Chip(Icons.Outlined.BrightnessMedium, if (brightness < 0f) "Auto" else "${(brightness * 100).toInt()}%", Modifier.weight(1f)) { sheet = BookSheet.SETTINGS_THEME }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Alterna na hora entre virar páginas e rolagem contínua.
                    Chip(
                        if (prefs.scroll) Icons.Outlined.SwapVert else Icons.Outlined.SwapHoriz,
                        if (prefs.scroll) "Rolagem" else "Páginas",
                        Modifier.weight(1f),
                    ) { vm.updatePrefs { it.copy(scroll = !it.scroll) } }
                    Chip(Icons.AutoMirrored.Outlined.List, "Layout", Modifier.weight(1f)) { sheet = BookSheet.SETTINGS_LAYOUT }
                    val fav = series?.inCollection == true
                    Chip(if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (fav) "Na coleção" else "Coleção", Modifier.weight(1f)) { vm.toggleFavorite() }
                }
                if (ui.fontDownloading) {
                    Text("Baixando fonte…", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }

    // ---- Folhas e diálogos ----
    when (val s = sheet) {
        BookSheet.SETTINGS_TEXT, BookSheet.SETTINGS_THEME, BookSheet.SETTINGS_LAYOUT ->
            BookSettingsSheet(vm, prefs, brightness, initialTab = s.tab, onDismiss = { sheet = null })
        BookSheet.CONTENTS -> ContentsSheet(vm, annotations, ui.chapter, onDismiss = { sheet = null }, onEdit = { tapped = it })
        BookSheet.SEARCH -> SearchSheet(vm, onDismiss = { sheet = null })
        null -> Unit
    }

    noteFor?.let { sel ->
        NoteDialog(
            title = "Nova nota",
            quote = sel.text,
            initial = "",
            onDismiss = { noteFor = null },
            onSave = { note -> vm.addHighlight(sel, note = note); noteFor = null },
        )
    }

    tapped?.let { a ->
        HighlightSheet(
            vm = vm,
            annotation = annotations.firstOrNull { it.id == a.id } ?: a,
            onDismiss = { tapped = null },
        )
    }

    lookup?.let { LookupSheet(vm, it, onDismiss = vm::closeLookup) }
}

enum class BookSheet(val tab: Int) { SETTINGS_TEXT(0), SETTINGS_THEME(1), SETTINGS_LAYOUT(2), CONTENTS(0), SEARCH(0) }

/** Rodapé discreto durante a leitura: capítulo, progresso, hora e bateria. */
@Composable
private fun ReadingFooter(ui: BookUi, progress: Boolean, clock: Boolean, battery: Boolean, color: Color) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(java.time.LocalTime.now()) }
    var level by remember { mutableIntStateOf(-1) }
    LaunchedEffect(clock, battery) {
        val bm = context.getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager
        while (true) {
            now = java.time.LocalTime.now()
            level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            kotlinx.coroutines.delay(30_000)
        }
    }
    Row(
        Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val style = MaterialTheme.typography.labelSmall
        Text(
            if (progress) ui.chapterTitle else "",
            color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (progress) {
            Text(
                "${ui.page + 1}/${ui.pages} · ${(ui.progression * 100).toInt()}%",
                color = color, style = style, modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (clock) Text("%02d:%02d".format(now.hour, now.minute), color = color, style = style)
            if (battery && level in 0..100) {
                Text("  $level%", color = color, style = style)
                Icon(Icons.Outlined.BatteryStd, null, tint = color, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun Tile(icon: ImageVector, description: String, modifier: Modifier = Modifier, active: Boolean = false, onClick: () -> Unit) {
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
private fun Chip(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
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

internal fun swatch(theme: BookTheme) = Color(theme.background) to Color(theme.text)
