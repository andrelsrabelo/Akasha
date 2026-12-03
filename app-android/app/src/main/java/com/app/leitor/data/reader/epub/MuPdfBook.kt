package com.app.leitor.data.reader.epub

import com.app.leitor.data.reader.PageSourceFactory
import com.app.leitor.data.reader.ReaderException
import com.app.leitor.data.reader.ReaderOrigin
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Outline
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.StructuredTextWalker
import java.io.Closeable
import java.io.File

/**
 * MOBI, AZW/AZW3 (sem DRM), PRC e FB2 convertidos em capítulos HTML para o leitor de livros.
 *
 * O MuPDF diagrama o livro em "páginas" muito altas (quebras de capítulo do livro viram páginas
 * novas), e cada página vira um capítulo: o texto estruturado é percorrido e reescrito como
 * parágrafos/títulos com negrito e itálico; imagens são salvas em disco. A conversão roda uma
 * vez por livro e fica em `cacheDir/books/{arquivo}` (o original nunca é copiado em claro).
 */
class MuPdfBook private constructor(
    private val doc: Document,
    private val owner: Closeable,
    private val dir: File,
) : ReflowBook() {
    private val lock = Any()
    private var pages = 0
    /** Âncoras do sumário em cada capítulo: id -> posição vertical na página do MuPDF. */
    private val anchors = HashMap<Int, MutableList<Pair<String, Float>>>()

    override val chapterCount: Int get() = pages
    override fun chapterPath(chapter: Int) = "chapter/$chapter.html"
    override fun isXhtml(chapter: Int) = false

    override fun chapterOf(path: String): Int =
        CHAPTER.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0 until pages } ?: -1

    override fun read(path: String): ByteArray? {
        val c = chapterOf(path)
        if (c >= 0) return htmlFile(c).takeIf { it.isFile }?.readBytes() ?: synchronized(lock) { convert(c) }.toByteArray()
        if (path.startsWith("img/")) {
            val f = File(dir, path.removePrefix("img/"))
            if (f.parentFile == dir && f.isFile) return f.readBytes()
        }
        return null
    }

    private fun htmlFile(c: Int) = File(dir, "c$c.html")
    private val marker get() = File(dir, "v$VERSION-$pages.done")

    /** Converte tudo na primeira abertura; depois só lê o HTML em cache. */
    override fun extractTexts(): List<String> {
        val cached = marker.isFile
        val list = (0 until pages).map { c ->
            val html = if (cached && htmlFile(c).isFile) htmlFile(c).readText() else synchronized(lock) { convert(c) }
            EpubBook.htmlToText(html)
        }
        if (!cached) marker.writeText("ok")
        return list
    }

    override fun close() {
        synchronized(lock) { runCatching { doc.destroy() } }
        runCatching { owner.close() }
    }

    // ------------------------------------------------------------------ Conversão

    private fun setup() = synchronized(lock) {
        if (!doc.isReflowable) throw ReaderException("Este arquivo não é um livro de texto.")
        doc.layout(PAGE_WIDTH, PAGE_HEIGHT, BASE_EM)
        pages = doc.countPages()
        if (pages <= 0) throw ReaderException("Nenhum texto encontrado neste livro.")
        title = runCatching { doc.getMetaData(Document.META_INFO_TITLE) }.getOrNull().orEmpty().trim()
        loadToc()
    }

    private fun loadToc() {
        val out = ArrayList<TocEntry>()
        fun walk(items: Array<Outline>?, level: Int) {
            items ?: return
            for (o in items) {
                val title = o.title?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                val page = runCatching { doc.pageNumberFromLocation(doc.resolveLink(o)) }.getOrDefault(-1)
                if (title.isNotEmpty() && page in 0 until pages) {
                    val y = runCatching { doc.resolveLinkDestination(o).y }.getOrDefault(0f)
                    val id = if (y > 2f) "toc${out.size}" else null
                    if (id != null) anchors.getOrPut(page) { ArrayList() } += id to y
                    out += TocEntry(title, page, id, level)
                }
                walk(o.down, level + 1)
            }
        }
        runCatching { walk(doc.loadOutline(), 0) }
        toc = out
    }

    /** Reescreve a página [c] do MuPDF como HTML simples e grava em cache. */
    private fun convert(c: Int): String {
        val sb = StringBuilder(64 * 1024)
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"/><title>").append(esc(title)).append("</title>")
            .append("<style>p{margin:0 0 .5em;text-indent:1.2em}h2{margin:1.2em 0 .6em;text-indent:0}")
            .append("img{display:block;margin:1em auto}</style></head><body>")
        val pending = anchors[c].orEmpty().sortedBy { it.second }.toMutableList()
        var imageIndex = 0
        val page = doc.loadPage(c)
        try {
            val st = page.toStructuredText("preserve-images")
            try {
                st.walk(object : StructuredTextWalker {
                    private val para = StringBuilder()
                    private var bold = false
                    private var italic = false
                    private var sizeSum = 0f
                    private var chars = 0
                    private var blockLeft = 0f
                    private var blockRight = 0f
                    private var paraTop = 0f
                    private var line = StringBuilder()
                    private var lineLeft = 0f
                    private var lineRight = 0f
                    private var lastLineShort = false
                    private val fontStyle = HashMap<String, Int>()

                    fun anchorsUpTo(y: Float) {
                        while (pending.isNotEmpty() && pending[0].second <= y + 2f) {
                            sb.append("<span id=\"").append(pending.removeAt(0).first).append("\"></span>")
                        }
                    }

                    fun closeStyles(to: StringBuilder) {
                        if (italic) to.append("</i>")
                        if (bold) to.append("</b>")
                        bold = false
                        italic = false
                    }

                    fun flushParagraph() {
                        val text = para.toString().trim()
                        if (text.isNotEmpty()) {
                            anchorsUpTo(paraTop)
                            val heading = chars > 0 && sizeSum / chars >= BASE_EM * 1.25f && text.length < 300
                            val tag = if (heading) "h2" else "p"
                            sb.append('<').append(tag).append('>').append(text).append("</").append(tag).append(">\n")
                        }
                        para.setLength(0)
                        sizeSum = 0f
                        chars = 0
                    }

                    override fun beginTextBlock(bbox: Rect, wmode: Int) {
                        flushParagraph()
                        blockLeft = bbox.x0
                        blockRight = bbox.x1
                        paraTop = bbox.y0
                        lastLineShort = false
                    }

                    override fun endTextBlock() = flushParagraph()

                    override fun beginLine(bbox: Rect, wmode: Int, dir: Point) {
                        line = StringBuilder()
                        lineLeft = bbox.x0
                        lineRight = bbox.x1
                        // Nova linha recuada ou depois de uma linha curta = novo parágrafo.
                        if (para.isNotEmpty() && (lastLineShort || lineLeft > blockLeft + BASE_EM * 0.8f)) {
                            flushParagraph()
                            paraTop = bbox.y0
                        }
                    }

                    override fun endLine() {
                        closeStyles(line)
                        val text = line.toString()
                        if (text.isNotBlank()) {
                            if (para.isNotEmpty() && !para.endsWith("-") && !para.endsWith(" ")) para.append(' ')
                            para.append(text.trim())
                        }
                        lastLineShort = lineRight < blockRight - BASE_EM * 3f
                    }

                    override fun onChar(c: Int, origin: Point, font: Font, size: Float, q: Quad, argb: Int, flags: Int, bidi: Int) {
                        if (c == 0xAD) return
                        val style = fontStyle.getOrPut(font.name ?: "") {
                            (if (font.isBold) 1 else 0) or (if (font.isItalic) 2 else 0)
                        }
                        val b = style and 1 != 0
                        val i = style and 2 != 0
                        if (b != bold || i != italic) {
                            closeStyles(line)
                            if (b) line.append("<b>")
                            if (i) line.append("<i>")
                            bold = b
                            italic = i
                        }
                        when (c) {
                            '<'.code -> line.append("&lt;")
                            '>'.code -> line.append("&gt;")
                            '&'.code -> line.append("&amp;")
                            else -> line.appendCodePoint(c)
                        }
                        if (c > 32) {
                            sizeSum += size
                            chars++
                        }
                    }

                    override fun onImageBlock(bbox: Rect, transform: Matrix, image: Image) {
                        flushParagraph()
                        anchorsUpTo(bbox.y0)
                        val name = saveImage(c, imageIndex++, image) ?: return
                        sb.append("<img src=\"../img/").append(name).append("\" alt=\"\"/>\n")
                    }

                    override fun onVector(bbox: Rect, info: StructuredTextWalker.VectorInfo, argb: Int) = Unit
                    override fun beginStruct(standard: String?, raw: String?, index: Int) = Unit
                    override fun endStruct() = Unit
                })
            } finally {
                st.destroy()
            }
        } finally {
            page.destroy()
        }
        pending.forEach { sb.append("<span id=\"").append(it.first).append("\"></span>") }
        sb.append("</body></html>")
        val html = sb.toString()
        runCatching { htmlFile(c).writeText(html) }
        return html
    }

    private fun saveImage(chapter: Int, index: Int, image: Image): String? = runCatching {
        val pix = image.toPixmap()
        try {
            val name = "i${chapter}_$index." + if (pix.alpha) "png" else "jpg"
            val f = File(dir, name)
            if (!f.isFile) {
                if (pix.alpha) pix.saveAsPNG(f.path) else pix.saveAsJPEG(f.path, 85)
            }
            name
        } finally {
            pix.destroy()
        }
    }.getOrNull()

    companion object {
        private const val VERSION = 1
        /** Página larga e muito alta: parágrafos quase sem quebra de linha e capítulos inteiros por página. */
        private const val PAGE_WIDTH = 1400f
        private const val PAGE_HEIGHT = 40_000f
        private const val BASE_EM = 12f
        private val CHAPTER = Regex("chapter/(\\d+)\\.html")

        private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        /**
         * Abre o livro. [cacheRoot] guarda as conversões (mantém os 3 livros mais recentes).
         * Em erro, fecha a origem.
         */
        fun open(origin: ReaderOrigin, format: String, cacheRoot: File, key: String): MuPdfBook {
            try {
                val doc = PageSourceFactory.openDocument(origin.channel(), format.lowercase())
                val dir = File(cacheRoot, key.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)).apply { mkdirs() }
                dir.setLastModified(System.currentTimeMillis())
                cacheRoot.listFiles { f -> f.isDirectory && f != dir }
                    ?.sortedByDescending { it.lastModified() }?.drop(2)
                    ?.forEach { it.deleteRecursively() }
                val book = MuPdfBook(doc, origin, dir)
                try {
                    book.setup()
                } catch (e: Throwable) {
                    book.close()
                    throw e
                }
                return book
            } catch (e: ReaderException) {
                runCatching { origin.close() }
                throw e
            } catch (e: Throwable) {
                runCatching { origin.close() }
                throw ReaderException("Não foi possível abrir este ${format.uppercase()}. O arquivo pode estar corrompido ou ter DRM.", e)
            }
        }
    }
}
