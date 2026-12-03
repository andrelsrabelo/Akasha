package com.app.leitor.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComicInfoTest {
    @Test
    fun `le campos principais do ComicRack`() {
        val xml = """<?xml version="1.0"?>
            <ComicInfo xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
              <Title>O Longo Dia das Bruxas</Title>
              <Series>Batman</Series>
              <Number>1</Number>
              <Publisher>DC Comics</Publisher>
              <Writer>Jeph Loeb</Writer>
              <Penciller>Tim Sale</Penciller>
              <Summary>  Um assassino ataca
                 nos feriados. </Summary>
              <Year>1996</Year>
              <Genre>Super-herói, Mistério</Genre>
            </ComicInfo>""".toByteArray()
        val m = ComicInfo.parse(xml)
        assertEquals("Batman", m?.series)
        assertEquals("1", m?.number)
        assertEquals("DC Comics", m?.publisher)
        assertEquals("Jeph Loeb", m?.writer)
        assertEquals("Um assassino ataca nos feriados.", m?.summary)
        assertEquals("1996", m?.year)
        assertEquals(listOf("Super-herói", "Mistério"), m?.genres)
    }

    @Test
    fun `xml sem campos uteis devolve nulo`() {
        assertNull(ComicInfo.parse("<ComicInfo><PageCount>20</PageCount></ComicInfo>".toByteArray()))
    }

    @Test
    fun `doctype e rejeitado`() {
        val xxe = """<?xml version="1.0"?><!DOCTYPE c [<!ENTITY x SYSTEM "file:///etc/passwd">]><ComicInfo><Series>&x;</Series></ComicInfo>"""
        assertNull(ComicInfo.parse(xxe.toByteArray()))
    }
}
