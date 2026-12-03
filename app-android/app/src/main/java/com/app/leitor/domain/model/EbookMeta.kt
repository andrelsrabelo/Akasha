package com.app.leitor.domain.model

import java.nio.charset.Charset

/** Metadados lidos de dentro do arquivo do livro (qualquer formato). Campos ausentes = null. */
data class EbookFileMeta(
    val title: String?,
    val authors: String?,
    val isbn: String?,
    val seriesName: String?,
    val seriesIndex: Float?,
) {
    val isEmpty: Boolean get() = title == null && authors == null && isbn == null && seriesName == null

    companion object {
        fun of(opf: EpubOpfMeta) = EbookFileMeta(opf.title, opf.creator, opf.isbn, opf.seriesName, opf.seriesIndex)
    }
}

/**
 * Leitores de metadados sem Android (testáveis no JVM). Cada formato guarda a série num lugar:
 * - EPUB: OPF (`calibre:series` / `belongs-to-collection`) — ver [EpubOpf].
 * - FB2: `<title-info><sequence name="…" number="…"/>`.
 * - MOBI/AZW/AZW3/PRC: cabeçalho EXTH (100 autor, 503 título, 104 ISBN). Não há campo de série
 *   padrão no EXTH; título/autor reais vão para a IA.
 * - PDF: XMP (`calibre:series`, `dc:title`, `dc:creator`) e dicionário Info (`/Title`, `/Author`).
 */
object EbookMeta {

    // ------------------------------------------------------------------ MOBI / AZW / AZW3 / PRC

    /** Tamanho que basta ler do início para achar o registro 0 (cabeçalho MOBI + EXTH). */
    const val MOBI_HEAD = 128 * 1024

    /**
     * [head] = primeiros bytes do arquivo (PDB). Lê a tabela de registros, o registro 0 e o EXTH.
     * Nunca lança: arquivo estranho vira null.
     */
    fun parseMobi(head: ByteArray): EbookFileMeta? = runCatching {
        if (head.size < 86) return null
        val type = String(head, 60, 8, Charsets.ISO_8859_1)
        if (type != "BOOKMOBI" && type != "TEXtREAd") return null
        val numRecords = u16(head, 76)
        if (numRecords < 1) return null
        val rec0 = u32(head, 78).toInt()
        val rec0End = if (numRecords > 1) u32(head, 86).toInt() else head.size
        if (rec0 <= 0 || rec0 + 132 > head.size) return null
        if (String(head, rec0 + 16, 4, Charsets.ISO_8859_1) != "MOBI") return null
        val mobiLen = u32(head, rec0 + 20).toInt()
        val charset: Charset = if (u32(head, rec0 + 28) == 65001L) Charsets.UTF_8 else Charset.forName("windows-1252")
        val end = minOf(rec0End, head.size)

        val fullNameOff = u32(head, rec0 + 84).toInt()
        val fullNameLen = u32(head, rec0 + 88).toInt()
        var title = if (fullNameLen in 1..1024 && rec0 + fullNameOff + fullNameLen <= end)
            String(head, rec0 + fullNameOff, fullNameLen, charset).trim().ifEmpty { null } else null

        val authors = ArrayList<String>()
        var isbn: String? = null
        val exthFlags = u32(head, rec0 + 128)
        val exth = rec0 + 16 + mobiLen
        if (exthFlags and 0x40L != 0L && exth + 12 <= end && String(head, exth, 4, Charsets.ISO_8859_1) == "EXTH") {
            val count = u32(head, exth + 8).toInt()
            var p = exth + 12
            repeat(minOf(count, 512)) {
                if (p + 8 > end) return@repeat
                val recType = u32(head, p).toInt()
                val len = u32(head, p + 4).toInt()
                if (len < 8 || p + len > end) return@repeat
                val value = String(head, p + 8, len - 8, charset).trim()
                when (recType) {
                    100 -> if (value.isNotEmpty()) authors += value
                    503 -> if (value.isNotEmpty()) title = value
                    104 -> isbn = isbn ?: cleanIsbn(value)
                }
                p += len
            }
        }
        EbookFileMeta(title, authors.distinct().joinToString(", ").ifEmpty { null }, isbn, null, null).takeUnless { it.isEmpty }
    }.getOrNull()

    // ------------------------------------------------------------------ FB2

    /** Bastam os primeiros KB: `<description>` vem antes do texto do livro. */
    const val FB2_HEAD = 256 * 1024

    fun parseFb2(head: ByteArray): EbookFileMeta? = runCatching {
        val declared = Regex("""encoding\s*=\s*["']([\w-]+)["']""").find(String(head, 0, minOf(200, head.size), Charsets.ISO_8859_1))
            ?.groupValues?.get(1)
        val charset = declared?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        val text = String(head, charset)
        val titleInfo = Regex("""<title-info>(.*?)</title-info>""", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
            ?: text.substringBefore("</description>")

        val title = tag(titleInfo, "book-title")
        val authors = Regex("""<author>(.*?)</author>""", RegexOption.DOT_MATCHES_ALL).findAll(titleInfo).mapNotNull { m ->
            val a = m.groupValues[1]
            listOfNotNull(tag(a, "first-name"), tag(a, "middle-name"), tag(a, "last-name")).joinToString(" ").ifEmpty { tag(a, "nickname") }
        }.distinct().joinToString(", ").ifEmpty { null }

        // Série: <sequence name="…" number="…"/> (atributos em qualquer ordem); title-info antes de publish-info.
        val seqTag = Regex("""<sequence\b([^>]*)>""").find(titleInfo)?.groupValues?.get(1)
            ?: Regex("""<sequence\b([^>]*)>""").find(text.substringBefore("</description>"))?.groupValues?.get(1)
        val seqName = seqTag?.let { attr(it, "name") }?.takeIf { it.isNotBlank() }
        val seqNum = seqTag?.let { attr(it, "number") }?.replace(',', '.')?.toFloatOrNull()

        val isbn = tag(text.substringBefore("</description>"), "isbn")?.let(::cleanIsbn)
        EbookFileMeta(title, authors, isbn, seqName, seqNum).takeUnless { it.isEmpty }
    }.getOrNull()

    // ------------------------------------------------------------------ PDF

    /** Lê-se o começo e o fim do PDF (XMP e Info costumam estar num dos dois). */
    const val PDF_CHUNK = 256 * 1024

    fun parsePdf(chunks: List<ByteArray>): EbookFileMeta? = runCatching {
        var title: String? = null
        var authors: String? = null
        var series: String? = null
        var index: Float? = null
        for (bytes in chunks) {
            val t = String(bytes, Charsets.UTF_8)
            // calibre: <calibre:series rdf:parseType="Resource"><rdf:value>Nome</rdf:value><calibre:series_index>2</…>
            if (series == null) {
                Regex("""<calibre:series\b[^>]*>(.*?)</calibre:series>""", RegexOption.DOT_MATCHES_ALL).find(t)?.let { m ->
                    val inner = m.groupValues[1]
                    series = (tag(inner, "rdf:value") ?: inner.takeIf { '<' !in it }?.let(::unescape))?.trim()?.ifEmpty { null }
                    index = tag(inner, "calibre:series_index")?.replace(',', '.')?.toFloatOrNull()
                }
                if (index == null) index = tag(t, "calibre:series_index")?.replace(',', '.')?.toFloatOrNull()
            }
            if (title == null) {
                title = Regex("""<dc:title>.*?<rdf:li[^>]*>(.*?)</rdf:li>""", RegexOption.DOT_MATCHES_ALL).find(t)
                    ?.groupValues?.get(1)?.let(::unescape)?.trim()?.ifEmpty { null }
                    ?: pdfInfoString(t, "Title")
            }
            if (authors == null) {
                authors = Regex("""<dc:creator>(.*?)</dc:creator>""", RegexOption.DOT_MATCHES_ALL).find(t)?.groupValues?.get(1)?.let { c ->
                    Regex("""<rdf:li[^>]*>(.*?)</rdf:li>""", RegexOption.DOT_MATCHES_ALL).findAll(c)
                        .map { unescape(it.groupValues[1]).trim() }.filter { it.isNotEmpty() }.joinToString(", ")
                }?.ifEmpty { null } ?: pdfInfoString(t, "Author")
            }
        }
        // Títulos genéricos de conversores não servem para nada.
        val cleanTitle = title?.takeUnless { it.equals("untitled", true) || it.endsWith(".doc", true) || it.startsWith("Microsoft Word", true) }
        EbookFileMeta(cleanTitle, authors, null, series, index.takeIf { series != null }).takeUnless { it.isEmpty }
    }.getOrNull()

    /** `/Title (texto)` só quando é texto ASCII simples (UTF-16/hex fica de fora). */
    private fun pdfInfoString(t: String, key: String): String? =
        Regex("""/$key\s*\(([^()\\]{2,200})\)""").find(t)?.groupValues?.get(1)?.trim()
            ?.takeIf { s -> s.isNotEmpty() && s.all { it.code in 32..126 || it.isLetter() } }

    // ------------------------------------------------------------------ util

    private fun tag(xml: String, name: String): String? =
        Regex("""<$name\b[^>]*>(.*?)</$name>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)
            ?.replace(Regex("<[^>]+>"), "")?.let(::unescape)?.trim()?.ifEmpty { null }

    private fun attr(attrs: String, name: String): String? =
        Regex("""\b$name\s*=\s*["']([^"']*)["']""").find(attrs)?.groupValues?.get(1)?.let(::unescape)?.trim()

    private fun unescape(s: String): String = s
        .replace(Regex("&#(\\d+);")) { it.groupValues[1].toIntOrNull()?.let { c -> String(Character.toChars(c)) } ?: it.value }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { it.groupValues[1].toIntOrNull(16)?.let { c -> String(Character.toChars(c)) } ?: it.value }
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    private fun cleanIsbn(raw: String): String? {
        val d = raw.filter { it.isDigit() || it == 'X' || it == 'x' }
        return d.takeIf { it.length == 13 || it.length == 10 }
    }

    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)
}
