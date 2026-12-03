package com.app.leitor.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PublisherLogosTest {
    @Test
    fun `casamento exato e sem acento`() {
        assertEquals("marvel.webp", PublisherLogos.assetFor("Marvel Comics"))
        assertEquals("pipoca-e-nanquim.png", PublisherLogos.assetFor("Pipoca e Nanquim"))
    }

    @Test
    fun `black label vence dc comics`() {
        assertEquals("dc-black-label.png", PublisherLogos.assetFor("DC Black Label"))
        assertEquals("dc-comics.png", PublisherLogos.assetFor("DC"))
    }

    @Test
    fun `padrao curto so casa palavra inteira`() {
        assertEquals("dc-comics.png", PublisherLogos.assetFor("DC - Vertigo"))
        assertNull(PublisherLogos.assetFor("Abcdc Editora"))
    }

    @Test
    fun `editora sem logo usa monograma`() {
        assertNull(PublisherLogos.assetFor("Dark Horse"))
        assertNull(PublisherLogos.assetFor(""))
    }
}
