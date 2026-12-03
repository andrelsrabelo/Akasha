package com.app.leitor.workers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.app.leitor.data.local.db.dao.DownloadDao
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.entity.DownloadEntity
import com.app.leitor.data.local.db.entity.DownloadStatus
import com.app.leitor.data.local.storage.ChunkedEncryptedStorage
import com.app.leitor.data.local.storage.ChunkedEncryptedStorage.Companion.CHUNK_SIZE
import com.app.leitor.data.local.storage.DownloadManifest
import com.app.leitor.data.reader.EncryptedOrigin
import com.app.leitor.data.remote.drive.DriveApi
import com.app.leitor.domain.model.LibraryAccessException
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream

/**
 * Consome a fila de downloads (Room) UM item por vez, em streaming:
 * OkHttp -> buffer fixo de 2 MB -> AES-GCM -> `part_XXX.enc` em filesDir. Retoma de onde parou (HTTP Range).
 * Roda como serviço em primeiro plano com notificação de progresso.
 */
@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val downloads: DownloadDao,
    private val editions: EditionDao,
    private val storage: ChunkedEncryptedStorage,
    private val drive: DriveApi,
    private val covers: com.app.leitor.data.local.storage.CoverCache,
    private val seriesDao: com.app.leitor.data.local.db.dao.SeriesDao,
) : CoroutineWorker(appContext, params) {

    private val nm get() = appContext.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result {
        ensureChannel()
        downloads.requeueRunning()
        while (true) {
            val item = downloads.nextQueued() ?: break
            when (process(item)) {
                Outcome.RETRY_LATER -> return if (runAttemptCount >= 4) {
                    downloads.upsert(item.copy(status = DownloadStatus.FAILED, updatedAt = System.currentTimeMillis()))
                    Result.success()
                } else Result.retry()
                else -> Unit
            }
        }
        return Result.success()
    }

    private enum class Outcome { DONE, CANCELLED, FAILED, RETRY_LATER }

    private suspend fun process(item: DownloadEntity): Outcome {
        val fileId = item.fileId
        val edition = editions.get(fileId)
        if (edition == null) {
            downloads.upsert(item.copy(status = DownloadStatus.FAILED))
            return Outcome.FAILED
        }
        val title = edition.title.substringBeforeLast('.')
        if (storage.isComplete(fileId)) {
            downloads.upsert(item.copy(status = DownloadStatus.DONE, updatedAt = System.currentTimeMillis()))
            return Outcome.DONE
        }

        setForeground(foreground(title, 0, true))
        downloads.upsert(item.copy(status = DownloadStatus.RUNNING, updatedAt = System.currentTimeMillis()))

        try {
            // Espaço livre: tamanho restante + margem de 64 MB (evita encher o armazenamento do aparelho).
            if (edition.sizeBytes > 0) {
                val remaining = (edition.sizeBytes - storage.sizeOnDisk(fileId)).coerceAtLeast(0L)
                if (appContext.filesDir.usableSpace < remaining + 64L * 1024 * 1024) return noSpace(item, title)
            }
            // Retoma: mantém partições prontas, refaz sempre a última (pode ser a final sem manifest).
            val keep = (storage.completedChunks(fileId) - 1).coerceAtLeast(0)
            storage.trimTo(fileId, keep)
            val (resp, effectiveStart) = drive.openMedia(fileId, keep.toLong() * CHUNK_SIZE)
            var startChunk = keep
            if (effectiveStart == 0L && keep > 0) { storage.trimTo(fileId, 0); startChunk = 0 }

            resp.use { r ->
                val body = r.body ?: throw IOException("Resposta vazia")
                val base = startChunk.toLong() * CHUNK_SIZE
                val length = body.contentLength()
                val total = if (length > 0) base + length else edition.sizeBytes
                val buf = ByteArray(CHUNK_SIZE) // único buffer reutilizado: o arquivo nunca fica inteiro na RAM
                var index = startChunk
                var done = base
                var lastNotify = 0
                body.byteStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (downloads.get(fileId) == null) { storage.delete(fileId); return Outcome.CANCELLED } // cancelado na UI
                        val filled = readFully(input, buf)
                        if (filled == 0) break
                        storage.writePart(fileId, index, buf, filled)
                        index++
                        done += filled
                        downloads.upsert(
                            DownloadEntity(fileId, DownloadStatus.RUNNING, done, total, index, System.currentTimeMillis()),
                        )
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != lastNotify) { lastNotify = pct; setForeground(foreground(title, pct, total <= 0)) }
                        if (filled < CHUNK_SIZE) break
                    }
                }
                if (downloads.get(fileId) == null) { storage.delete(fileId); return Outcome.CANCELLED }
                storage.writeManifest(DownloadManifest(fileId, edition.format, index, CHUNK_SIZE, done))
                downloads.upsert(DownloadEntity(fileId, DownloadStatus.DONE, done, done, index, System.currentTimeMillis()))
            }
            notifyDone(title)
            // Formatos sem miniatura no Drive (EPUB, MOBI, DJVU, CBR…): extrai a capa da cópia offline.
            if (!covers.exists(edition.coverPath)) {
                runCatching {
                    covers.saveFromOrigin(fileId, EncryptedOrigin(storage, fileId), edition.format)?.let {
                        editions.setCover(fileId, it)
                        seriesDao.fillMissingCovers()
                    }
                }
            }
            return Outcome.DONE
        } catch (e: CancellationException) {
            throw e // parada pelo sistema: partições ficam; retoma depois
        } catch (e: LibraryAccessException) {
            return fail(item, e.message)
        } catch (e: IOException) {
            if (e.message?.contains("ENOSPC") == true || e.message?.contains("No space left", ignoreCase = true) == true) {
                return noSpace(item, title)
            }
            return fail(item, "Sem conexão")
        } catch (e: Exception) {
            downloads.upsert(item.copy(status = DownloadStatus.FAILED, updatedAt = System.currentTimeMillis()))
            return Outcome.FAILED
        }
    }

    /** Sem espaço: mantém as partições (retoma depois de liberar espaço), marca falha e avisa. */
    private suspend fun noSpace(item: DownloadEntity, title: String): Outcome {
        downloads.upsert(item.copy(status = DownloadStatus.FAILED, updatedAt = System.currentTimeMillis()))
        notifyFailure(title, "Sem espaço livre no aparelho. Libere espaço e tente novamente.")
        return Outcome.FAILED
    }

    private fun notifyFailure(title: String, text: String) {
        val n = NotificationCompat.Builder(appContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Download não concluído")
            .setContentText("$title — $text")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$title — $text"))
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(DONE_ID_BASE + (title.hashCode() and 0xFFFF), n) }
    }

    /** Erros de rede/Drive voltam para a fila com backoff do WorkManager; depois de várias falhas vira FAILED. */
    private suspend fun fail(item: DownloadEntity, reason: String?): Outcome {
        val permanent = reason?.contains("inacessível") == true
        downloads.upsert(
            item.copy(
                status = if (permanent) DownloadStatus.FAILED else DownloadStatus.QUEUED,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return if (permanent) Outcome.FAILED else Outcome.RETRY_LATER
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var filled = 0
        while (filled < buf.size) {
            val n = input.read(buf, filled, buf.size - filled)
            if (n < 0) break
            filled += n
        }
        return filled
    }

    // ---------------- Notificações ----------------

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Progresso dos downloads offline" },
            )
        }
    }

    private fun foreground(title: String, percent: Int, indeterminate: Boolean): ForegroundInfo {
        val open = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)?.let {
            PendingIntent.getActivity(appContext, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val n = NotificationCompat.Builder(appContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Baixando edição")
            .setContentText(title)
            .setProgress(100, percent, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIF_ID, n)
    }

    private fun notifyDone(title: String) {
        val n = NotificationCompat.Builder(appContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download concluído")
            .setContentText(title)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(DONE_ID_BASE + (title.hashCode() and 0xFFFF), n) }
    }

    private companion object {
        const val CHANNEL = "downloads"
        const val NOTIF_ID = 4001
        const val DONE_ID_BASE = 5000
    }
}
