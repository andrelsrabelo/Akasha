package com.app.leitor.data.reader.epub

import android.util.Xml
import com.app.leitor.data.reader.ReaderException
import com.app.leitor.data.reader.ReaderOrigin
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import org.xmlpull.v1.XmlPullParser
import java.io.Closeable
import java.net.URLDecoder
import java.text.Normalizer

/** Capítulo do spine (ordem de leitura). [path] = caminho dentro do ZIP. */
data class SpineItem(val path: String, val mediaType: String)

/** Item do sumário. [chapter] = índice no spine; [anchor] = id dentro do capítulo. */
data class TocEntry(val title: String, val chapter: Int, val anchor: String?, val level: Int)

data class SearchHit(val chapter: Int, val occurrence: Int, val snippet: String, val matchStart: Int, val matchLength: Int)

/**
 * Posição num EPUB: capítulo + deslocamento em caracteres do texto do `<body>`
 * (mesma contagem de `Range.toString()` no WebView). Destaques usam [offset]..[end].
 */
@Serializable
data class BookLocator(val chapter: Int, val offset: Int = 0, val end: Int = -1) {
    fun encode(): String = LocatorJson.encodeToString(serializer(), this)

    companion object {
        fun decode(raw: String?): BookLocator? =
            raw?.takeIf { it.isNotBlank() }?.let { runCatching { LocatorJson.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

private val LocatorJson = Json { ignoreUnknownKeys = true }

/**
 * EPUB lido sob demanda direto do ZIP (commons-compress sobre o canal da origem: arquivo, SAF
 * ou partições criptografadas). Só o texto dos capítulos fica em memória (para busca e progresso).
 */
class EpubBook private constructor(
    private val zip: ZipFile,
    private val owner: Closeable,
) : ReflowBook() {
    private val lock = Any()
    private val entries: Map<String, ZipArchiveEntry> = zip.entries.asSequence().filter { !it.isDirectory }.associateBy { it.name }
    private val entriesLower: Map<String, ZipArchiveEntry> = entries.mapKeys { it.key.lowercase() }

    lateinit var spine: List<SpineItem>
        private set

    override val chapterCount: Int get() = spine.size

    override fun chapterPath(chapter: Int): String = spine[chapter].path

    override fun isXhtml(chapter: Int): Boolean {
        val p = spine.getOrNull(chapter)?.path ?: return false
        return !p.endsWith(".html", true) && !p.endsWith(".htm", true)
    }

    /** Lê uma entrada inteira (capítulos, CSS, imagens: arquivos pequenos dentro do EPUB). */
    override fun read(path: String): ByteArray? {
        val entry = entryFor(path) ?: return null
        if (entry.size > MAX_ENTRY_BYTES) return null
        return synchronized(lock) { zip.getInputStream(entry).use { it.readBytes() } }
    }

    private fun entryFor(path: String): ZipArchiveEntry? = entries[path] ?: entriesLower[path.lowercase()]

    override fun chapterOf(path: String): Int = spine.indexOfFirst { it.path.equals(path, ignoreCase = true) }

    override fun extractTexts(): List<String> = spine.map { item -> read(item.path)?.let { htmlToText(decode(it)) }.orEmpty() }

    override fun close() {
        synchronized(lock) { runCatching { zip.close() } }
        runCatching { owner.close() }
    }

    // ------------------------------------------------------------------ Parsing

    private fun parse() {
        val container = read("META-INF/container.xml") ?: throw ReaderException("EPUB inválido (sem container.xml).")
        var opfPath: String? = null
        parseXml(container) { p ->
            if (p.eventType == XmlPullParser.START_TAG && p.local() == "rootfile" && opfPath == null) {
                opfPath = p.attr("full-path")
            }
        }
        val opf = opfPath?.let { read(it) } ?: throw ReaderException("EPUB inválido (pacote OPF não encontrado).")
        val base = opfPath!!.substringBeforeLast('/', "")

        data class Item(val href: String, val type: String, val props: String)
        val manifest = HashMap<String, Item>()
        val spineIds = ArrayList<String>()
        var ncxId: String? = null
        var navHref: String? = null
        var inTitle = false
        var inLang = false
        parseXml(opf) { p ->
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.local()) {
                    "item" -> {
                        val id = p.attr("id") ?: return@parseXml
                        val href = p.attr("href") ?: return@parseXml
                        val item = Item(resolve(base, href), p.attr("media-type").orEmpty(), p.attr("properties").orEmpty())
                        manifest[id] = item
                        if (item.props.split(' ').contains("nav")) navHref = item.href
                    }
                    "spine" -> {
                        ncxId = p.attr("toc")
                        rtl = p.attr("page-progression-direction") == "rtl"
                    }
                    "itemref" -> if (p.attr("linear") != "no") p.attr("idref")?.let { spineIds += it }
                    "title" -> inTitle = title.isEmpty()
                    "language" -> inLang = language.isEmpty()
                }
                XmlPullParser.TEXT -> {
                    if (inTitle) title += p.text.orEmpty()
                    if (inLang) language += p.text.orEmpty()
                }
                XmlPullParser.END_TAG -> { inTitle = false; inLang = false }
            }
        }
        title = title.trim()
        language = language.trim()
        spine = spineIds.mapNotNull { manifest[it] }
            .filter { it.type.contains("html") || it.href.endsWith("htm", true) || it.href.endsWith("html", true) }
            .map { SpineItem(it.href, it.type) }
        if (spine.isEmpty()) throw ReaderException("Este EPUB não tem capítulos legíveis.")

        toc = runCatching { navHref?.let { parseNav(it) } }.getOrNull().orEmpty()
        if (toc.isEmpty()) {
            toc = runCatching { ncxId?.let { manifest[it] }?.let { parseNcx(it.href) } }.getOrNull().orEmpty()
        }
    }

    private fun tocTarget(base: String, href: String, title: String, level: Int): TocEntry? {
        val full = resolve(base, href.substringBefore('#'))
        val chapter = chapterOf(full)
        if (chapter < 0 || title.isBlank()) return null
        return TocEntry(title.replace(WS, " ").trim(), chapter, href.substringAfter('#', "").ifEmpty { null }, level)
    }

    /** Sumário EPUB 3 (`<nav epub:type="toc">`). */
    private fun parseNav(path: String): List<TocEntry> {
        val bytes = read(path) ?: return emptyList()
        val base = path.substringBeforeLast('/', "")
        val out = ArrayList<TocEntry>()
        var navDepth = 0
        var inToc = false
        var olDepth = 0
        var href: String? = null
        val text = StringBuilder()
        var inA = false
        parseXml(bytes) { p ->
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.local()) {
                    "nav" -> {
                        navDepth++
                        if (!inToc && (p.attr("type") ?: p.attrAny("type")).orEmpty().contains("toc")) inToc = true
                    }
                    "ol" -> if (inToc) olDepth++
                    "a" -> if (inToc) { inA = true; href = p.attr("href"); text.clear() }
                }
                XmlPullParser.TEXT -> if (inA) text.append(p.text)
                XmlPullParser.END_TAG -> when (p.local()) {
                    "a" -> if (inA) {
                        inA = false
                        href?.let { h -> tocTarget(base, h, text.toString(), (olDepth - 1).coerceAtLeast(0))?.let(out::add) }
                    }
                    "ol" -> if (inToc) olDepth--
                    "nav" -> { navDepth--; if (inToc && out.isNotEmpty()) inToc = false }
                }
            }
        }
        return out
    }

    /** Sumário EPUB 2 (toc.ncx). */
    private fun parseNcx(path: String): List<TocEntry> {
        val bytes = read(path) ?: return emptyList()
        val base = path.substringBeforeLast('/', "")
        val out = ArrayList<TocEntry>()
        var depth = 0
        val label = StringBuilder()
        var inText = false
        parseXml(bytes) { p ->
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.local()) {
                    "navPoint" -> { depth++; label.clear() }
                    "text" -> inText = true
                    "content" -> p.attr("src")?.let { src ->
                        tocTarget(base, src, label.toString(), depth - 1)?.let(out::add)
                    }
                }
                XmlPullParser.TEXT -> if (inText) label.append(p.text)
                XmlPullParser.END_TAG -> when (p.local()) {
                    "text" -> inText = false
                    "navPoint" -> depth--
                }
            }
        }
        return out
    }

    companion object {
        private const val MAX_ENTRY_BYTES = 48L * 1024 * 1024
        private val WS = Regex("\\s+")

        /** Abre e analisa o EPUB. Em erro, fecha a origem. */
        fun open(origin: ReaderOrigin): EpubBook {
            try {
                val zip = ZipFile.builder().setSeekableByteChannel(origin.channel()).setIgnoreLocalFileHeader(true).get()
                val book = EpubBook(zip, origin)
                try {
                    book.parse()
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
                throw ReaderException("Não foi possível abrir este EPUB. O arquivo pode estar corrompido.", e)
            }
        }

        /** Junta `base` + `href` relativo, decodifica %XX e resolve `..`. */
        fun resolve(base: String, href: String): String {
            val clean = runCatching { URLDecoder.decode(href.replace("+", "%2B"), "UTF-8") }.getOrDefault(href)
            if (clean.startsWith("/")) return normalize(clean.trimStart('/'))
            return normalize(if (base.isEmpty()) clean else "$base/$clean")
        }

        fun normalize(path: String): String {
            val out = ArrayDeque<String>()
            for (seg in path.split('/')) when (seg) {
                "", "." -> Unit
                ".." -> out.removeLastOrNull()
                else -> out.addLast(seg)
            }
            return out.joinToString("/")
        }

        /** Decodifica respeitando o `encoding` da declaração XML (padrão UTF-8). */
        fun decode(bytes: ByteArray): String {
            val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1)
            val enc = Regex("encoding=[\"']([A-Za-z0-9_-]+)[\"']").find(head)?.groupValues?.get(1)
            val charset = enc?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8
            var s = String(bytes, charset)
            if (s.startsWith('﻿')) s = s.substring(1)
            return s
        }

        private val HEAD = Regex("(?is)<head[^>]*>.*?</head>")
        private val SCRIPT_STYLE = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
        private val TAG = Regex("(?s)<[^>]*>")
        private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
        private val NAMED = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
            "mdash" to "—", "ndash" to "–", "hellip" to "…", "laquo" to "«", "raquo" to "»",
            "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "shy" to "­",
        )

        /** Texto do `<body>` sem tags (aproxima `document.body.textContent`). */
        fun htmlToText(html: String): String {
            val body = html.replace(HEAD, "").replace(SCRIPT_STYLE, "").replace(TAG, "")
            return ENTITY.replace(body) { m ->
                val v = m.groupValues[1]
                when {
                    v.startsWith("#x") -> v.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                    v.startsWith("#") -> v.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                    else -> NAMED[v]
                } ?: m.value
            }
        }

        /** Minúsculas e sem acentos, preservando o comprimento (índices batem com o texto original). */
        fun fold(s: String): String {
            val sb = StringBuilder(s.length)
            for (ch in s) {
                val base = if (ch.code < 128) ch else Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)[0]
                sb.append(base.lowercaseChar())
            }
            return sb.toString()
        }

        private fun parseXml(bytes: ByteArray, onEvent: (XmlPullParser) -> Unit) {
            val p = Xml.newPullParser()
            runCatching { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            p.setInput(bytes.inputStream(), null)
            try {
                while (p.next() != XmlPullParser.END_DOCUMENT) onEvent(p)
            } catch (e: Exception) {
                // XML malformado no fim do arquivo: mantém o que já foi lido.
            }
        }

        private fun XmlPullParser.local(): String = name.substringAfter(':')

        /** Atributo pelo nome local (ignora prefixos como `opf:` ou `epub:`). */
        private fun XmlPullParser.attr(name: String): String? {
            for (i in 0 until attributeCount) {
                if (getAttributeName(i).substringAfter(':') == name) return getAttributeValue(i)
            }
            return null
        }

        private fun XmlPullParser.attrAny(suffix: String): String? {
            for (i in 0 until attributeCount) {
                if (getAttributeName(i).endsWith(suffix)) return getAttributeValue(i)
            }
            return null
        }
    }
}
