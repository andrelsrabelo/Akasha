package com.app.leitor.data.reader.epub

import java.io.Closeable

/**
 * Livro de texto refluível servido ao WebView do leitor, capítulo a capítulo.
 * Implementações: [EpubBook] (HTML original do EPUB) e [MuPdfBook] (MOBI/AZW3/FB2 convertidos em HTML).
 * Aqui fica o que é comum: índice de texto, progresso, busca e títulos de capítulo.
 */
abstract class ReflowBook : Closeable {
    var title: String = ""
        protected set
    var language: String = ""
        protected set
    /** Leitura da direita para a esquerda (mangás e obras orientais). */
    var rtl: Boolean = false
        protected set
    var toc: List<TocEntry> = emptyList()
        protected set

    abstract val chapterCount: Int

    /** Caminho do capítulo dentro de `https://book.local/epub/`. */
    abstract fun chapterPath(chapter: Int): String

    /** Bytes de um capítulo ou recurso (CSS, imagem, fonte do livro). */
    abstract fun read(path: String): ByteArray?

    /** Índice do capítulo servido em [path], ou -1 se for um recurso. */
    abstract fun chapterOf(path: String): Int

    /** Servir como XHTML estrito (EPUB) ou HTML tolerante (conversões). */
    abstract fun isXhtml(chapter: Int): Boolean

    /** Texto puro de cada capítulo, para busca e progresso (I/O). */
    protected abstract fun extractTexts(): List<String>

    /** Texto puro de cada capítulo (preenchido em [indexText]). */
    private var texts: List<String> = emptyList()
    /** Peso de cada capítulo no progresso (nº de caracteres; capítulos só com imagem contam um pouco). */
    private var weights: IntArray = IntArray(0)
    private val totalWeight: Long get() = weights.sumOf { it.toLong() }.coerceAtLeast(1)

    /** Páginas "virtuais" (~1500 caracteres) usadas no progresso compartilhado com o app Web. */
    val virtualPages: Int get() = ((totalWeight + CHARS_PER_PAGE - 1) / CHARS_PER_PAGE).toInt().coerceAtLeast(1)

    /** Extrai o texto de todos os capítulos (I/O; chame fora da main thread). */
    fun indexText() {
        val list = extractTexts()
        texts = list
        weights = IntArray(list.size) { list[it].length.coerceAtLeast(MIN_CHAPTER_WEIGHT) }
    }

    /** Progresso global 0..1 de uma posição. */
    fun progression(chapter: Int, offset: Int): Float {
        if (weights.isEmpty()) return 0f
        val c = chapter.coerceIn(0, weights.size - 1)
        val before = (0 until c).sumOf { weights[it].toLong() }
        val textLen = texts.getOrNull(c)?.length ?: 0
        val within = if (textLen > 0) offset.coerceIn(0, textLen).toFloat() / textLen * weights[c] else 0f
        return ((before + within) / totalWeight).coerceIn(0f, 1f)
    }

    /** Inverso de [progression]. */
    fun locate(progression: Float): BookLocator {
        if (weights.isEmpty()) return BookLocator(0)
        var target = progression.coerceIn(0f, 1f) * totalWeight
        for (c in weights.indices) {
            if (target <= weights[c] || c == weights.size - 1) {
                val textLen = texts.getOrNull(c)?.length ?: 0
                val frac = if (weights[c] > 0) (target / weights[c]).coerceIn(0f, 1f) else 0f
                return BookLocator(c, (frac * textLen).toInt())
            }
            target -= weights[c]
        }
        return BookLocator(0)
    }

    fun textAt(chapter: Int, offset: Int, length: Int): String {
        val t = texts.getOrNull(chapter) ?: return ""
        val s = offset.coerceIn(0, t.length)
        return t.substring(s, (s + length).coerceAtMost(t.length)).replace(WS, " ").trim()
    }

    /** Título do capítulo pelo sumário (a entrada mais próxima antes dele). */
    fun chapterTitle(chapter: Int): String =
        toc.lastOrNull { it.chapter in 0..chapter }?.title ?: "Capítulo ${chapter + 1}"

    /** Busca sem diferenciar maiúsculas nem acentos. */
    fun search(query: String, limit: Int = 300): List<SearchHit> {
        val q = EpubBook.fold(query.trim())
        if (q.length < 2) return emptyList()
        val out = ArrayList<SearchHit>()
        for ((c, text) in texts.withIndex()) {
            val folded = EpubBook.fold(text)
            var from = 0
            var occurrence = 0
            while (true) {
                val i = folded.indexOf(q, from)
                if (i < 0) break
                val s = (i - 60).coerceAtLeast(0)
                val e = (i + q.length + 80).coerceAtMost(text.length)
                val prefix = if (s > 0) "…" else ""
                val snippet = prefix + text.substring(s, e).replace(WS, " ").trim() + if (e < text.length) "…" else ""
                // Posição do termo dentro do snippet já compactado (aproximada para o realce).
                val lead = prefix.length + text.substring(s, i).replace(WS, " ").trimStart().length
                out += SearchHit(c, occurrence, snippet, lead, q.length)
                occurrence++
                from = i + q.length
                if (out.size >= limit) return out
            }
        }
        return out
    }

    companion object {
        const val CHARS_PER_PAGE = 1500L
        private const val MIN_CHAPTER_WEIGHT = 300
        private val WS = Regex("\\s+")
    }
}
