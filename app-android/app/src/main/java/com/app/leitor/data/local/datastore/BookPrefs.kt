package com.app.leitor.data.local.datastore

import kotlinx.serialization.Serializable

/** Temas de leitura dos livros (fundo, texto, links). */
enum class BookTheme(val label: String, val background: Long, val text: Long, val link: Long, val dark: Boolean) {
    LIGHT("Claro", 0xFFFFFFFF, 0xFF1C1C1E, 0xFF1F5FBF, false),
    IVORY("Marfim", 0xFFFBF7EC, 0xFF2D2A26, 0xFF7A4B12, false),
    SEPIA("Sépia", 0xFFF1E4C9, 0xFF5B4636, 0xFF8A4B16, false),
    SOFT_GRAY("Cinza suave", 0xFFDADBD6, 0xFF2B2C2A, 0xFF2D5A8C, false),
    DARK_GRAY("Cinza escuro", 0xFF2E2F33, 0xFFD9D7D2, 0xFF9DBEF0, true),
    DARK("Escuro", 0xFF16171B, 0xFFE3E1DC, 0xFF8FB4F5, true),
    BLACK("Preto (AMOLED)", 0xFF000000, 0xFFC9C7C2, 0xFF8FB4F5, true),
}

/** Fontes oferecidas no leitor. [google] = família no Google Fonts (baixada sob demanda e guardada offline). */
enum class BookFont(
    val label: String,
    val css: String?,
    val google: String? = null,
    val axes: String = "",
    val group: String,
) {
    PUBLISHER("Padrão do livro", null, group = "Livro"),
    LITERATA("Literata", "'Literata', serif", "Literata", "ital,wght@0,300;0,400;0,600;0,700;1,400;1,700", "Serifadas"),
    LORA("Lora", "'Lora', serif", "Lora", "ital,wght@0,400;0,500;0,600;0,700;1,400;1,700", "Serifadas"),
    MERRIWEATHER("Merriweather", "'Merriweather', serif", "Merriweather", "ital,wght@0,300;0,400;0,700;1,400;1,700", "Serifadas"),
    SYSTEM_SERIF("Serif do sistema", "serif", group = "Serifadas"),
    NOTO_SANS("Noto Sans", "'Noto Sans', sans-serif", "Noto Sans", "ital,wght@0,300;0,400;0,600;0,700;1,400;1,700", "Sem serifa"),
    SYSTEM_SANS("Sans do sistema", "sans-serif", group = "Sem serifa"),
    OPEN_DYSLEXIC("OpenDyslexic", "'OpenDyslexic', sans-serif", group = "Acessibilidade"),
    LEXEND("Lexend", "'Lexend', sans-serif", "Lexend", "wght@300;400;600;700", "Acessibilidade"),
    ATKINSON("Atkinson Hyperlegible", "'Atkinson Hyperlegible', sans-serif", "Atkinson Hyperlegible", "ital,wght@0,400;0,700;1,400;1,700", "Acessibilidade"),
    ;

    /** Precisa baixar arquivos de fonte (as do sistema e a do livro não). */
    val downloadable: Boolean get() = google != null || this == OPEN_DYSLEXIC
}

enum class TextAlignPref(val label: String) { PUBLISHER("Livro"), LEFT("Esquerda"), JUSTIFY("Justificado"), CENTER("Centro") }
enum class ColumnsPref(val label: String) { AUTO("Auto"), ONE("1 coluna"), TWO("2 colunas") }
enum class DirectionPref(val label: String) { AUTO("Do livro"), LTR("Esq. → dir."), RTL("Dir. → esq.") }
enum class OrientationPref(val label: String) { AUTO("Livre"), PORTRAIT("Retrato"), LANDSCAPE("Paisagem") }

/** Aparência salva para dia, noite ou baixa visão. */
@Serializable
data class ReadingPreset(
    val theme: BookTheme,
    val font: BookFont,
    val fontSize: Int,
    val fontWeight: Int,
    val lineHeight: Float,
    /** -1 = brilho do sistema. */
    val brightness: Float,
)

object PresetSlot {
    const val DAY = "day"
    const val NIGHT = "night"
    const val LOW_VISION = "low_vision"
    val labels = linkedMapOf(DAY to "Dia", NIGHT to "Noite", LOW_VISION to "Baixa visão")
}

/** Preferências do leitor de livros (EPUB). Guardadas como JSON no DataStore. */
@Serializable
data class BookPrefs(
    val font: BookFont = BookFont.LITERATA,
    /** % do tamanho base. */
    val fontSize: Int = 100,
    /** 0 = do livro; 300..800. */
    val fontWeight: Int = 0,
    /** 0 = do livro; 1.0..2.5. */
    val lineHeight: Float = 1.5f,
    /** em; -1 = do livro. */
    val paragraphSpacing: Float = -1f,
    /** em. */
    val wordSpacing: Float = 0f,
    /** em. */
    val letterSpacing: Float = 0f,
    val textAlign: TextAlignPref = TextAlignPref.PUBLISHER,
    val hyphenate: Boolean = true,
    val theme: BookTheme = BookTheme.SEPIA,
    val scroll: Boolean = false,
    /** dp. */
    val marginHorizontal: Int = 24,
    /** dp. */
    val marginVertical: Int = 28,
    val columns: ColumnsPref = ColumnsPref.AUTO,
    val direction: DirectionPref = DirectionPref.AUTO,
    val orientation: OrientationPref = OrientationPref.AUTO,
    val animations: Boolean = true,
    val tapToTurn: Boolean = true,
    val volumeKeys: Boolean = false,
    val showProgress: Boolean = true,
    val showClock: Boolean = true,
    val showBattery: Boolean = true,
    /** Idioma de destino da tradução. */
    val translateTarget: String = "pt",
    val presets: Map<String, ReadingPreset> = DEFAULT_PRESETS,
) {
    fun toPreset(brightness: Float) = ReadingPreset(theme, font, fontSize, fontWeight, lineHeight, brightness)

    fun withPreset(p: ReadingPreset) =
        copy(theme = p.theme, font = p.font, fontSize = p.fontSize, fontWeight = p.fontWeight, lineHeight = p.lineHeight)

    companion object {
        val DEFAULT_PRESETS = mapOf(
            PresetSlot.DAY to ReadingPreset(BookTheme.IVORY, BookFont.LITERATA, 100, 0, 1.5f, -1f),
            PresetSlot.NIGHT to ReadingPreset(BookTheme.DARK, BookFont.LITERATA, 100, 0, 1.6f, 0.2f),
            PresetSlot.LOW_VISION to ReadingPreset(BookTheme.BLACK, BookFont.ATKINSON, 160, 600, 1.8f, -1f),
        )
    }
}
