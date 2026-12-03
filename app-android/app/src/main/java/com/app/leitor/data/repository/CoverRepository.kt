package com.app.leitor.data.repository

import android.util.Log
import com.app.leitor.data.local.db.dao.DriveTaskDao
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.MetadataDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.DriveTaskEntity
import com.app.leitor.data.local.db.entity.DriveTaskStatus
import com.app.leitor.data.local.db.entity.DriveTaskType
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.db.entity.LibraryKind
import com.app.leitor.data.local.db.entity.SeriesEntity
import com.app.leitor.data.local.storage.CoverCache
import com.app.leitor.data.reader.Formats
import com.app.leitor.data.remote.covers.CoverQuery
import com.app.leitor.data.remote.covers.OnlineCoverSearch
import com.app.leitor.data.remote.drive.DriveApi
import com.app.leitor.data.remote.drive.DriveBlockedException
import com.app.leitor.data.remote.drive.DriveRangeOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Andamento da busca de capas (mostrado no Perfil e no status do sync). */
data class CoverJob(
    val running: Boolean,
    val done: Int = 0,
    val total: Int = 0,
    val saved: Int = 0,
    val failed: Int = 0,
    val lastError: String? = null,
    /** Drive limitou as requisições: a fila espera até este instante (epoch millis). */
    val pausedUntil: Long? = null,
    /** Usuário pausou a fila ("Pausar"); só volta com "Retomar". */
    val paused: Boolean = false,
)

/** Estado de uma execução de tarefa: o que o Drive/internet devolveu. */
private class TaskRun {
    var error: String? = null
    var blocked = false
}

/**
 * Capas salvas em `filesDir/covers` (ficam no aparelho; nunca dependem de link temporário).
 * - Livros: busca na internet pelos metadados (título/autor da análise Groq/Supabase; sem metadados,
 *   usa o nome da pasta/arquivo). Sem resultado, usa a 1ª página do arquivo.
 * - HQs: 1ª página do arquivo (é a capa da edição); sem sucesso, tenta a internet.
 * Nunca chama a Groq: só lê metadados já salvos (regra de desacoplar capas da Groq).
 *
 * Trabalho em segundo plano passa pela fila persistente `drive_task_queue` (Plano §2):
 * prioridade P0/P1/P2, backoff com jitter e disjuntor do Drive. A fila sobrevive ao fechamento do app.
 */
@Singleton
class CoverRepository @Inject constructor(
    private val seriesDao: SeriesDao,
    private val editionDao: EditionDao,
    private val metadataDao: MetadataDao,
    private val taskDao: DriveTaskDao,
    private val covers: CoverCache,
    private val drive: DriveApi,
    private val online: OnlineCoverSearch,
    private val encrypted: com.app.leitor.data.local.storage.ChunkedEncryptedStorage,
    private val prefs: com.app.leitor.data.local.datastore.AppPreferences,
    private val scheduler: com.app.leitor.workers.SyncScheduler,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val pauseRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    private val _job = MutableStateFlow<CoverJob?>(null)
    val job: StateFlow<CoverJob?> = _job.asStateFlow()

    /** Fim da pausa do Drive enquanto ela existir (para o banner "Retomando em X min"). */
    val rateLimitedUntil: Flow<Long?> = taskDao.observeRateLimitedUntil()

    /** Dispara em segundo plano (Perfil). [replaceBooks] = rebusca na internet a capa de TODOS os livros. */
    fun start(kind: String? = null, replaceBooks: Boolean = false) {
        if (_job.value?.running == true) return
        scope.launch { backfill(kind = kind, replaceBooks = replaceBooks) }
    }

    /** "Pausar": a fila para ao fim da tarefa em curso e fica parada até [resume]. */
    fun pause() {
        pauseRequested.set(true)
        _job.update { it?.copy(paused = true) }
        scope.launch { prefs.setCoverQueuePaused(true) }
    }

    /** "Retomar" depois de pausar. */
    fun resume() {
        pauseRequested.set(false)
        _job.update { it?.copy(paused = false) }
        scope.launch {
            prefs.setCoverQueuePaused(false)
            backfill()
        }
    }

    /**
     * Retoma só o que já está na fila (sem rebuscar a biblioteca). Chamado pelo WorkManager quando
     * o backoff ou a pausa do Drive terminam, inclusive com o app fechado.
     */
    suspend fun resumeQueue(): CoverJob = mutex.withLock {
        taskDao.recoverInterrupted()
        drain {}
    }

    /** "Tentar agora" depois de uma pausa do Drive. */
    fun retryNow() {
        scope.launch {
            taskDao.retryNow()
            backfill()
        }
    }

    /** Série aberta pelo usuário vira P0: a fila a executa na próxima oportunidade. */
    fun prioritize(slug: String) {
        scope.launch {
            taskDao.prioritize(slug)
            if (_job.value?.running != true) backfill()
        }
    }

    /** Busca a capa desta série na internet e substitui a atual. Retorna mensagem amigável de erro, ou null se deu certo. */
    suspend fun searchOnline(slug: String): String? = mutex.withLock {
        val s = seriesDao.get(slug) ?: return@withLock "Série não encontrada."
        try {
            if (onlineCover(s) != null) null else "Nenhuma capa encontrada na internet para esta obra."
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "Busca online falhou: ${s.title}", t)
            "Não foi possível buscar a capa agora. Verifique a conexão."
        }
    }

    /**
     * Enfileira as séries sem capa (ou todas as de livros, com [replaceBooks]) e executa a fila.
     * Tarefas já na fila mantêm o estado (backoff/pausa); só as FAILED voltam a tentar.
     */
    suspend fun backfill(
        kind: String? = null,
        replaceBooks: Boolean = false,
        onProgress: (CoverJob) -> Unit = {},
    ): CoverJob = mutex.withLock {
        // Queda do processo no meio de uma tarefa: ela volta para a fila.
        taskDao.recoverInterrupted()
        taskDao.resetFailed()

        val now = System.currentTimeMillis()
        val all = seriesDao.listAll().filter { kind == null || it.libraryKind == kind }
        val toQueue = mutableListOf<DriveTaskEntity>()
        for (s in all) {
            val forceThis = replaceBooks && s.libraryKind == LibraryKind.BOOKS
            if (!forceThis && covers.exists(s.coverPath)) continue
            // HQ cuja edição já tem capa em disco: só religa, sem rede.
            if (!forceThis && s.libraryKind != LibraryKind.BOOKS) {
                val ready = editionDao.listBySeries(s.slug).firstOrNull { covers.exists(it.coverPath) }
                if (ready != null) { seriesDao.setCover(s.slug, ready.coverPath); continue }
            }
            toQueue += DriveTaskEntity(
                taskType = taskTypeFor(s),
                targetId = s.slug,
                priority = DriveTaskPolicy.priorityFor(toQueue.size),
                createdAt = now,
            )
        }
        taskDao.enqueue(toQueue)
        drain(onProgress)
    }

    /** Executa as tarefas devidas, em ordem de prioridade, até a fila esvaziar ou o Drive pausar. */
    private suspend fun drain(onProgress: (CoverJob) -> Unit): CoverJob {
        // "Pausar" vale entre aberturas do app.
        if (prefs.coverQueuePaused()) pauseRequested.set(true)
        var state = CoverJob(running = true, total = taskDao.count(DriveTaskStatus.ACTIVE))
        _job.value = state
        onProgress(state)
        // Disjuntor persistente: bloqueios de uma rodada anterior continuam contando.
        var consecutiveBlocks = prefs.driveConsecutiveBlocks()

        while (true) {
            if (pauseRequested.get()) break
            val task = taskDao.nextDue(DriveTaskStatus.ACTIVE, System.currentTimeMillis()) ?: break
            val s = seriesDao.get(task.targetId)
            if (s == null) {
                taskDao.remove(task.taskType, task.targetId)
                continue
            }
            taskDao.setState(task.taskType, task.targetId, DriveTaskStatus.RUNNING, task.nextRunAt, task.lastError)

            val run = TaskRun()
            val ok = try {
                coverForSeries(s, run)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                run.error = t.message ?: t.javaClass.simpleName
                false
            }

            var pausedUntil = state.pausedUntil
            when {
                ok -> {
                    taskDao.remove(task.taskType, task.targetId)
                    if (consecutiveBlocks != 0) {
                        consecutiveBlocks = 0
                        prefs.setDriveConsecutiveBlocks(0)
                    }
                    state = state.copy(done = state.done + 1, saved = state.saved + 1)
                }
                run.blocked -> {
                    // Disjuntor: para a fila inteira; as tarefas ficam RATE_LIMITED até a pausa acabar.
                    consecutiveBlocks++
                    prefs.setDriveConsecutiveBlocks(consecutiveBlocks)
                    val until = System.currentTimeMillis() + DriveTaskPolicy.pauseMs(consecutiveBlocks)
                    taskDao.rateLimitActive(DriveTaskStatus.ACTIVE, until)
                    taskDao.setState(task.taskType, task.targetId, DriveTaskStatus.RATE_LIMITED, until, run.error)
                    pausedUntil = until
                    state = state.copy(lastError = run.error, pausedUntil = pausedUntil)
                    Log.w(TAG, "Drive bloqueou as leituras; pausa até $until")
                    // Volta sozinha quando a pausa acabar, mesmo com o app fechado.
                    scheduler.scheduleCoverQueue(until - System.currentTimeMillis())
                    _job.value = state.copy(running = false)
                    onProgress(_job.value!!)
                    return _job.value!!
                }
                run.error == null -> {
                    // Não há capa em nenhuma fonte: não adianta repetir.
                    taskDao.setAttempt(task.taskType, task.targetId, task.attemptCount, DriveTaskStatus.FAILED, 0L, "Nenhuma capa encontrada")
                    state = state.copy(done = state.done + 1, failed = state.failed + 1, lastError = "Nenhuma capa encontrada")
                }
                else -> {
                    // Erro transitório (rede, arquivo ilegível): nova tentativa com backoff, até MAX_ATTEMPTS.
                    val attempts = task.attemptCount + 1
                    val now = System.currentTimeMillis()
                    if (attempts >= DriveTaskPolicy.MAX_ATTEMPTS) {
                        taskDao.setAttempt(task.taskType, task.targetId, attempts, DriveTaskStatus.FAILED, 0L, run.error)
                        state = state.copy(done = state.done + 1, failed = state.failed + 1, lastError = run.error)
                    } else {
                        taskDao.setAttempt(
                            task.taskType, task.targetId, attempts, DriveTaskStatus.RETRY_WAIT,
                            now + DriveTaskPolicy.backoffMs(attempts), run.error,
                        )
                        state = state.copy(lastError = run.error)
                    }
                }
            }
            _job.value = state.copy(running = true, paused = pauseRequested.get())
            onProgress(_job.value!!)
        }

        state = _job.value!!.copy(running = false, pausedUntil = null, paused = pauseRequested.get())
        _job.value = state
        onProgress(state)
        // Tarefas em backoff: agenda a próxima rodada para quando a primeira delas vencer.
        if (!pauseRequested.get()) {
            val now = System.currentTimeMillis()
            taskDao.nextScheduledAt(DriveTaskStatus.ACTIVE, now)?.let { scheduler.scheduleCoverQueue(it - now) }
        }
        return state
    }

    /** Ordem por tipo: livros = internet -> arquivo; HQs = arquivo -> internet. */
    private suspend fun coverForSeries(s: SeriesEntity, run: TaskRun): Boolean {
        val isBook = s.libraryKind == LibraryKind.BOOKS
        suspend fun tryOnline(): Boolean = try {
            onlineCover(s) != null
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            run.error = "Internet: ${t.message}"
            Log.w(TAG, "Capa online falhou: ${s.title}", t)
            false
        }
        suspend fun tryFile(): Boolean {
            for (e in editionDao.listBySeries(s.slug).take(2)) {
                // Pausa entre leituras do Drive (ritmo de pessoa, não de robô).
                if (e.sourceUri.isEmpty()) kotlinx.coroutines.delay(DRIVE_PAUSE_MS)
                try {
                    val path = fileCover(e) ?: continue
                    editionDao.setCover(e.fileId, path)
                    seriesDao.setCover(s.slug, path)
                    return true
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    if (generateSequence(t) { it.cause }.any { it is DriveBlockedException }) {
                        run.blocked = true
                        run.error = DriveBlockedException().message
                        return false
                    }
                    run.error = "Arquivo: ${t.message ?: t.javaClass.simpleName}"
                    Log.w(TAG, "Capa do arquivo falhou: ${e.title} (${e.format})", t)
                }
            }
            return false
        }
        // HQ com Drive bloqueado: não usa capa da internet no lugar (a tarefa espera a pausa).
        return if (isBook) tryOnline() || (!run.blocked && tryFile())
        else tryFile() || (!run.blocked && tryOnline())
    }

    /** Pesquisa pelos metadados e salva a imagem no aparelho como capa da série. */
    private suspend fun onlineCover(s: SeriesEntity): String? {
        val meta = metadataDao.get(s.slug)
        val query = CoverQuery(
            title = meta?.cleanTitle?.takeIf { it.isNotBlank() } ?: s.title,
            author = meta?.authors?.takeIf { it.isNotBlank() },
            isBook = s.libraryKind == LibraryKind.BOOKS,
        )
        val url = online.find(query) ?: return null
        return saveWebCover(s, url)
    }

    private suspend fun saveWebCover(s: SeriesEntity, url: String): String {
        // Nome novo a cada busca: o Coil não reaproveita a imagem antiga do mesmo caminho.
        val path = covers.saveFromWeb("web_${s.slug}_${System.currentTimeMillis()}", url)
        val old = s.coverPath
        seriesDao.setCover(s.slug, path)
        if (old != null && old != path && old.contains("/web_")) covers.delete(old)
        return path
    }

    // ------------------------------------------------------------------ Seletor manual

    /** Termo inicial do seletor: título limpo (+ 1º autor) dos metadados, ou o nome da pasta. */
    suspend fun defaultQuery(slug: String): String {
        val s = seriesDao.get(slug) ?: return ""
        val meta = metadataDao.get(slug)
        val title = OnlineCoverSearch.cleanTitle(meta?.cleanTitle?.takeIf { it.isNotBlank() } ?: s.title)
        val author = meta?.authors?.split(',', '&', ';')?.firstOrNull()?.trim()
            ?.takeIf { it.isNotBlank() && !it.contains("desconhecid", true) }
        return listOfNotNull(title, author).joinToString(" ")
    }

    suspend fun searchCandidates(query: String) = online.search(query)

    /** Salva a capa escolhida. Retorna mensagem de erro, ou null se deu certo. */
    suspend fun applyCandidate(slug: String, url: String): String? = mutex.withLock {
        val s = seriesDao.get(slug) ?: return@withLock "Série não encontrada."
        try {
            saveWebCover(s, url)
            null
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "Capa escolhida falhou: $url", t)
            "Não foi possível baixar esta imagem. Escolha outra."
        }
    }

    /**
     * Série e ordem do livro pelo OPF do EPUB (Calibre ou EPUB 3). Só lê arquivos já no aparelho
     * (local ou baixado), sem rede. Não sobrescreve edição manual.
     */
    suspend fun applyEpubSeries(fileId: String) {
        val e = editionDao.get(fileId) ?: return
        if (e.format.lowercase() != "epub") return
        val meta = covers.probeEpubOpf(e.sourceUri, encrypted, e.fileId) ?: return
        val name = meta.seriesName ?: return
        seriesDao.setSagaFromMetadata(e.seriesSlug, name, meta.seriesIndex, System.currentTimeMillis())
    }

    /** Edição manual da saga (intocável pelos metadados): nome vazio = livro avulso, sem coleção. */
    suspend fun saveSaga(slug: String, name: String, index: Float?) {
        val clean = name.trim()
        seriesDao.setSagaManual(slug, clean.ifEmpty { null }, index.takeIf { clean.isNotEmpty() }, 2, System.currentTimeMillis())
    }

    /** Usa a 1ª página do arquivo como capa. Retorna mensagem de erro, ou null se deu certo. */
    suspend fun useFileCover(slug: String): String? = mutex.withLock {
        for (e in editionDao.listBySeries(slug).take(2)) {
            try {
                val path = fileCover(e) ?: continue
                editionDao.setCover(e.fileId, path)
                seriesDao.setCover(slug, path)
                return@withLock null
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "Capa do arquivo falhou: ${e.title}", t)
            }
        }
        "Não foi possível extrair a capa do arquivo."
    }

    /** Caminho da capa salva, ou null se o formato não permite (ex.: DJVU remoto). Lança em erro. */
    private suspend fun fileCover(e: EditionEntity): String? {
        val fmt = e.format.lowercase()
        if (e.sourceUri.isNotEmpty()) return covers.extractFromLocal(e.fileId, e.sourceUri, fmt)
        if (!Formats.isReadable(fmt) || fmt in Formats.DJVU) return null
        if (e.sizeBytes <= 0) throw IllegalStateException("Tamanho do arquivo desconhecido")
        return covers.extract(e.fileId, DriveRangeOrigin(drive, e.fileId, e.sizeBytes), fmt)
    }

    /** Livros passam pela internet primeiro; HQs pela 1ª página do arquivo. */
    private fun taskTypeFor(s: SeriesEntity): String =
        if (s.libraryKind == LibraryKind.BOOKS) DriveTaskType.FETCH_BOOK_COVER else DriveTaskType.EXTRACT_COVER

    private companion object {
        const val TAG = "Covers"
        const val DRIVE_PAUSE_MS = 1_500L
    }
}
