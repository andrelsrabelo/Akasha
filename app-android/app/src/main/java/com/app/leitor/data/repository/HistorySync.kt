package com.app.leitor.data.repository

import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.db.dao.HistoryDao
import com.app.leitor.data.local.db.dao.ReadingDayDao
import com.app.leitor.data.local.db.entity.ReadingDayEntity
import com.app.leitor.data.local.db.entity.ReadingHistoryEntity
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class HistoryDto(
    @SerialName("user_id") val userId: String? = null,
    val id: String,
    @SerialName("item_key") val itemKey: String,
    @SerialName("series_slug") val seriesSlug: String,
    val title: String = "",
    @SerialName("series_title") val seriesTitle: String = "",
    @SerialName("library_kind") val libraryKind: String = "comics",
    @SerialName("started_at") val startedAt: String,
    @SerialName("finished_at") val finishedAt: String? = null,
    @SerialName("active_ms") val activeMs: Long = 0,
    @SerialName("is_deleted") val isDeleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
private data class DayDto(
    @SerialName("user_id") val userId: String? = null,
    val id: String,
    val day: String,
    @SerialName("item_key") val itemKey: String,
    @SerialName("library_kind") val libraryKind: String = "comics",
    @SerialName("active_ms") val activeMs: Long = 0,
    val pages: Int = 0,
    @SerialName("updated_at") val updatedAt: String,
)

/**
 * Sync do calendário de leituras (`reading_history` e `reading_days`, migração
 * `supabase/migrations/20261202_reading_calendar.sql`). Push das pendências e pull incremental por cursor; LWW.
 */
@Singleton
class HistorySync @Inject constructor(
    private val supabase: SupabaseClient,
    private val prefs: AppPreferences,
    private val historyDao: HistoryDao,
    private val dayDao: ReadingDayDao,
) {
    suspend fun pushHistory(uid: String) {
        val dirty = historyDao.dirty()
        if (dirty.isEmpty()) return
        dirty.map {
            HistoryDto(
                uid, it.id, it.fileId, it.seriesSlug, it.title, it.seriesTitle, it.libraryKind,
                iso(it.startedAt), it.finishedAt?.let(::iso), it.activeMs, it.isDeleted, iso(it.updatedAt),
            )
        }.chunked(100).forEach { supabase.from("reading_history").upsert(it) { onConflict = "user_id,id" } }
        dirty.forEach { historyDao.markClean(it.id, it.updatedAt) }
    }

    suspend fun pullHistory(uid: String) {
        var cursor = prefs.cursor("history")
        while (true) {
            val rows = supabase.from("reading_history").select {
                filter {
                    eq("user_id", uid)
                    if (cursor != null) gt("updated_at", cursor!!)
                }
                order("updated_at", Order.ASCENDING)
                limit(500)
            }.decodeList<HistoryDto>()
            if (rows.isEmpty()) break
            for (r in rows) {
                val ts = millis(r.updatedAt)
                val local = historyDao.get(r.id)
                if (local == null || ts > local.updatedAt) {
                    historyDao.upsert(
                        ReadingHistoryEntity(
                            id = r.id, fileId = r.itemKey, seriesSlug = r.seriesSlug, title = r.title,
                            seriesTitle = r.seriesTitle, libraryKind = r.libraryKind, startedAt = millis(r.startedAt),
                            finishedAt = r.finishedAt?.let(::millis), activeMs = r.activeMs, updatedAt = ts,
                            isDeleted = r.isDeleted, isDirty = false,
                        ),
                    )
                }
            }
            cursor = OffsetDateTime.parse(rows.last().updatedAt).toInstant().toString()
            prefs.setCursor("history", cursor!!)
            if (rows.size < 500) break
        }
    }

    suspend fun pushDays(uid: String) {
        val dirty = dayDao.dirty()
        if (dirty.isEmpty()) return
        dirty.map { DayDto(uid, it.id, it.day, it.fileId, it.libraryKind, it.activeMs, it.pages, iso(it.updatedAt)) }
            .chunked(200).forEach { supabase.from("reading_days").upsert(it) { onConflict = "user_id,id" } }
        dirty.forEach { dayDao.markClean(it.id, it.updatedAt) }
    }

    suspend fun pullDays(uid: String) {
        var cursor = prefs.cursor("days")
        while (true) {
            val rows = supabase.from("reading_days").select {
                filter {
                    eq("user_id", uid)
                    if (cursor != null) gt("updated_at", cursor!!)
                }
                order("updated_at", Order.ASCENDING)
                limit(1000)
            }.decodeList<DayDto>()
            if (rows.isEmpty()) break
            for (r in rows) {
                val ts = millis(r.updatedAt)
                val local = dayDao.get(r.id)
                if (local == null || ts > local.updatedAt) {
                    dayDao.upsert(ReadingDayEntity(r.id, r.day, r.itemKey, r.libraryKind, r.activeMs, r.pages, ts, isDirty = false))
                }
            }
            cursor = OffsetDateTime.parse(rows.last().updatedAt).toInstant().toString()
            prefs.setCursor("days", cursor!!)
            if (rows.size < 1000) break
        }
    }

    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()
    private fun millis(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
}
