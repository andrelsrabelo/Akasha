package com.app.leitor.ui.screens.reader

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.datastore.AppSettings
import com.app.leitor.data.local.datastore.ReadingMode
import com.app.leitor.data.local.db.dao.AnnotationDao
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.ProgressDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.AnnotationEntity
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.db.entity.ReadingProgressEntity
import com.app.leitor.data.local.db.entity.SeriesEntity
import com.app.leitor.data.reader.PageLoader
import com.app.leitor.data.reader.PageSource
import com.app.leitor.data.reader.ReflowLayout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import com.app.leitor.data.reader.ReaderException
import com.app.leitor.data.reader.ReaderFileProvider
import com.app.leitor.workers.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

sealed interface ReaderUi {
    /** EPUB: aberto pelo leitor de livros (BookReaderScreen), com tipografia, temas e anotações por trecho. */
    data object Book : ReaderUi
    data class Loading(val progress: Float?) : ReaderUi
    data class Error(val message: String) : ReaderUi
    data class Ready(
        val pageCount: Int,
        val startIndex: Int,
        val reflowable: Boolean = false,
        /** Muda quando o livro é repaginado (troca de fonte) para recriar a tela de leitura. */
        val version: Int = 0,
    ) : ReaderUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val editionDao: EditionDao,
    private val seriesDao: SeriesDao,
    private val progressDao: ProgressDao,
    private val annotationDao: AnnotationDao,
    private val prefs: AppPreferences,
    private val provider: ReaderFileProvider,
    private val scheduler: SyncScheduler,
    private val covers: com.app.leitor.data.local.storage.CoverCache,
    private val history: com.app.leitor.data.repository.ReadingHistoryRepository,
) : ViewModel() {

    private val fileId: String = checkNotNull(savedState["fileId"])

    private val _ui = MutableStateFlow<ReaderUi>(ReaderUi.Loading(null))
    val ui: StateFlow<ReaderUi> = _ui.asStateFlow()

    private val _currentIndex = MutableStateFlow(0)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val edition = MutableStateFlow<EditionEntity?>(null)
    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    val settings: StateFlow<AppSettings?> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val annotations: StateFlow<List<AnnotationEntity>> = annotationDao.observeByFile(fileId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val series: StateFlow<SeriesEntity?> = edition
        .flatMapLatest { e -> if (e == null) flowOf(null) else seriesDao.observe(e.seriesSlug) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private var loader: PageLoader? = null
    private var pageCount = 0
    private var slug = ""

    /** Pouca memória no sistema: descarta o cache de páginas (as visíveis são recarregadas). */
    private val memoryCallbacks = object : android.content.ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) loader?.trim()
        }
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
        override fun onLowMemory() { loader?.trim() }
    }

    init {
        context.registerComponentCallbacks(memoryCallbacks)
        viewModelScope.launch { open() }
    }

    private var source: PageSource? = null
    private var layoutVersion = 0

    /** Página de livro (EPUB/MOBI/FB2) = tamanho da tela em dp; fonte base 16 × escala escolhida. */
    private fun currentLayout(fontScale: Float): ReflowLayout {
        val dm = context.resources.displayMetrics
        return ReflowLayout(dm.widthPixels / dm.density, dm.heightPixels / dm.density, 16f * fontScale)
    }

    /**
     * Como no app Web: a edição aberta já está no aparelho, então a capa sai da 1ª página
     * sem nenhuma requisição extra ao Drive. Só preenche capas que faltam (não troca escolha manual).
     */
    private fun saveCoverIfMissing(e: EditionEntity) {
        if (covers.exists(e.coverPath)) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bmp = loader?.load(0) ?: return@runCatching
                val path = covers.saveBitmap(e.fileId, bmp)
                editionDao.setCover(e.fileId, path)
                val s = seriesDao.get(e.seriesSlug)
                if (s != null && !covers.exists(s.coverPath)) seriesDao.setCover(s.slug, path)
            }
        }
    }

    private suspend fun open() {
        try {
            val e = editionDao.get(fileId) ?: throw ReaderException("Edição não encontrada. Atualize a biblioteca.")
            edition.value = e
            slug = e.seriesSlug
            _title.value = e.title.substringBeforeLast('.')
            if (e.format.lowercase() in com.app.leitor.data.reader.Formats.REFLOW_BOOKS) {
                _ui.value = ReaderUi.Book
                return
            }
            val fontScale = prefs.settings.first().readerFontScale
            val src = provider.open(e, currentLayout(fontScale)) { _ui.value = ReaderUi.Loading(it) }
            if (src.pageCount == 0) {
                src.close()
                throw ReaderException("Nenhuma página encontrada neste arquivo.")
            }
            source = src
            pageCount = src.pageCount
            loader = PageLoader(src, { context.resources.displayMetrics.widthPixels }, viewModelScope)
            saveCoverIfMissing(e)
            history.begin(fileId)

            val saved = progressDao.get(fileId)
            lastCompleted = saved?.isCompleted == true
            // Concluída reabre do início. Se o total mudou (livro repaginado em outra fonte/tela ou no PC),
            // retoma na mesma proporção do livro.
            val start = when {
                saved == null || saved.isCompleted -> 0
                saved.totalPages > 0 && saved.totalPages != pageCount ->
                    ((saved.currentPage - 1).toFloat() * pageCount / saved.totalPages).roundToInt()
                else -> saved.currentPage - 1
            }.coerceIn(0, pageCount - 1)
            _currentIndex.value = start
            _ui.value = ReaderUi.Ready(pageCount, start, src.isReflowable, layoutVersion)
            loader?.prefetch(start)
        } catch (e: ReaderException) {
            _ui.value = ReaderUi.Error(e.message ?: "Não foi possível abrir a edição.")
        } catch (e: Exception) {
            _ui.value = ReaderUi.Error("Não foi possível abrir a edição.")
        }
    }

    /** A+ / A− em livros de texto: repagina mantendo a posição proporcional. */
    fun changeFontSize(step: Float) {
        val src = source ?: return
        if (!src.isReflowable) return
        viewModelScope.launch {
            val scale = ((settings.value?.readerFontScale ?: 1f) + step).coerceIn(0.7f, 2.0f)
            prefs.setReaderFontScale(scale)
            val fraction = if (pageCount > 0) _currentIndex.value.toFloat() / pageCount else 0f
            val newCount = withContext(Dispatchers.IO) { src.relayout(currentLayout(scale)) }
            loader?.trim()
            loader = PageLoader(src, { context.resources.displayMetrics.widthPixels }, viewModelScope)
            pageCount = newCount
            val index = (fraction * newCount).roundToInt().coerceIn(0, (newCount - 1).coerceAtLeast(0))
            _currentIndex.value = index
            layoutVersion++
            _ui.value = ReaderUi.Ready(newCount, index, true, layoutVersion)
            saveProgress(index)
        }
    }

    /** App foi para segundo plano: solta bitmaps (a posição já está salva no Room). */
    fun onBackground() {
        loader?.trim()
        history.endAsync(fileId, lastCompleted)
    }

    /** Voltou ao app: volta a contar o tempo de leitura (calendário). */
    fun onForeground() {
        if (pageCount > 0) viewModelScope.launch { history.begin(fileId) }
    }

    /** Concluída agora (para fechar a leitura no calendário ao sair). */
    private var lastCompleted = false

    fun peekPage(index: Int): Bitmap? = loader?.peek(index)
    suspend fun loadPage(index: Int): Bitmap? = loader?.load(index)

    /** Página dupla com zoom > 2x: recarrega com 2x a largura da tela para o texto ficar nítido. */
    suspend fun loadPageHiRes(index: Int): Bitmap? =
        loader?.loadHiRes(index, context.resources.displayMetrics.widthPixels * 2)

    /** Chamado pela UI a cada mudança de página (0-based). Grava no Room NA HORA (Local-First). */
    fun onPageChanged(index: Int) {
        if (pageCount == 0 || index !in 0 until pageCount) return
        val pagesAhead = (index - _currentIndex.value).coerceAtLeast(0)
        val changed = index != _currentIndex.value
        _currentIndex.value = index
        loader?.prefetch(index)
        if (changed) saveProgress(index, pagesAhead)
    }

    private fun saveProgress(index: Int, pagesAhead: Int = 0) {
        val page = index + 1
        val total = pageCount
        val percentage = (page * 100.0 / total).roundToInt()
        val completed = page >= total || percentage >= 98 // mesma regra do app Web
        lastCompleted = completed
        val entity = ReadingProgressEntity(
            fileId = fileId,
            seriesSlug = slug,
            currentPage = page,
            totalPages = total,
            isCompleted = completed,
            updatedAt = System.currentTimeMillis(), // UTC (epoch)
            isDirty = true,
        )
        viewModelScope.launch(Dispatchers.IO) {
            progressDao.upsert(entity)
            scheduler.syncReadingSoon()
            history.onActivity(fileId, pagesAhead, completed)
        }
    }

    /** "Resetar leitura": volta a edição para não lida (o leitor vai para a 1ª página). */
    fun resetReading() {
        lastCompleted = false
        viewModelScope.launch { history.resetProgress(listOf(fileId)); history.begin(fileId) }
    }

    // ---- Marcadores e anotações (por página, 1-based) ----

    fun toggleBookmark() {
        val page = _currentIndex.value + 1
        val id = "$fileId:bm:$page"
        viewModelScope.launch(Dispatchers.IO) {
            val existing = annotationDao.get(id)
            val now = System.currentTimeMillis()
            val entity = if (existing != null && !existing.isDeleted) existing.copy(isDeleted = true, updatedAt = now, isDirty = true)
            else AnnotationEntity(id, fileId, page, note = existing?.note.orEmpty(), isBookmark = true, updatedAt = now, isDeleted = false, isDirty = true)
            annotationDao.upsert(entity)
            scheduler.syncReadingSoon()
        }
    }

    fun saveNote(note: String) {
        val page = _currentIndex.value + 1
        val id = "$fileId:note:$page"
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val trimmed = note.trim()
            val existing = annotationDao.get(id)
            if (trimmed.isEmpty() && existing == null) return@launch
            annotationDao.upsert(
                AnnotationEntity(id, fileId, page, note = trimmed, isBookmark = false, updatedAt = now, isDeleted = trimmed.isEmpty(), isDirty = true),
            )
            scheduler.syncReadingSoon()
        }
    }

    fun deleteAnnotation(a: AnnotationEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            annotationDao.upsert(a.copy(isDeleted = true, updatedAt = System.currentTimeMillis(), isDirty = true))
            scheduler.syncReadingSoon()
        }
    }

    /** Favoritar = adicionar a série à Coleção (`user_collection`, igual ao app Web). */
    fun toggleFavorite() {
        val s = series.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            seriesDao.setCollection(s.slug, !s.inCollection, System.currentTimeMillis())
            scheduler.syncReadingSoon()
        }
    }

    fun setMode(mode: ReadingMode) {
        viewModelScope.launch { prefs.setReadingMode(mode) }
    }

    fun setBrightness(value: Float) {
        viewModelScope.launch { prefs.setReaderBrightness(value) }
    }

    override fun onCleared() {
        if (pageCount > 0) history.endAsync(fileId, lastCompleted)
        context.unregisterComponentCallbacks(memoryCallbacks)
        loader?.close()
        loader = null
        super.onCleared()
    }
}
