package com.app.leitor.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class BookSagaResolverTest {

    @Test
    fun `titulo para a IA tira extensao e marca de site mas mantem o autor`() {
        assertEquals(
            "O Senhor dos Anéis 2 As Duas Torres (J.R.R. Tolkien, Ronald Kyrmse)",
            BookSagaResolver.promptTitle("O Senhor dos Anéis 2 As Duas Torres (J.R.R. Tolkien, Ronald Kyrmse) (z-library.sk, 1lib.sk, z-lib.sk).mobi"),
        )
    }

    @Test
    fun `titulo sem marca fica igual`() {
        assertEquals("Dom Casmurro", BookSagaResolver.promptTitle("Dom_Casmurro.epub"))
    }
}
