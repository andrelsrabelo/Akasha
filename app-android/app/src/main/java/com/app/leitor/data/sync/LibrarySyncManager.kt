package com.app.leitor.data.sync

import androidx.room.withTransaction
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.datastore.FolderConfig
import com.app.leitor.data.local.datastore.FolderKind
import com.app.leitor.data.local.datastore.SourceType
import com.app.leitor.data.local.db.AppDatabase
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.db.entity.SeriesEntity
import com.app.leitor.data.local.storage.CoverCache
import com.app.leitor.data.local.storage.LocalFolderSource
import com.app.leitor.data.reader.Formats
import com.app.leitor.data.remote.drive.DriveApi
import com.app.leitor.data.remote.drive.DriveRangeOrigin
import com.app.leitor.domain.model.LibraryAccessException
import com.app.leitor.domain.model.NaturalOrder
import com.app.leitor.domain.model.ScannedFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data class Running(val message: String) : SyncStatus
    data class Done(val added: Int, val removed: Int) : SyncStatus
    data class Failed(val message: String) : SyncStatus
}

/**
 * Sincronização INCREMENTAL da biblioteca: compara os arquivos da origem com o Room e só
 * insere novos / remove ausentes. Séries, favoritos, metadados e capas existentes são preservados.
 */
@Singleton
class LibrarySyncManager @Inject constructor(
    private val db: AppDatabase,
    private val prefs: AppPreferences,
    private val drive: DriveApi,
    private val local: LocalFolderSource,
    private val covers: CoverCache,
    private val coverRepo: com.app.leitor.data.repository.CoverRepository,
    private val metadataRepo: com.app.leitor.data.repository.MetadataRepository,
    private val sagaResolver: com.app.leitor.data.repository.BookSagaResolver,
) {
    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val status: StateFlow<SyncStatus> = _status.asStateFlow()
    private val mutex = Mutex()

    suspend fun syncAll(): SyncStatus = mutex.withLock {
        val settings = prefs.settings.first()
        var added = 0
        var removed = 0
        try {
            // Só o módulo ativo (HQs ou Livros); sem módulo escolhido, os dois.
            val kinds = settings.activeModule?.let { listOf(it) } ?: listOf(FolderKind.COMICS, FolderKind.BOOKS)
            for (kind in kinds) {
                val cfg = settings.folder(kind)?.takeIf { it.isConfigured } ?: continue
                _status.value = SyncStatus.Running(if (kind == FolderKind.BOOKS) "Lendo Livros…" else "Lendo HQs & Mangás…")
                val (a, r) = syncKind(kind, cfg)
                added += a; removed += r
            }
            SyncStatus.Done(added, removed)
        } catch (e: CancellationException) {
            _status.value = SyncStatus.Idle
            throw e
        } catch (e: LibraryAccessException) {
            SyncStatus.Failed(e.message ?: "Falha ao atualizar a biblioteca.")
        } catch (e: Exception) {
            SyncStatus.Failed("Não foi possível atualizar a biblioteca.")
        }.also { _status.value = it }
    }

    /** Descarta o cache (séries/edições/capas) de um tipo quando a pasta de origem muda. */
    suspend fun resetKind(kind: String) = withContext(Dispatchers.IO) {
        val editions = db.editionDao().listByKind(kind)
        db.withTransaction { db.seriesDao().deleteByKind(kind) }
        editions.forEach { covers.delete(it.coverPath) }
    }

    private suspend fun syncKind(kind: String, cfg: FolderConfig): Pair<Int, Int> {
        val isEbook = kind == FolderKind.BOOKS
        val scanned: List<ScannedFile> = when (cfg.sourceType) {
            SourceType.LOCAL -> local.scan(cfg.localDirectoryUri!!, isEbook)
            else -> drive.scan(cfg.gdriveRootFolderId!!, isEbook)
        }

        // sortOrder natural por série
        val orderById = HashMap<String, Int>()
        scanned.groupBy { it.seriesSlug }.values.forEach { group ->
            group.sortedWith(compareBy(NaturalOrder) { it.fileName }).forEachIndexed { i, f -> orderById[f.fileId] = i }
        }

        val existing = db.editionDao().listByKind(kind).associateBy { it.fileId }
        val scannedIds = scanned.map { it.fileId }.toSet()
        val newFiles = scanned.filter { it.fileId !in existing }
        val removedEditions = existing.values.filter { it.fileId !in scannedIds }
        val now = System.currentTimeMillis()

        db.withTransaction {
            val seriesDao = db.seriesDao()
            val editionDao = db.editionDao()
            val bySlug = scanned.groupBy { it.seriesSlug }
            seriesDao.insertIgnore(bySlug.map { (slug, files) ->
                SeriesEntity(slug = slug, title = files.first().seriesTitle, publisher = files.first().publisher, libraryKind = kind, updatedAt = now, loose = files.all { it.loose })
            })
            bySlug.forEach { (slug, files) -> seriesDao.updateInfo(slug, files.first().seriesTitle, files.first().publisher, files.all { it.loose }) }

            editionDao.insertIgnore(newFiles.map { it.toEntity(orderById[it.fileId] ?: 0, now) })
            scanned.filter { it.fileId in existing }.forEach { f ->
                val e = existing.getValue(f.fileId)
                val order = orderById[f.fileId] ?: 0
                if (e.title != f.fileName || e.sortOrder != order || e.sizeBytes != f.sizeBytes || e.seriesSlug != f.seriesSlug || e.sourceUri != f.sourceUri) {
                    editionDao.updateInfo(f.fileId, f.fileName, order, f.sizeBytes, f.sourceUri, f.seriesSlug)
                }
            }

            if (removedEditions.isNotEmpty()) {
                removedEditions.map { it.fileId }.chunked(500).forEach { editionDao.deleteByIds(it) }
                removedEditions.forEach { e -> e.coverPath?.let { seriesDao.clearCoverByPath(it) } }
            }
            seriesDao.deleteEmpty(kind)
        }
        removedEditions.forEach { covers.delete(it.coverPath) }

        db.seriesDao().fillMissingCovers()
        runCatching { metadataRepo.pullMissing(scanned.map { it.seriesSlug }.distinct()) }
        if (isEbook) {
            // Coleções pelos metadados (OPF/IA) antes das capas: é o que organiza a aba Séries.
            runCatching {
                sagaResolver.resolve { d, t -> if (t > 0) _status.value = SyncStatus.Running("Coleções $d/$t") }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        }
        coverRepo.backfill(kind) { j -> if (j.total > 0) _status.value = SyncStatus.Running("Capas ${j.done}/${j.total}") }
        return newFiles.size to removedEditions.size
    }

    private fun ScannedFile.toEntity(order: Int, now: Long) = EditionEntity(
        fileId = fileId,
        sourceUri = sourceUri,
        seriesSlug = seriesSlug,
        title = fileName,
        format = format,
        sortOrder = order,
        sizeBytes = sizeBytes,
        updatedAt = now,
    )
}
