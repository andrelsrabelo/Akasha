package com.app.leitor.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressConflictTest {

    @Test
    fun `relogios distantes usam LWW puro`() {
        // Local lê mais (p.50) mas é mais antigo: o remoto mais novo (p.10) vence.
        val r = resolveProgressConflict(50, false, 1_000_000L, 10, false, 1_000_000L + 5 * 60_000L)
        assertEquals(ProgressWinner.REMOTE, r)
    }

    @Test
    fun `empate de ate 60s favorece a leitura mais avancada`() {
        val r = resolveProgressConflict(50, false, 1_000_000L, 30, false, 1_000_000L + 20_000L)
        assertEquals(ProgressWinner.LOCAL, r)
        val r2 = resolveProgressConflict(30, false, 1_000_000L + 20_000L, 50, false, 1_000_000L)
        assertEquals(ProgressWinner.REMOTE, r2)
    }

    @Test
    fun `concluido vence pagina igual no empate`() {
        val r = resolveProgressConflict(40, false, 1_000L, 40, true, 1_000L)
        assertEquals(ProgressWinner.REMOTE, r)
    }

    @Test
    fun `reset nao entra no desempate - vence o timestamp mais novo`() {
        // Usuário resetou no PC (página 1) há 10s; o celular tinha página 80 e não deve reverter o reset.
        val r = resolveProgressConflict(80, false, 1_000_000L, 1, false, 1_000_000L + 10_000L)
        assertEquals(ProgressWinner.REMOTE, r)
    }

    @Test
    fun `mesmo timestamp sem vantagem retorna NONE`() {
        assertEquals(ProgressWinner.NONE, resolveProgressConflict(10, false, 5L, 10, false, 5L))
    }
}
