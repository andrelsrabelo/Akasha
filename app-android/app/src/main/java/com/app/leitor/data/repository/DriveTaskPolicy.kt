package com.app.leitor.data.repository

/**
 * Política da fila do Drive (Plano §2.2): backoff exponencial com jitter e disjuntor.
 * Funções puras, sem Android, para teste unitário.
 */
internal object DriveTaskPolicy {
    /** Espera após a 1ª, 2ª, 3ª, 4ª e 5ª falha: 15s → 45s → 2min → 5min → 15min. */
    private val BACKOFF_MS = longArrayOf(15_000L, 45_000L, 120_000L, 300_000L, 900_000L)

    /** Falhas comuns até marcar a tarefa como FAILED (só volta na próxima rebusca). */
    const val MAX_ATTEMPTS = 5

    /** Bloqueios seguidos do Drive até o disjuntor abrir. */
    const val BREAKER_THRESHOLD = 3

    /** Resfriamento do disjuntor. */
    const val BREAKER_COOLDOWN_MS = 15 * 60_000L

    /** Visíveis na primeira leva: P1. Restante da biblioteca: P2. */
    const val VISIBLE_BATCH = 20

    /** Espera antes da nova tentativa após a [attempt]-ésima falha (1-based), com jitter de ±20%. */
    fun backoffMs(attempt: Int, random: Double = Math.random()): Long {
        val base = BACKOFF_MS[(attempt - 1).coerceIn(0, BACKOFF_MS.lastIndex)]
        val jitter = 1.0 + (random * 0.4 - 0.2)
        return (base * jitter).toLong()
    }

    /** Pausa depois de [consecutiveBlocks] bloqueios seguidos: backoff até o limiar, depois o resfriamento. */
    fun pauseMs(consecutiveBlocks: Int, random: Double = Math.random()): Long =
        if (consecutiveBlocks >= BREAKER_THRESHOLD) BREAKER_COOLDOWN_MS else backoffMs(consecutiveBlocks, random)

    /** Prioridade de enfileirar: P1 para os primeiros visíveis, P2 para o resto. */
    fun priorityFor(index: Int): Int = if (index < VISIBLE_BATCH) 1 else 2
}
