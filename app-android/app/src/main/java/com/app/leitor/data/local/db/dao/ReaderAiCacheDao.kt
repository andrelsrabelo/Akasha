package com.app.leitor.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.app.leitor.data.local.db.entity.ReaderAiCacheEntity

@Dao
interface ReaderAiCacheDao {
    @Query("SELECT * FROM reader_ai_cache WHERE cacheKey = :key")
    suspend fun get(key: String): ReaderAiCacheEntity?

    @Query("UPDATE reader_ai_cache SET lastUsedAt = :now WHERE cacheKey = :key")
    suspend fun touch(key: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: ReaderAiCacheEntity)

    /** Mantém só as [limit] entradas usadas mais recentemente. */
    @Query(
        "DELETE FROM reader_ai_cache WHERE cacheKey NOT IN " +
            "(SELECT cacheKey FROM reader_ai_cache ORDER BY lastUsedAt DESC LIMIT :limit)",
    )
    suspend fun trim(limit: Int)
}
