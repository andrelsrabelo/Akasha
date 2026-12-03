package com.app.leitor.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpubOpfTest {

    private fun opf(body: String) = """<?xml version="1.0" encoding="utf-8"?>
        <package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/" version="2.0">
          <metadata>$body</metadata>
        </package>""".trimIndent().toByteArray()

    @Test
    fun `serie no formato calibre com indice`() {
        val m = EpubOpf.parse(
            opf(
                """<dc:title>Fundação</dc:title><dc:creator>Isaac Asimov</dc:creator>
                   <dc:identifier>urn:isbn:9788576571305</dc:identifier>
                   <meta name="calibre:series" content="Fundação"/>
                   <meta name="calibre:series_index" content="1.0"/>""",
            ),
        )
        assertEquals("Fundação", m?.title)
        assertEquals("Isaac Asimov", m?.creator)
        assertEquals("9788576571305", m?.isbn)
        assertEquals("Fundação", m?.seriesName)
        assertEquals(1f, m?.seriesIndex)
    }

    @Test
    fun `serie no formato EPUB 3 com group-position decimal`() {
        val m = EpubOpf.parse(
            opf(
                """<dc:title>Conto</dc:title>
                   <meta property="belongs-to-collection" id="c01">Duna</meta>
                   <meta refines="#c01" property="group-position">2,5</meta>""",
            ),
        )
        assertEquals("Duna", m?.seriesName)
        assertEquals(2.5f, m?.seriesIndex)
    }

    @Test
    fun `sem serie mantem titulo e deixa serie nula`() {
        val m = EpubOpf.parse(opf("""<dc:title>Dom Casmurro</dc:title>"""))
        assertEquals("Dom Casmurro", m?.title)
        assertNull(m?.seriesName)
        assertNull(m?.seriesIndex)
    }

    @Test
    fun `doctype com entidade externa e rejeitado`() {
        val xxe = """<?xml version="1.0"?><!DOCTYPE package [<!ENTITY x SYSTEM "file:///etc/passwd">]>
            <package xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:title>&x;</dc:title></metadata></package>"""
        assertNull(EpubOpf.parse(xxe.toByteArray()))
    }

    @Test
    fun `xml invalido devolve nulo`() {
        assertNull(EpubOpf.parse("isto não é xml".toByteArray()))
    }
}
