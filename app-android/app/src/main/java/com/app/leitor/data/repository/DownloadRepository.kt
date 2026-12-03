package com.app.leitor.data.repository

import android.content.Context
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.db.dao.DownloadDao
import com.app.leitor.data.local.db.dao.DownloadItem
import com.app.leitor.data.local.db.entity.DownloadEntity
import com.app.leitor.data.local.db.entity.DownloadStatus
import com.app.leitor.data.local.storage.ChunkedEncryptedStorage
import com.app.leitor.workers.SyncScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Uso de disco do app (tela Downloads / Perfil). */
data class StorageUsage(val downloadsBytes: Long, val cacheBytes: Long, val freeBytes: Long, val totalBytes: Long)

/**
 * Fila de downloads offline. A fila vive no Room (FIFO) e é consumida por UM worker, então há
 * sempre 1 download por vez; cancelar/remover não depende de cancelar WorkManager (sem efeito cascata).
 */
@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadDao,
    private val storage: ChunkedEncryptedStorage,
    private val scheduler: SyncScheduler,
    private val prefs: AppPreferences,
) {
    val all: Flow<Map<String, DownloadEntity>> = dao.observeAll().map { list -> list.associateBy { it.fileId } }

    val items: Flow<List<DownloadItem>> = dao.observeItems()

    private suspend fun wifiOnly() = prefs.settings.first().downloadWifiOnly

    suspend fun enqueue(fileIds: List<String>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        fileIds.forEachIndexed { i, id ->
            val current = dao.get(id)
            if (current?.status == DownloadStatus.DONE || current?.status == DownloadStatus.RUNNING ||
                current?.status == DownloadStatus.QUEUED || storage.isComplete(id)
            ) return@forEachIndexed
            dao.upsert(DownloadEntity(fileId = id, status = DownloadStatus.QUEUED, updatedAt = now + i))
        }
        scheduler.enqueueDownloads(wifiOnly = wifiOnly())
    }

    /** Cancela (fila/andamento) ou remove um download concluído: apaga linha e partições. */
    suspend fun remove(fileId: String) = withContext(Dispatchers.IO) {
        dao.delete(fileId) // o worker em andamento percebe e aborta
        storage.delete(fileId)
    }

    suspend fun isDownloaded(fileId: String) = withContext(Dispatchers.IO) { storage.isComplete(fileId) }

    /** Retoma a fila após reinício do app. */
    suspend fun resumePending() = withContext(Dispatchers.IO) {
        val pending = dao.byStatus(DownloadStatus.QUEUED) + dao.byStatus(DownloadStatus.RUNNING)
        if (pending.isNotEmpty()) scheduler.enqueueDownloads(onlyIfIdle = true, wifiOnly = wifiOnly())
    }

    /** Liga/desliga "baixar só via Wi‑Fi" e reaplica a restrição à fila pendente. */
    suspend fun setWifiOnly(value: Boolean) = withContext(Dispatchers.IO) {
        prefs.setDownloadWifiOnly(value)
        val pending = dao.byStatus(DownloadStatus.QUEUED) + dao.byStatus(DownloadStatus.RUNNING)
        if (pending.isNotEmpty()) {
            dao.requeueRunning()
            scheduler.enqueueDownloads(wifiOnly = value, replace = true)
        }
    }

    suspend fun usage(): StorageUsage = withContext(Dispatchers.IO) {
        val downloads = File(context.filesDir, "downloads").walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        val cache = context.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        val fs = context.filesDir
        StorageUsage(downloads, cache, fs.usableSpace, fs.totalSpace)
    }

    /** Apaga só o cache temporário (cópias do leitor e cache de imagens); downloads e capas ficam. */
    suspend fun clearCache() = withContext(Dispatchers.IO) {
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }
}
