package com.app.leitor.domain.model

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Metadados de `ComicInfo.xml` (padrão ComicRack) dentro de CBZ/ZIP. */
data class ComicInfoMeta(
    val title: String?,
    val series: String?,
    val number: String?,
    val publisher: String?,
    val writer: String?,
    val penciller: String?,
    val summary: String?,
    val year: String?,
    val genres: List<String>,
)

/**
 * Lê `ComicInfo.xml` (DOM, sem Android: testável no JVM). Ignora DOCTYPE/entidades externas.
 * Serve para preencher série, número, roteirista e sinopse sem gastar cota da IA (Plano §8.4).
 */
object ComicInfo {
    fun parse(bytes: ByteArray): ComicInfoMeta? {
        val doc = runCatching {
            val f = DocumentBuilderFactory.newInstance()
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            f.setFeature("http://xml.org/sax/features/external-general-entities", false)
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        }.getOrNull() ?: return null

        fun tag(name: String): String? {
            val nodes = doc.getElementsByTagName(name)
            for (i in 0 until nodes.length) {
                nodes.item(i).textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            }
            return null
        }

        val meta = ComicInfoMeta(
            title = tag("Title"),
            series = tag("Series"),
            number = tag("Number"),
            publisher = tag("Publisher") ?: tag("Imprint"),
            writer = tag("Writer"),
            penciller = tag("Penciller"),
            summary = tag("Summary")?.replace(Regex("""\s+"""), " ")?.take(600),
            year = tag("Year")?.takeIf { it.all(Char::isDigit) && it.length == 4 },
            genres = tag("Genre")?.split(',', ';')?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(4).orEmpty(),
        )
        val empty = listOf(meta.title, meta.series, meta.publisher, meta.writer, meta.summary).all { it == null }
        return if (empty) null else meta
    }
}
