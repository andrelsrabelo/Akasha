package com.app.leitor.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.db.dao.ActivityStats
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.MetadataDao
import com.app.leitor.data.local.db.dao.NextEdition
import com.app.leitor.data.local.db.dao.ProgressDao
import com.app.leitor.data.local.db.dao.PublisherSummary
import com.app.leitor.data.local.db.dao.RecentRead
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.dao.SeriesWithCount
import com.app.leitor.data.local.db.entity.SeriesMetadataEntity
import com.app.leitor.data.repository.MetadataRepository
import com.app.leitor.data.sync.LibrarySyncManager
import com.app.leitor.data.sync.SyncStatus
import com.app.leitor.workers.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject

/** Destaque da semana: uma série da própria biblioteca, sorteada de forma estável por semana. */
data class Featured(
    val series: SeriesWithCount,
    val metadata: SeriesMetadataEntity?,
    val next: NextEdition?,
) {
    val genres: List<String>
        get() = runCatching {
            Json.parseToJsonElement(metadata?.genresJson ?: "[]").jsonArray.map { it.jsonPrimitive.content }
        }.getOrDefault(emptyList())
}

private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val seriesDao: SeriesDao,
    editionDao: EditionDao,
    progressDao: ProgressDao,
    metadataDao: MetadataDao,
    private val metadataRepo: MetadataRepository,
    private val scheduler: SyncScheduler,
    syncManager: LibrarySyncManager,
    private val prefs: com.app.leitor.data.local.datastore.AppPreferences,
) : ViewModel() {

    /** Troca para o outro módulo (HQs <-> Livros) sem sair da conta. */
    fun switchModule(kind: String) {
        viewModelScope.launch { prefs.setActiveModule(kind) }
    }

    private fun <T> Flow<T>.state(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    /** Módulo ativo (HQs ou Livros): todas as seções mostram só esse tipo. */
    val module: StateFlow<String?> = prefs.module.state(null)
    private val kind = prefs.module

    /** Tudo vem do Room: abre na hora, inclusive offline. */
    val continueReading: StateFlow<List<RecentRead>?> = kind.flatMapLatest { progressDao.observeRecentReads(it, 30) }
        .map { list -> list.filterNot { it.progress.isCompleted }.take(10) }
        .state(null)

    val mostRead: StateFlow<List<SeriesWithCount>?> = kind.flatMapLatest { seriesDao.observeMostRead(it, 5) }.state(null)

    val publishers: StateFlow<List<PublisherSummary>> = kind.flatMapLatest { seriesDao.observePublishers(it) }.state(emptyList())

    val activity: StateFlow<ActivityStats?> =
        kind.flatMapLatest { progressDao.observeActivitySince(it, System.currentTimeMillis() - WEEK_MS) }.state(null)

    val featured: StateFlow<Featured?> = kind.flatMapLatest { seriesDao.observeFeaturedCandidates(it) }
        .map { slugs -> if (slugs.isEmpty()) null else slugs[((System.currentTimeMillis() / WEEK_MS) % slugs.size).toInt()] }
        .distinctUntilChanged()
        .onEach { slug -> if (slug != null) viewModelScope.launch { metadataRepo.ensure(slug) } }
        .flatMapLatest { slug ->
            if (slug == null) flowOf(null)
            else combine(
                seriesDao.observeWithCountBySlug(slug),
                metadataDao.observe(slug),
                editionDao.observeNextToRead(slug),
            ) { s, meta, next -> s?.let { Featured(it, meta, next) } }
        }
        .state(null)

    val syncStatus: StateFlow<SyncStatus> = syncManager.status

    fun refresh() = scheduler.syncNow()

    fun toggleCollection(slug: String) {
        viewModelScope.launch {
            val s = seriesDao.get(slug) ?: return@launch
            seriesDao.setCollection(s.slug, !s.inCollection, System.currentTimeMillis())
            scheduler.syncReadingSoon()
        }
    }
}
