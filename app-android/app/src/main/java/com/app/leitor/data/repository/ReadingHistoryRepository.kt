package com.app.leitor.data.repository

import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.HistoryDao
import com.app.leitor.data.local.db.dao.ProgressDao
import com.app.leitor.data.local.db.dao.ReadingDayDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.ReadingDayEntity
import com.app.leitor.data.local.db.entity.ReadingHistoryEntity
import com.app.leitor.data.local.db.entity.ReadingProgressEntity
import com.app.leitor.workers.SyncScheduler
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Calendário de leituras e "Resetar leitura".
 *
 * Os leitores avisam cada virada de página ([onActivity]); o tempo entre dois avisos conta como leitura
 * (pausas acima de [IDLE_GAP_MS] não contam). Cada edição tem no máximo uma leitura em andamento em
 * `reading_history`; ao concluir, ela ganha a data de fim. Reler cria uma leitura nova.
 * Tudo é gravado no Room (Local-First) e sincronizado pelo [SyncRepository].
 */
@Singleton
class ReadingHistoryRepository @Inject constructor(
    private val historyDao: HistoryDao,
    private val dayDao: ReadingDayDao,
    private val progressDao: ProgressDao,
    private val editionDao: EditionDao,
    private val seriesDao: SeriesDao,
    private val prefs: AppPreferences,
    private val scheduler: SyncScheduler,
) {
    private val mutex = Mutex()
    /** Última atividade por edição aberta. */
    private val lastTick = HashMap<String, Long>()

    /** Leitor abriu a edição: começa a contar o tempo. */
    suspend fun begin(fileId: String) = mutex.withLock { lastTick[fileId] = System.currentTimeMillis() }

    /**
     * Atividade no leitor (virou página / mudou a posição).
     * @param pages páginas avançadas desde o último aviso (0 se voltou ou só fechou).
     * @param completed a edição está concluída agora.
     */
    suspend fun onActivity(fileId: String, pages: Int, completed: Boolean) = mutex.withLock {
        val now = System.currentTimeMillis()
        val last = lastTick[fileId]
        lastTick[fileId] = now
        val gap = if (last == null) 0L else now - last
        val delta = if (gap in 1..IDLE_GAP_MS) gap else 0L
        record(fileId, delta, pages.coerceAtLeast(0), completed, now)
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** Como [end], mas sem depender do escopo da tela (usado no onCleared dos ViewModels). */
    fun endAsync(fileId: String, completed: Boolean) {
        scope.launch { end(fileId, completed) }
    }

    /** Leitor fechado ou app em segundo plano: conta o tempo na página atual e para o relógio. */
    suspend fun end(fileId: String, completed: Boolean) = mutex.withLock {
        val last = lastTick.remove(fileId) ?: return@withLock
        val now = System.currentTimeMillis()
        val gap = now - last
        if (gap in 1..IDLE_GAP_MS) record(fileId, gap, 0, completed, now)
    }

    private suspend fun record(fileId: String, deltaMs: Long, pages: Int, completed: Boolean, now: Long) {
        val edition = editionDao.get(fileId) ?: return
        val series = seriesDao.get(edition.seriesSlug)
        val kind = series?.libraryKind ?: "comics"
        var active = historyDao.active(fileId)
        // Concluída e sem leitura aberta: é a mesma leitura que acabou (ex.: ficou na última página). Não abre outra.
        if (active == null && !completed && (deltaMs > 0 || pages > 0)) {
            active = ReadingHistoryEntity(
                id = UUID.randomUUID().toString(),
                fileId = fileId,
                seriesSlug = edition.seriesSlug,
                title = edition.title.substringBeforeLast('.'),
                seriesTitle = series?.title ?: edition.seriesSlug,
                libraryKind = kind,
                startedAt = now - deltaMs,
                updatedAt = now,
                isDirty = true,
            )
        }
        if (active != null) {
            historyDao.upsert(
                active.copy(
                    activeMs = active.activeMs + deltaMs,
                    finishedAt = if (completed) now else null,
                    updatedAt = now,
                    isDirty = true,
                ),
            )
        }
        if (deltaMs > 0 || pages > 0) {
            val day = LocalDate.now(ZoneId.systemDefault()).toString()
            val id = "$day|$fileId|${prefs.deviceId()}"
            val row = dayDao.get(id) ?: ReadingDayEntity(id = id, day = day, fileId = fileId, libraryKind = kind)
            dayDao.upsert(row.copy(activeMs = row.activeMs + deltaMs, pages = row.pages + pages, updatedAt = now, isDirty = true))
        }
    }

    /**
     * Zera o progresso das edições (volta à página 1, não concluída) e descarta as leituras em andamento.
     * Leituras já concluídas continuam no calendário.
     */
    suspend fun resetProgress(fileIds: List<String>) = mutex.withLock {
        if (fileIds.isEmpty()) return@withLock
        val now = System.currentTimeMillis()
        for (fileId in fileIds) {
            lastTick.remove(fileId)
            val p = progressDao.get(fileId) ?: continue
            progressDao.upsert(
                ReadingProgressEntity(
                    fileId = fileId,
                    seriesSlug = p.seriesSlug,
                    currentPage = 1,
                    totalPages = p.totalPages.coerceAtLeast(1),
                    isCompleted = false,
                    updatedAt = now,
                    isDirty = true,
                    locator = null,
                ),
            )
        }
        historyDao.activeFor(fileIds).forEach { historyDao.upsert(it.copy(isDeleted = true, updatedAt = now, isDirty = true)) }
        scheduler.syncReadingSoon()
    }

    /** Remove uma leitura do calendário. */
    suspend fun deleteEntry(id: String) = mutex.withLock {
        val e = historyDao.get(id) ?: return@withLock
        historyDao.upsert(e.copy(isDeleted = true, updatedAt = System.currentTimeMillis(), isDirty = true))
        scheduler.syncReadingSoon()
    }

    /** Corrige as datas de uma leitura (início/fim escolhidos no calendário). */
    suspend fun updateDates(id: String, startedAt: Long, finishedAt: Long?) = mutex.withLock {
        val e = historyDao.get(id) ?: return@withLock
        val start = if (finishedAt != null) minOf(startedAt, finishedAt) else startedAt
        historyDao.upsert(e.copy(startedAt = start, finishedAt = finishedAt, updatedAt = System.currentTimeMillis(), isDirty = true))
        scheduler.syncReadingSoon()
    }

    companion object {
        /** Mais que isso parado numa página = pausa (não conta como leitura). */
        const val IDLE_GAP_MS = 5L * 60 * 1000

        fun dayOf(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()
    }
}
