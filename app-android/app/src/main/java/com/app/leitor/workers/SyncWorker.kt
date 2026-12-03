package com.app.leitor.workers

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.app.leitor.data.repository.SettingsRepository
import com.app.leitor.data.repository.SyncRepository
import com.app.leitor.data.sync.LibrarySyncManager
import com.app.leitor.data.sync.SyncStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Envia pastas pendentes ao Supabase, faz o sync incremental da biblioteca e sincroniza leitura. */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val settings: SettingsRepository,
    private val library: LibrarySyncManager,
    private val reading: SyncRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        runCatching { settings.pushIfDirty() }
        runCatching { reading.syncAll() }
        return when (library.syncAll()) {
            is SyncStatus.Failed -> if (runAttemptCount < 2) Result.retry() else Result.success()
            else -> Result.success()
        }
    }
}

/** Progresso, anotações e favoritos (leve; roda logo após virar página, com debounce). */
@HiltWorker
class ReadingSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val reading: SyncRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ok = runCatching { reading.syncAll() }.getOrDefault(false)
        return if (ok || runAttemptCount >= 8) Result.success() else Result.retry()
    }
}

/** Retoma a fila de capas quando o backoff ou a pausa do Drive terminam (também com o app fechado). */
@HiltWorker
class CoverQueueWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val covers: com.app.leitor.data.repository.CoverRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { covers.resumeQueue() }
        return Result.success()
    }
}

@Singleton
class SyncScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    private val wm get() = WorkManager.getInstance(context)
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Agenda a próxima rodada da fila de capas (uma só pendente; a mais recente substitui). */
    fun scheduleCoverQueue(delayMs: Long) {
        wm.enqueueUniqueWork(
            "cover_queue_resume",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<CoverQueueWorker>()
                .setConstraints(network)
                .setInitialDelay(delayMs.coerceAtLeast(1_000L), TimeUnit.MILLISECONDS)
                .build(),
        )
    }

    /** "Atualizar": roda já (uma execução por vez). */
    fun syncNow() {
        wm.enqueueUniqueWork(
            "library_sync_now",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(network)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build(),
        )
    }

    /**
     * Após mudança local de leitura: debounce de 3s (REPLACE reinicia a espera a cada virada de página).
     * Sem rede, o WorkManager segura a tarefa e dispara quando a conexão voltar (persiste após reinício).
     */
    fun syncReadingSoon() {
        wm.enqueueUniqueWork(
            "reading_sync",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<ReadingSyncWorker>()
                .setInitialDelay(3, TimeUnit.SECONDS)
                .setConstraints(network)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build(),
        )
    }

    /** Pull/push imediato ao abrir o app (sem derrubar uma execução em andamento). */
    fun syncReadingNow() {
        wm.enqueueUniqueWork(
            "reading_sync_open",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ReadingSyncWorker>()
                .setConstraints(network)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build(),
        )
    }

    /**
     * Garante um worker consumindo a fila de downloads. APPEND_OR_REPLACE encadeia um novo worker
     * depois do atual (sem execução em paralelo => 1 download por vez); [onlyIfIdle] usa KEEP.
     */
    fun enqueueDownloads(onlyIfIdle: Boolean = false, wifiOnly: Boolean = false, replace: Boolean = false) {
        val constraints = if (wifiOnly) Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build() else network
        wm.enqueueUniqueWork(
            "download_queue",
            when {
                // Troca de política de rede: substitui o worker (o download retoma por HTTP Range).
                replace -> ExistingWorkPolicy.REPLACE
                onlyIfIdle -> ExistingWorkPolicy.KEEP
                else -> ExistingWorkPolicy.APPEND_OR_REPLACE
            },
            OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build(),
        )
    }

    /** Intervalo longo (12h) em background, só com rede. */
    fun schedulePeriodic() {
        wm.enqueueUniquePeriodicWork(
            "library_sync_periodic",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(12, TimeUnit.HOURS).setConstraints(network).build(),
        )
    }
}
