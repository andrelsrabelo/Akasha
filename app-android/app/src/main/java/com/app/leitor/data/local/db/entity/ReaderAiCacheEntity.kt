package com.app.leitor.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Cache da explicação contextual (Groq) no leitor de livros. Chave = sha256(trecho|contexto|idioma).
 * Limitado a [MAX_ROWS] consultas: as menos usadas saem primeiro (LRU por [lastUsedAt]).
 */
@Entity(tableName = "reader_ai_cache", indices = [Index("lastUsedAt")])
data class ReaderAiCacheEntity(
    @PrimaryKey val cacheKey: String,
    /** JSON da explicação (campos de TermExplanation). */
    val payload: String,
    val createdAt: Long,
    val lastUsedAt: Long,
) {
    companion object {
        const val MAX_ROWS = 1_000
    }
}
