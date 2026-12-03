package com.app.leitor.ui.screens.reader.book

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.app.leitor.data.local.datastore.BookFont
import com.app.leitor.data.local.datastore.BookPrefs
import com.app.leitor.data.local.datastore.BookTheme
import com.app.leitor.data.local.datastore.ColumnsPref
import com.app.leitor.data.local.datastore.DirectionPref
import com.app.leitor.data.local.datastore.OrientationPref
import com.app.leitor.data.local.datastore.PresetSlot
import com.app.leitor.data.local.datastore.TextAlignPref
import kotlin.math.roundToInt

/** Ajustes do leitor de livros em abas: Texto, Tema, Layout e Controles. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookSettingsSheet(
    vm: BookReaderViewModel,
    prefs: BookPrefs,
    brightness: Float,
    initialTab: Int,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(initialTab) }
    // Enquanto um slider é arrastado o painel fica translúcido ("espiada") para ver o texto mudando.
    val dragging = remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (dragging.value) 0.35f else 0.96f, label = "sheetAlpha")
    // Fechou com prévia não gravada (ex.: arrastando): o leitor volta ao que está salvo.
    DisposableEffect(Unit) { onDispose { vm.endPreview() } }
    // Folha baixa e sem escurecer: o texto atrás continua visível e muda ao vivo com os ajustes.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        scrimColor = Color.Transparent,
        containerColor = BottomSheetDefaults.ContainerColor.copy(alpha = alpha),
    ) {
        PrimaryTabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
            listOf("Texto", "Tema", "Layout", "Controles").forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
            }
        }
        CompositionLocalProvider(LocalSliderDragging provides dragging) { Column(
            Modifier.fillMaxWidth().height(360.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (tab) {
                0 -> TextTab(vm, prefs)
                1 -> ThemeTab(vm, prefs, brightness)
                2 -> LayoutTab(vm, prefs)
                else -> ControlsTab(vm, prefs)
            }
            Spacer(Modifier.height(24.dp))
        } }
    }
}

/** Sinaliza ao painel que um slider está sendo arrastado (para ficar translúcido). */
private val LocalSliderDragging = staticCompositionLocalOf<MutableState<Boolean>?> { null }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextTab(vm: BookReaderViewModel, p: BookPrefs) {
    Label("Fonte")
    BookFont.entries.groupBy { it.group }.forEach { (group, fonts) ->
        Text(group, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fonts.forEach { f ->
                FilterChip(
                    selected = p.font == f,
                    onClick = { vm.updatePrefs { it.copy(font = f) } },
                    label = {
                        Text(
                            f.label,
                            fontFamily = when (f) {
                                BookFont.PUBLISHER -> FontFamily.Default
                                BookFont.SYSTEM_SANS, BookFont.NOTO_SANS, BookFont.LEXEND, BookFont.ATKINSON, BookFont.OPEN_DYSLEXIC -> FontFamily.SansSerif
                                else -> FontFamily.Serif
                            },
                        )
                    },
                )
            }
        }
    }
    Text(
        "Fontes do Google Fonts e OpenDyslexic são baixadas na primeira escolha e ficam salvas para ler offline.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    SliderRow("Tamanho", p.fontSize.toFloat(), 60f..250f, steps = 18, format = { "${it.roundToInt()}%" }, onPreview = { v -> vm.previewPrefs { it.copy(fontSize = v.roundToInt()) } }) { v ->
        vm.updatePrefs { it.copy(fontSize = v.roundToInt()) }
    }

    Label("Espessura")
    Choices(
        listOf(0 to "Livro", 300 to "Leve", 400 to "Normal", 500 to "Média", 600 to "Semi", 700 to "Negrito"),
        p.fontWeight,
    ) { w -> vm.updatePrefs { it.copy(fontWeight = w) } }
    Text("Funciona melhor com fontes baixadas (têm vários pesos).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    OptionalSlider("Entrelinhas", p.lineHeight, 1.0f..2.5f, steps = 14, off = 0f, offLabel = "Livro", default = 1.5f, format = { "%.1fx".format(it) }, onPreview = { v -> vm.previewPrefs { it.copy(lineHeight = v) } }) { v ->
        vm.updatePrefs { it.copy(lineHeight = v) }
    }
    OptionalSlider("Espaço entre parágrafos", p.paragraphSpacing, 0f..2f, steps = 19, off = -1f, offLabel = "Livro", default = 0.6f, format = { "%.1f em".format(it) }, onPreview = { v -> vm.previewPrefs { it.copy(paragraphSpacing = v) } }) { v ->
        vm.updatePrefs { it.copy(paragraphSpacing = v) }
    }
    SliderRow("Espaço entre palavras", p.wordSpacing, 0f..1f, steps = 19, format = { "%.2f em".format(it) }, onPreview = { v -> vm.previewPrefs { it.copy(wordSpacing = v) } }) { v ->
        vm.updatePrefs { it.copy(wordSpacing = v) }
    }
    SliderRow("Espaço entre letras", p.letterSpacing, 0f..0.3f, steps = 29, format = { "%.2f em".format(it) }, onPreview = { v -> vm.previewPrefs { it.copy(letterSpacing = v) } }) { v ->
        vm.updatePrefs { it.copy(letterSpacing = v) }
    }

    Label("Alinhamento")
    Choices(TextAlignPref.entries.map { it to it.label }, p.textAlign) { a -> vm.updatePrefs { it.copy(textAlign = a) } }
    SwitchRow("Hifenização", "Quebra palavras no fim da linha (melhor com justificado)", p.hyphenate) { v ->
        vm.updatePrefs { it.copy(hyphenate = v) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeTab(vm: BookReaderViewModel, p: BookPrefs, brightness: Float) {
    Label("Tema de leitura")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BookTheme.entries.forEach { t ->
            val (bg, fg) = swatch(t)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { vm.updatePrefs { it.copy(theme = t) } }) {
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(bg)
                        .border(if (p.theme == t) 3.dp else 1.dp, if (p.theme == t) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.5f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Text("Aa", color = fg, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif) }
                Text(t.label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }

    Label("Brilho")
    SwitchRow("Automático", "Usa o brilho do sistema", brightness < 0f) { auto -> vm.setBrightness(if (auto) -1f else 0.5f) }
    if (brightness >= 0f) {
        SliderRow("Nível", brightness, 0.02f..1f, steps = 0, format = { "${(it * 100).roundToInt()}%" }, live = true) { vm.setBrightness(it) }
    }

    Label("Temas salvos")
    Text(
        "Aplique ou salve a aparência atual (tema, fonte, tamanho, espessura, entrelinhas e brilho).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    PresetSlot.labels.forEach { (slot, label) ->
        val preset = p.presets[slot] ?: return@forEach
        val (bg, fg) = swatch(preset.theme)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.Center) {
                Text("Aa", color = fg, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${preset.theme.label} · ${preset.font.label} · ${preset.fontSize}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { vm.savePreset(slot) }) { Text("Salvar") }
            OutlinedButton(onClick = { vm.applyPreset(slot) }) { Text("Aplicar") }
        }
    }
}

@Composable
private fun LayoutTab(vm: BookReaderViewModel, p: BookPrefs) {
    Label("Modo de leitura")
    Choices(listOf(false to "Páginas", true to "Rolagem contínua"), p.scroll) { s -> vm.updatePrefs { it.copy(scroll = s) } }
    SliderRow("Margens laterais", p.marginHorizontal.toFloat(), 0f..72f, steps = 17, format = { "${it.roundToInt()} dp" }, onPreview = { v -> vm.previewPrefs { it.copy(marginHorizontal = v.roundToInt()) } }) { v ->
        vm.updatePrefs { it.copy(marginHorizontal = v.roundToInt()) }
    }
    SliderRow("Margens superior e inferior", p.marginVertical.toFloat(), 4f..80f, steps = 18, format = { "${it.roundToInt()} dp" }, onPreview = { v -> vm.previewPrefs { it.copy(marginVertical = v.roundToInt()) } }) { v ->
        vm.updatePrefs { it.copy(marginVertical = v.roundToInt()) }
    }
    Label("Colunas")
    Choices(ColumnsPref.entries.map { it to it.label }, p.columns) { c -> vm.updatePrefs { it.copy(columns = c) } }
    Text(
        "Auto usa duas colunas lado a lado em telas grandes na horizontal. Só no modo páginas.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Label("Sentido de leitura")
    Choices(DirectionPref.entries.map { it to it.label }, p.direction) { d -> vm.updatePrefs { it.copy(direction = d) } }
    Label("Orientação da tela")
    Choices(OrientationPref.entries.map { it to it.label }, p.orientation) { o -> vm.updatePrefs { it.copy(orientation = o) } }
    SwitchRow("Animação ao virar a página", null, p.animations) { v -> vm.updatePrefs { it.copy(animations = v) } }
}

@Composable
private fun ControlsTab(vm: BookReaderViewModel, p: BookPrefs) {
    SwitchRow("Virar com toque nas laterais", "Toque no centro mostra/oculta os controles", p.tapToTurn) { v ->
        vm.updatePrefs { it.copy(tapToTurn = v) }
    }
    SwitchRow("Virar com botões de volume", null, p.volumeKeys) { v -> vm.updatePrefs { it.copy(volumeKeys = v) } }
    Text(
        "Teclado: setas, Page Up/Down e espaço também viram a página. Deslizar para os lados sempre funciona no modo páginas.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Label("Rodapé durante a leitura")
    SwitchRow("Barra de progresso", "Capítulo, página e porcentagem", p.showProgress) { v -> vm.updatePrefs { it.copy(showProgress = v) } }
    SwitchRow("Hora", null, p.showClock) { v -> vm.updatePrefs { it.copy(showClock = v) } }
    SwitchRow("Bateria", null, p.showBattery) { v -> vm.updatePrefs { it.copy(showBattery = v) } }
}

// ------------------------------------------------------------------ Componentes

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

/**
 * Slider que só grava ao soltar (evita uma escrita no DataStore a cada passo), exceto se [live].
 * Com [onPreview], cada passo é mostrado na hora no texto (sem gravar) enquanto arrasta.
 */
@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    format: (Float) -> String,
    live: Boolean = false,
    onPreview: ((Float) -> Unit)? = null,
    onChange: (Float) -> Unit,
) {
    var local by remember(value) { mutableFloatStateOf(value) }
    val dragging = LocalSliderDragging.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(format(local), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = local.coerceIn(range),
            onValueChange = {
                dragging?.value = true
                if (it != local) {
                    local = it
                    if (live) onChange(it) else onPreview?.invoke(it)
                }
            },
            onValueChangeFinished = {
                dragging?.value = false
                if (!live) onChange(local)
            },
            valueRange = range,
            steps = steps,
        )
    }
}

/** Slider com opção "do livro" (valor [off]). */
@Composable
private fun OptionalSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    off: Float,
    offLabel: String,
    default: Float,
    format: (Float) -> String,
    onPreview: ((Float) -> Unit)? = null,
    onChange: (Float) -> Unit,
) {
    val isOff = value == off
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            FilterChip(selected = isOff, onClick = { onChange(if (isOff) default else off) }, label = { Text(offLabel) })
        }
        if (!isOff) SliderRow("", value, range, steps, format, onPreview = onPreview, onChange = onChange)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
