package com.app.leitor.data.remote.covers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoverRankingTest {

    private val hiRes = "https://img.example/900x900bb.jpg"
    private val ctx = RankContext(listOf("O Senhor dos Anéis As Duas Torres"), "J.R.R. Tolkien", isbn = null)

    private fun cand(title: String, lang: String, url: String = hiRes, author: String = "J.R.R. Tolkien", isbn: String? = null) =
        CoverCandidate(title, author, "src", url, url, lang, isbn)

    @Test
    fun `candidata em portugues vence edicao estrangeira de mesmo titulo`() {
        val pt = cand("O Senhor dos Anéis: As Duas Torres", "pt-BR")
        val en = cand("The Lord of the Rings: The Two Towers", "en")
        // título em inglês não casa com a variante em português: só a PT entra.
        assertEquals(pt, CoverRanking.best(listOf(en, pt), ctx))
    }

    @Test
    fun `placeholder e rejeitado mesmo com titulo igual`() {
        val placeholder = cand("O Senhor dos Anéis As Duas Torres", "pt-BR", url = "https://x/image not available.jpg")
        assertNull(CoverRanking.best(listOf(placeholder), ctx))
    }

    @Test
    fun `titulo diferente nunca e escolhido`() {
        assertNull(CoverRanking.best(listOf(cand("Dom Casmurro", "pt-BR")), ctx))
    }

    @Test
    fun `isbn igual soma pontos e supera candidata sem isbn`() {
        val withIsbn = RankContext(ctx.titleVariants, ctx.author, isbn = "9788535914849")
        val a = cand("O Senhor dos Anéis As Duas Torres", "en", isbn = "9788535914849")
        val b = cand("O Senhor dos Anéis As Duas Torres", "en")
        assertEquals(CoverRanking.score(b, withIsbn) + 35, CoverRanking.score(a, withIsbn))
    }

    @Test
    fun `abaixo do limiar devolve null para usar capa embutida`() {
        // só casamento de título (+30), sem idioma PT, sem alta resolução
        val weak = cand("O Senhor dos Anéis As Duas Torres", "en", url = "https://x/small.jpg", author = "")
        assertNull(CoverRanking.best(listOf(weak), ctx.copy(author = null)))
    }

    private fun RankContext.copy(author: String?) = RankContext(titleVariants, author, isbn)
}
