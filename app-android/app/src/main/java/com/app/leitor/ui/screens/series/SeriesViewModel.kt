package com.app.leitor.ui.screens.series

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.datastore.AppSettings
import com.app.leitor.data.local.datastore.FolderKind
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.MetadataDao
import com.app.leitor.data.local.db.dao.ProgressDao
import com.app.leitor.data.local.db.entity.DownloadEntity
import com.app.leitor.data.repository.DownloadRepository
import com.app.leitor.data.repository.MetaState
import com.app.leitor.data.repository.MetadataRepository
import com.app.leitor.data.local.db.entity.ReadingProgressEntity
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.dao.SeriesWithCount
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.db.entity.SeriesEntity
import com.app.leitor.data.local.db.entity.SeriesMetadataEntity
import com.app.leitor.data.sync.LibrarySyncManager
import com.app.leitor.data.sync.SyncStatus
import com.app.leitor.workers.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SeriesViewModel @Inject constructor(
    private val seriesDao: SeriesDao,
    private val prefs: AppPreferences,
    private val syncManager: LibrarySyncManager,
    private val scheduler: SyncScheduler,
    private val coverRepo: com.app.leitor.data.repository.CoverRepository,
) : ViewModel() {

    /** Módulo ativo (HQs ou Livros), escolhido após o login. */
    val kind: StateFlow<String> = prefs.module.stateIn(viewModelScope, SharingStarted.Eagerly, FolderKind.COMICS)

    /** Filtro "Avulsos": só séries de arquivos soltos na raiz da pasta. */
    val avulsosOnly = kotlinx.coroutines.flow.MutableStateFlow(false)
    fun setAvulsosOnly(on: Boolean) { avulsosOnly.value = on }

    /** Livros: lista (true) ou grade de capas (false). */
    val booksList: StateFlow<Boolean> = prefs.booksListView.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun toggleBooksList() = viewModelScope.launch { prefs.setBooksListView(!booksList.value) }

    /** Sempre vem do Room: renderiza na hora, sem esperar rede/sync. */
    val series: StateFlow<List<SeriesWithCount>?> = kotlinx.coroutines.flow.combine(
        kind.flatMapLatest { seriesDao.observeWithCount(it) },
        avulsosOnly,
    ) { list, only -> if (only) list.filter { it.series.loose } else list }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Há arquivos avulsos no módulo (mostra o filtro). */
    val hasAvulsos: StateFlow<Boolean> = kind
        .flatMapLatest { seriesDao.observeWithCount(it) }
        .map { list -> list.any { it.series.loose } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Andamento da fila de capas e pausa do Drive (banner da biblioteca). */
    val coverJob: StateFlow<com.app.leitor.data.repository.CoverJob?> = coverRepo.job
    val drivePausedUntil: StateFlow<Long?> = coverRepo.rateLimitedUntil
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun pauseCovers() = coverRepo.pause()
    fun resumeCovers() = coverRepo.resume()
    fun retryCovers() = coverRepo.retryNow()

    val settings: StateFlow<AppSettings?> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val syncStatus: StateFlow<SyncStatus> = syncManager.status

    init {
        // Primeira abertura (Room vazio): popula uma vez. Depois, só "Atualizar" ou o intervalo longo.
        viewModelScope.launch {
            if (seriesDao.count() == 0 && prefs.settings.first().hasAnyFolder) scheduler.syncNow()
        }
    }

    fun refresh() = scheduler.syncNow()
}

data class SeriesDetailUi(
    val series: SeriesEntity? = null,
    val editions: List<EditionEntity> = emptyList(),
    val metadata: SeriesMetadataEntity? = null,
    val progress: Map<String, ReadingProgressEntity> = emptyMap(),
    val downloads: Map<String, DownloadEntity> = emptyMap(),
    val metaState: MetaState = MetaState.Idle,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SeriesDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val seriesDao: SeriesDao,
    editionDao: EditionDao,
    metadataDao: MetadataDao,
    progressDao: ProgressDao,
    private val scheduler: SyncScheduler,
    private val downloadRepo: DownloadRepository,
    private val metadataRepo: MetadataRepository,
    private val coverRepo: com.app.leitor.data.repository.CoverRepository,
    private val history: com.app.leitor.data.repository.ReadingHistoryRepository,
) : ViewModel() {
    private val slug: String = checkNotNull(savedState["slug"])

    /** "Resetar leitura": volta a edição para não lida (sincroniza com o Web). O calendário mantém as leituras concluídas. */
    fun resetEdition(fileId: String) {
        viewModelScope.launch { history.resetProgress(listOf(fileId)) }
    }

    /** Edição manual de série e ordem deste livro (vence OPF/IA; nome vazio volta ao do arquivo). */
    fun saveSaga(name: String, index: Float?) {
        viewModelScope.launch { coverRepo.saveSaga(slug, name, index) }
    }

    /** "Resetar leitura da série": todas as edições iniciadas ou concluídas voltam a não lidas. */
    fun resetSeries() {
        viewModelScope.launch {
            val started = state.value.progress.values
                .filter { it.isCompleted || it.currentPage > 1 }
                .map { it.fileId }
            history.resetProgress(started)
        }
    }

    private val base = kotlinx.coroutines.flow.combine(
        seriesDao.observe(slug),
        editionDao.observeBySeries(slug),
        metadataDao.observe(slug),
        progressDao.observeBySeries(slug),
        downloadRepo.all,
    ) { s, e, m, p, d -> SeriesDetailUi(s, e, m, p.associateBy { it.fileId }, d) }

    val state: StateFlow<SeriesDetailUi> = kotlinx.coroutines.flow.combine(base, metadataRepo.states) { ui, states ->
        ui.copy(metaState = states[slug] ?: MetaState.Idle)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SeriesDetailUi())

    init {
        // Cascata Room -> Supabase -> Groq (a Groq só é chamada se faltar nos dois).
        viewModelScope.launch { metadataRepo.ensure(slug) }
        // Série aberta pelo usuário entra na fila como P0 (Plano §2.1).
        coverRepo.prioritize(slug)
    }

    fun retryMetadata() {
        viewModelScope.launch { metadataRepo.ensure(slug) }
    }

    /** Busca a capa na internet pelos metadados e salva no aparelho. */
    val coverSearch = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun searchCoverOnline() {
        viewModelScope.launch {
            coverSearch.value = "Buscando capa na internet…"
            coverSearch.value = coverRepo.searchOnline(slug) ?: "Capa atualizada."
        }
    }

    // ---- Seletor de capa: resultados para escolher, com o termo editável ----

    val coverPicker = kotlinx.coroutines.flow.MutableStateFlow<CoverPickerState?>(null)
    private var pickerJob: kotlinx.coroutines.Job? = null

    fun openCoverPicker() {
        viewModelScope.launch {
            val q = coverRepo.defaultQuery(slug)
            coverPicker.value = CoverPickerState(query = q)
            searchCovers(q)
        }
    }

    fun searchCovers(query: String) {
        val q = query.trim()
        coverPicker.value = (coverPicker.value ?: CoverPickerState()).copy(query = q, searchedQuery = q, loading = true, results = emptyList(), problems = emptyList(), error = null)
        pickerJob?.cancel()
        pickerJob = viewModelScope.launch {
            val r = runCatching { coverRepo.searchCandidates(q) }.getOrNull()
            coverPicker.value = coverPicker.value?.copy(
                loading = false,
                results = r?.candidates.orEmpty(),
                problems = r?.problems ?: listOf("Sem conexão com a internet"),
            )
        }
    }

    fun pickCover(c: com.app.leitor.data.remote.covers.CoverCandidate) {
        viewModelScope.launch {
            coverPicker.value = coverPicker.value?.copy(saving = c.url, error = null)
            val err = coverRepo.applyCandidate(slug, c.url)
            if (err == null) {
                coverPicker.value = null
                coverSearch.value = "Capa atualizada."
            } else {
                coverPicker.value = coverPicker.value?.copy(saving = null, error = err)
            }
        }
    }

    fun useFileCover() {
        viewModelScope.launch {
            coverPicker.value = coverPicker.value?.copy(saving = "file", error = null)
            val err = coverRepo.useFileCover(slug)
            if (err == null) {
                coverPicker.value = null
                coverSearch.value = "Capa atualizada com a 1ª página."
            } else {
                coverPicker.value = coverPicker.value?.copy(saving = null, error = err)
            }
        }
    }

    fun closeCoverPicker() {
        pickerJob?.cancel()
        coverPicker.value = null
    }

    /** Gera de novo sinopse/metadados (sobrescreve o que estava salvo). */
    fun refreshMetadata() {
        viewModelScope.launch { metadataRepo.refresh(slug) }
    }

    fun toggleFavorite() {
        val s = state.value.series ?: return
        viewModelScope.launch {
            seriesDao.setCollection(s.slug, !s.inCollection, System.currentTimeMillis())
            scheduler.syncReadingSoon()
        }
    }

    fun download(fileId: String) = viewModelScope.launch { downloadRepo.enqueue(listOf(fileId)) }

    fun downloadAll() = viewModelScope.launch {
        val ids = state.value.editions.filter { it.sourceUri.isEmpty() }.map { it.fileId }
        downloadRepo.enqueue(ids)
    }

    fun removeDownload(fileId: String) = viewModelScope.launch { downloadRepo.remove(fileId) }
}

/** Estado do seletor de capa. [searchedQuery] = termo exatamente como foi pesquisado. */
data class CoverPickerState(
    val query: String = "",
    val searchedQuery: String = "",
    val loading: Boolean = false,
    val results: List<com.app.leitor.data.remote.covers.CoverCandidate> = emptyList(),
    val problems: List<String> = emptyList(),
    /** URL (ou "file") sendo salva. */
    val saving: String? = null,
    val error: String? = null,
)
