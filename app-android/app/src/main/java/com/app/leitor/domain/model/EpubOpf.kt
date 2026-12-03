package com.app.leitor.domain.model

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Metadados do OPF de um EPUB: título, autor, ISBN e série (Calibre ou EPUB 3). */
data class EpubOpfMeta(
    val title: String?,
    val creator: String?,
    val isbn: String?,
    val seriesName: String?,
    val seriesIndex: Float?,
)

/**
 * Lê o `content.opf` (DOM, sem Android: testável no JVM). Ignora DOCTYPE e entidades externas.
 * - Série Calibre: `<meta name="calibre:series" content="…"/>` e `calibre:series_index`.
 * - Série EPUB 3: `<meta property="belongs-to-collection">…</meta>` e `<meta property="group-position">…</meta>`.
 */
object EpubOpf {

    fun parse(bytes: ByteArray): EpubOpfMeta? {
        val doc = runCatching {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = true
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            f.setFeature("http://xml.org/sax/features/external-general-entities", false)
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        }.getOrNull() ?: return null

        val all = doc.getElementsByTagName("*")
        fun elements(local: String): List<Element> =
            (0 until all.length).map { all.item(it) as Element }.filter { it.localName == local }
        fun text(local: String): String? = elements(local).firstNotNullOfOrNull { it.textContent?.trim()?.takeIf(String::isNotEmpty) }

        val metas = elements("meta")
        fun metaContent(name: String) = metas.firstOrNull { it.getAttribute("name") == name }?.getAttribute("content")?.trim()?.takeIf(String::isNotEmpty)
        fun metaText(property: String) = metas.firstOrNull { it.getAttribute("property") == property }?.textContent?.trim()?.takeIf(String::isNotEmpty)

        val isbn = elements("identifier").asSequence().mapNotNull { el ->
            val digits = el.textContent.orEmpty().filter { it.isDigit() || it == 'X' || it == 'x' }
            digits.takeIf { (it.length == 13 && (it.startsWith("978") || it.startsWith("979"))) || it.length == 10 }
        }.firstOrNull()

        val series = (metaContent("calibre:series") ?: metaText("belongs-to-collection"))?.takeIf { it.isNotBlank() }
        val index = (metaContent("calibre:series_index") ?: metaText("group-position"))
            ?.replace(',', '.')?.toFloatOrNull()

        val title = text("title")
        val creator = text("creator")
        if (title == null && creator == null && isbn == null && series == null) return null
        return EpubOpfMeta(title, creator, isbn, series, index)
    }
}
