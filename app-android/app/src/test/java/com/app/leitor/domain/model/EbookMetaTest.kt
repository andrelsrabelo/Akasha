package com.app.leitor.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class EbookMetaTest {

    // ------------------------------------------------------------------ MOBI

    /** PDB mínimo: cabeçalho + 2 registros; registro 0 = PalmDOC + MOBI + EXTH. */
    private fun mobi(fullName: String, exth: List<Pair<Int, String>>, utf8: Boolean = true): ByteArray {
        val enc = if (utf8) Charsets.UTF_8 else charset("windows-1252")
        val exthBody = ByteArrayOutputStream()
        exth.forEach { (t, v) ->
            val b = v.toByteArray(enc)
            exthBody.write(ByteBuffer.allocate(8).putInt(t).putInt(b.size + 8).array()); exthBody.write(b)
        }
        val exthBytes = ByteBuffer.allocate(12 + exthBody.size()).put("EXTH".toByteArray()).putInt(12 + exthBody.size())
            .putInt(exth.size).put(exthBody.toByteArray()).array()
        val mobiLen = 232
        val name = fullName.toByteArray(enc)
        val rec0 = ByteBuffer.allocate(16 + mobiLen + exthBytes.size + name.size)
        rec0.position(16); rec0.put("MOBI".toByteArray()); rec0.putInt(mobiLen)
        rec0.putInt(16 + 8, 2); rec0.putInt(16 + 12, if (utf8) 65001 else 1252)
        rec0.putInt(84, 16 + mobiLen + exthBytes.size); rec0.putInt(88, name.size)
        rec0.putInt(128, 0x40)
        rec0.position(16 + mobiLen); rec0.put(exthBytes); rec0.put(name)
        val header = ByteBuffer.allocate(78 + 16)
        header.position(60); header.put("BOOKMOBI".toByteArray())
        header.putShort(76, 2)
        val rec0Off = 78 + 16
        header.putInt(78, rec0Off); header.putInt(86, rec0Off + rec0.capacity())
        return header.array() + rec0.array() + ByteArray(32)
    }

    @Test
    fun `mobi le titulo autor e isbn do EXTH`() {
        val m = EbookMeta.parseMobi(
            mobi("Sociedade", listOf(100 to "J.R.R. Tolkien", 503 to "A Sociedade do Anel", 104 to "978-85-336-1336-4")),
        )
        assertEquals("A Sociedade do Anel", m?.title)
        assertEquals("J.R.R. Tolkien", m?.authors)
        assertEquals("9788533613364", m?.isbn)
        assertNull(m?.seriesName)
    }

    @Test
    fun `mobi sem EXTH 503 usa o full name`() {
        assertEquals("As Duas Torres", EbookMeta.parseMobi(mobi("As Duas Torres", emptyList()))?.title)
    }

    @Test
    fun `mobi em cp1252`() {
        val m = EbookMeta.parseMobi(mobi("x", listOf(503 to "O Retorno do Rei — Anéis"), utf8 = false))
        assertEquals("O Retorno do Rei — Anéis", m?.title)
    }

    @Test
    fun `arquivo que nao e mobi devolve null`() {
        assertNull(EbookMeta.parseMobi(ByteArray(200)))
    }

    // ------------------------------------------------------------------ FB2

    @Test
    fun `fb2 le sequence com atributos em qualquer ordem`() {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
            <FictionBook><description><title-info>
              <author><first-name>John</first-name><middle-name>Ronald Reuel</middle-name><last-name>Tolkien</last-name></author>
              <book-title>As Duas Torres</book-title>
              <sequence number="2" name="O Senhor dos Anéis"/>
            </title-info><publish-info><isbn>978-85-336-1337-1</isbn><sequence name="Coleção da Editora" number="40"/></publish-info>
            </description><body>texto</body></FictionBook>"""
        val m = EbookMeta.parseFb2(xml.toByteArray())
        assertEquals("O Senhor dos Anéis", m?.seriesName)
        assertEquals(2f, m?.seriesIndex)
        assertEquals("As Duas Torres", m?.title)
        assertEquals("John Ronald Reuel Tolkien", m?.authors)
        assertEquals("9788533613371", m?.isbn)
    }

    @Test
    fun `fb2 em windows-1251`() {
        val xml = """<?xml version="1.0" encoding="windows-1251"?><FictionBook><description><title-info>
            <book-title>Война и мир</book-title><sequence name="Собрание" number="1"/></title-info></description></FictionBook>"""
        val m = EbookMeta.parseFb2(xml.toByteArray(charset("windows-1251")))
        assertEquals("Война и мир", m?.title)
        assertEquals("Собрание", m?.seriesName)
    }

    // ------------------------------------------------------------------ PDF

    @Test
    fun `pdf le serie do XMP do calibre`() {
        val xmp = """%PDF-1.4 binário <x:xmpmeta><rdf:RDF><rdf:Description>
            <dc:title><rdf:Alt><rdf:li xml:lang="x-default">O Retorno do Rei</rdf:li></rdf:Alt></dc:title>
            <dc:creator><rdf:Seq><rdf:li>J.R.R. Tolkien</rdf:li></rdf:Seq></dc:creator>
            <calibre:series rdf:parseType="Resource"><rdf:value>O Senhor dos An&#233;is</rdf:value>
            <calibre:series_index>3.0</calibre:series_index></calibre:series>
            </rdf:Description></rdf:RDF></x:xmpmeta>"""
        val m = EbookMeta.parsePdf(listOf(ByteArray(10), xmp.toByteArray()))
        assertEquals("O Senhor dos Anéis", m?.seriesName)
        assertEquals(3f, m?.seriesIndex)
        assertEquals("O Retorno do Rei", m?.title)
        assertEquals("J.R.R. Tolkien", m?.authors)
    }

    @Test
    fun `pdf sem XMP usa o dicionario Info`() {
        val m = EbookMeta.parsePdf(listOf("1 0 obj << /Title (Duna) /Author (Frank Herbert) >> endobj".toByteArray()))
        assertEquals("Duna", m?.title)
        assertEquals("Frank Herbert", m?.authors)
        assertNull(m?.seriesName)
    }

    @Test
    fun `pdf sem metadados devolve null`() {
        assertNull(EbookMeta.parsePdf(listOf("%PDF-1.7 stream endstream".toByteArray())))
    }
}
