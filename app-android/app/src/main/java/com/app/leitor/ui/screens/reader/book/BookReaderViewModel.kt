package com.app.leitor.ui.screens.reader.book

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.datastore.BookFont
import com.app.leitor.data.local.datastore.BookPrefs
import com.app.leitor.data.local.datastore.ColumnsPref
import com.app.leitor.data.local.datastore.DirectionPref
import com.app.leitor.data.local.datastore.TextAlignPref
import com.app.leitor.data.local.db.dao.AnnotationDao
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.ProgressDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.AnnotationEntity
import com.app.leitor.data.local.db.entity.AnnotationKind
import com.app.leitor.data.local.db.entity.ReadingProgressEntity
import com.app.leitor.data.local.db.entity.SeriesEntity
import com.app.leitor.data.reader.ReaderException
import com.app.leitor.data.reader.ReaderFileProvider
import com.app.leitor.data.reader.epub.BookLocator
import com.app.leitor.data.reader.epub.BookServer
import com.app.leitor.data.reader.epub.EpubBook
import com.app.leitor.data.reader.epub.MuPdfBook
import com.app.leitor.data.reader.epub.ReflowBook
import com.app.leitor.data.reader.epub.FontManager
import com.app.leitor.data.reader.epub.SearchHit
import com.app.leitor.data.reader.epub.TocEntry
import com.app.leitor.data.remote.lookup.LookupRepository
import com.app.leitor.data.remote.lookup.LookupResult
import com.app.leitor.workers.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import java.util.UUID
import javax.inject.Inject

data class BookUi(
    val loading: Boolean = true,
    val downloadProgress: Float? = null,
    val error: String? = null,
    val title: String = "",
    val chapter: Int = 0,
    val chapterCount: Int = 0,
    val chapterTitle: String = "",
    val chapterLoading: Boolean = true,
    /** Página dentro do capítulo (0-based) e total de páginas do capítulo. */
    val page: Int = 0,
    val pages: Int = 1,
    /** Progresso global 0..1 e página "virtual" do livro. */
    val progression: Float = 0f,
    val virtualPage: Int = 1,
    val virtualTotal: Int = 1,
    val offset: Int = 0,
    val endOffset: Int = 0,
    val fontDownloading: Boolean = false,
)

/** Trecho selecionado no WebView (deslocamentos de texto do capítulo atual). */
data class Selection(val text: String, val chapter: Int, val start: Int, val end: Int, val context: String = "")

enum class LookupMode { DEFINE, TRANSLATE }

data class LookupState(
    val selection: Selection,
    val mode: LookupMode,
    val target: String,
    val loading: Boolean = true,
    val result: LookupResult? = null,
    val saved: Boolean = false,
)

sealed interface BookEvent {
    data object ToggleControls : BookEvent
    data class OpenUrl(val url: String) : BookEvent
    data class HighlightTapped(val annotation: AnnotationEntity) : BookEvent
    data class Message(val text: String) : BookEvent
}

/** Leitor de livros EPUB (WebView). Fonte de verdade: Room (progresso/anotações) + DataStore (preferências). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BookReaderViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val editionDao: EditionDao,
    private val seriesDao: SeriesDao,
    private val progressDao: ProgressDao,
    private val annotationDao: AnnotationDao,
    private val prefs: AppPreferences,
    private val provider: ReaderFileProvider,
    private val scheduler: SyncScheduler,
    private val fonts: FontManager,
    private val lookupRepo: LookupRepository,
    private val history: com.app.leitor.data.repository.ReadingHistoryRepository,
    private val coverRepo: com.app.leitor.data.repository.CoverRepository,
) : ViewModel() {

    private val fileId: String = checkNotNull(savedState["fileId"])
    private val json = Json { ignoreUnknownKeys = true }

    private val _ui = MutableStateFlow(BookUi())
    val ui: StateFlow<BookUi> = _ui.asStateFlow()

    val bookPrefs: StateFlow<BookPrefs> = prefs.bookPrefs.stateIn(viewModelScope, SharingStarted.Eagerly, BookPrefs())
    val brightness: StateFlow<Float> = prefs.settings.map { it.readerBrightness }
        .stateIn(viewModelScope, SharingStarted.Eagerly, -1f)

    private val slug = MutableStateFlow<String?>(null)
    val series: StateFlow<SeriesEntity?> = slug
        .flatMapLatest { s -> if (s == null) flowOf(null) else seriesDao.observe(s) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Anotações do livro (marcadores, destaques e notas), na ordem do texto. */
    val annotations: StateFlow<List<AnnotationEntity>> = annotationDao.observeByFile(fileId)
        .map { list -> list.sortedWith(compareBy({ locOf(it)?.chapter ?: 0 }, { locOf(it)?.offset ?: 0 })) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _toc = MutableStateFlow<List<TocEntry>>(emptyList())
    val toc: StateFlow<List<TocEntry>> = _toc.asStateFlow()

    private val _search = MutableStateFlow<List<SearchHit>?>(null)
    val searchResults: StateFlow<List<SearchHit>?> = _search.asStateFlow()
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()
    private var lastQuery = ""

    private val _lookup = MutableStateFlow<LookupState?>(null)
    val lookup: StateFlow<LookupState?> = _lookup.asStateFlow()

    /** URL do capítulo a carregar no WebView (muda a cada carga). */
    private val _pageUrl = MutableStateFlow<String?>(null)
    val pageUrl: StateFlow<String?> = _pageUrl.asStateFlow()

    private val jsChannel = Channel<String>(Channel.BUFFERED)
    val jsCommands: Flow<String> = jsChannel.receiveAsFlow()
    private val eventChannel = Channel<BookEvent>(Channel.BUFFERED)
    val events: Flow<BookEvent> = eventChannel.receiveAsFlow()

    private var book: ReflowBook? = null
    var server: BookServer? = null
        private set
    private var nonce = 0
    private var ready = false
    private var readyJob: Job? = null
    private val forceHtml = HashSet<Int>()
    private var lastSavedOffset = -1
    private var lastSavedChapter = -1
    private var screenWidthDp = context.resources.configuration.screenWidthDp
    private var landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private var appliedPrefs: BookPrefs? = null

    init {
        viewModelScope.launch { open() }
        // Preferências mudaram: reaplica no capítulo aberto sem recarregar.
        viewModelScope.launch { prefs.bookPrefs.collect { onPrefsChanged(it) } }
        // Destaques mudaram (criados, editados ou vindos do sync): redesenha no capítulo atual.
        viewModelScope.launch { annotations.collect { if (ready) js("R.setHighlights(${highlightsJson(_ui.value.chapter)})") } }
    }

    private suspend fun open() {
        // OPF do EPUB (série/ordem) lido com o arquivo já no aparelho; não bloqueia a abertura.
        viewModelScope.launch { runCatching { coverRepo.applyEpubSeries(fileId) } }
        try {
            val e = editionDao.get(fileId) ?: throw ReaderException("Edição não encontrada. Atualize a biblioteca.")
            slug.value = e.seriesSlug
            _ui.update { it.copy(title = e.title.substringBeforeLast('.')) }
            val b = provider.openWith(e, { p -> _ui.update { it.copy(downloadProgress = p) } }) { origin ->
                if (e.format.equals("epub", ignoreCase = true)) EpubBook.open(origin)
                else MuPdfBook.open(origin, e.format, java.io.File(context.cacheDir, "books"), fileId)
            }
            withContext(Dispatchers.IO) { b.indexText() }
            book = b
            server = BookServer(b, fonts, context.assets)
            _toc.value = b.toc
            val p0 = prefs.bookPrefs.first()
            if (p0.font.downloadable && !fonts.isAvailable(p0.font)) launchFontDownload(p0.font)

            val saved = progressDao.get(fileId)
            val loc = when {
                saved == null || saved.isCompleted -> BookLocator(0)
                saved.locator != null && saved.totalPages == b.virtualPages ->
                    BookLocator.decode(saved.locator) ?: b.locate((saved.currentPage - 1f) / saved.totalPages)
                else -> b.locate((saved.currentPage - 1f) / saved.totalPages.coerceAtLeast(1))
            }
            _ui.update {
                it.copy(
                    loading = false,
                    downloadProgress = null,
                    title = b.title.ifBlank { it.title },
                    chapterCount = b.chapterCount,
                    virtualTotal = b.virtualPages,
                )
            }
            lastCompleted = saved?.isCompleted == true
            lastVirtualPage = if (lastCompleted) 0 else saved?.currentPage ?: 0
            history.begin(fileId)
            load(loc.chapter, target("offset", offset = loc.offset))
        } catch (e: ReaderException) {
            _ui.update { it.copy(loading = false, error = e.message ?: "Não foi possível abrir o livro.") }
        } catch (e: Exception) {
            _ui.update { it.copy(loading = false, error = "Não foi possível abrir o livro.") }
        }
    }

    // ------------------------------------------------------------------ Capítulos

    private fun target(type: String, offset: Int = 0, anchor: String? = null, query: String? = null, occurrence: Int = 0) =
        buildJsonObject {
            put("type", type)
            put("offset", offset)
            anchor?.let { put("anchor", it) }
            query?.let { put("query", it) }
            put("occurrence", occurrence)
        }

    private fun load(chapter: Int, target: JsonObject) {
        val b = book ?: return
        val c = chapter.coerceIn(0, (b.chapterCount - 1))
        nonce++
        ready = false
        _pinchScale.value = null
        val n = nonce
        val p = bookPrefs.value
        appliedPrefs = p
        server?.config = "window.__RCFG=" + buildJsonObject {
            put("nonce", n)
            put("settings", settingsJson(p))
            put("target", target)
            put("highlights", highlightsJson(c))
            put("hasPrev", c > 0)
            put("hasNext", c < (b.chapterCount - 1))
        }.toString() + ";"
        _ui.update { it.copy(chapter = c, chapterTitle = b.chapterTitle(c), chapterLoading = true) }
        _pageUrl.value = BookServer.chapterUrl(b.chapterPath(c), c in forceHtml, version = n)
        readyJob?.cancel()
        readyJob = viewModelScope.launch {
            delay(4_000)
            if (ready || n != nonce) return@launch
            // XHTML malformado quebra o parser estrito: recarrega o capítulo como HTML.
            if (c !in forceHtml) {
                forceHtml += c
                load(c, target)
            } else {
                _ui.update { it.copy(chapterLoading = false) }
            }
        }
    }

    fun goToChapter(chapter: Int, anchor: String? = null) {
        load(chapter, if (anchor != null) target("anchor", anchor = anchor) else target("start"))
    }

    fun nextChapter() { val c = _ui.value.chapter; if (c < _ui.value.chapterCount - 1) load(c + 1, target("start")) }
    fun prevChapter() { val c = _ui.value.chapter; if (c > 0) load(c - 1, target("start")) }

    /** Slider de progresso do livro (0..1). */
    fun seekTo(progression: Float) {
        val b = book ?: return
        val loc = b.locate(progression)
        if (loc.chapter == _ui.value.chapter && ready) js("R.goToOffset(${loc.offset})")
        else load(loc.chapter, target("offset", offset = loc.offset))
    }

    fun goToLocator(raw: String) {
        val loc = BookLocator.decode(raw) ?: return
        if (loc.chapter == _ui.value.chapter && ready) js("R.goToOffset(${loc.offset})")
        else load(loc.chapter, target("offset", offset = loc.offset))
    }

    fun turn(direction: Int) = js("R.turn($direction)")

    private fun js(code: String) { jsChannel.trySend(code) }

    // ------------------------------------------------------------------ Ponte com o WebView

    fun onBridge(type: String, data: String) {
        val o = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
        when (type) {
            "ready" -> if (o["nonce"]?.jsonPrimitive?.intOrNull == nonce) {
                ready = true
                readyJob?.cancel()
                _ui.update { it.copy(chapterLoading = false) }
                // Preferências mudaram enquanto o capítulo carregava.
                if (appliedPrefs != bookPrefs.value) applyPrefs(bookPrefs.value)
            }
            "pos" -> if (ready) onPosition(
                o.int("page"), o.int("pages").coerceAtLeast(1), o.int("offset"), o.int("end"),
            )
            "edge" -> if (ready) onEdge(o.int("dir"))
            "pinch" -> onPinch(o.int("percent"), o["phase"]?.jsonPrimitive?.contentOrNull == "end")
            "pinchScale" -> _pinchScale.value = PinchScale(
                o["scale"]?.jsonPrimitive?.floatOrNull ?: 1f,
                o["x"]?.jsonPrimitive?.floatOrNull ?: 0f,
                o["y"]?.jsonPrimitive?.floatOrNull ?: 0f,
            ).takeIf { it.scale != 1f }
            "fontSize" -> o.int("percent").takeIf { it in 60..250 }?.let { pct ->
                // A página já está diagramada nesse tamanho (pinça ao vivo): só grava, sem reaplicar.
                appliedPrefs = (appliedPrefs ?: bookPrefs.value).copy(fontSize = pct)
                updatePrefs { it.copy(fontSize = pct) }
            }
            "tap" -> eventChannel.trySend(BookEvent.ToggleControls)
            "link" -> o["href"]?.jsonPrimitive?.contentOrNull?.let(::onLink)
            "hl" -> o["id"]?.jsonPrimitive?.contentOrNull?.let { id ->
                annotations.value.firstOrNull { it.id == id }?.let { eventChannel.trySend(BookEvent.HighlightTapped(it)) }
            }
        }
    }

    private fun JsonObject.int(key: String): Int = this[key]?.jsonPrimitive?.intOrNull ?: 0

    /** HUD da pinça: mostra o percentual enquanto os dedos se movem e some logo após soltar. */
    private val _pinchPercent = MutableStateFlow<Int?>(null)
    val pinchPercent: StateFlow<Int?> = _pinchPercent.asStateFlow()
    private var pinchHideJob: kotlinx.coroutines.Job? = null

    /** Escala visual do WebView durante a pinça quando o reflow ao vivo fica pesado (null = 1x). */
    data class PinchScale(val scale: Float, val x: Float, val y: Float)
    private val _pinchScale = MutableStateFlow<PinchScale?>(null)
    val pinchScale: StateFlow<PinchScale?> = _pinchScale.asStateFlow()

    private fun onPinch(percent: Int, end: Boolean) {
        pinchHideJob?.cancel()
        if (end) {
            pinchHideJob = viewModelScope.launch { kotlinx.coroutines.delay(600); _pinchPercent.value = null }
        } else {
            _pinchPercent.value = percent.takeIf { it in 60..250 }
        }
    }

    private fun onPosition(page: Int, pages: Int, offset: Int, end: Int) {
        val b = book ?: return
        val c = _ui.value.chapter
        val progression = b.progression(c, offset)
        val atBookEnd = c == (b.chapterCount - 1) && page >= pages - 1
        val total = b.virtualPages
        val vPage = if (atBookEnd) total else ((progression * total).toInt() + 1).coerceIn(1, total)
        _ui.update {
            it.copy(
                page = page, pages = pages, offset = offset, endOffset = maxOf(end, offset),
                progression = if (atBookEnd) 1f else progression, virtualPage = vPage,
            )
        }
        if (offset != lastSavedOffset || c != lastSavedChapter) {
            lastSavedOffset = offset
            lastSavedChapter = c
            val ahead = if (lastVirtualPage > 0) (vPage - lastVirtualPage).coerceIn(0, 50) else 0
            lastVirtualPage = vPage
            saveProgress(c, offset, vPage, total, atBookEnd || progression >= 0.98f, ahead)
        }
    }

    private var lastCompleted = false
    private var lastVirtualPage = 0

    private fun saveProgress(chapter: Int, offset: Int, page: Int, total: Int, completed: Boolean, pagesAhead: Int = 0) {
        lastCompleted = completed
        val entity = ReadingProgressEntity(
            fileId = fileId,
            seriesSlug = slug.value ?: return,
            currentPage = page,
            totalPages = total,
            isCompleted = completed,
            updatedAt = System.currentTimeMillis(),
            isDirty = true,
            locator = BookLocator(chapter, offset).encode(),
        )
        viewModelScope.launch(Dispatchers.IO) {
            progressDao.upsert(entity)
            history.onActivity(fileId, pagesAhead, completed)
            scheduler.syncReadingSoon()
        }
    }

    private fun onEdge(dir: Int) {
        val c = _ui.value.chapter
        val last = _ui.value.chapterCount - 1
        when {
            dir > 0 && c < last -> load(c + 1, target("start"))
            dir < 0 && c > 0 -> load(c - 1, target("end"))
            dir > 0 -> eventChannel.trySend(BookEvent.Message("Fim do livro"))
        }
    }

    private fun onLink(href: String) {
        val uri = runCatching { Uri.parse(href) }.getOrNull() ?: return
        val b = book ?: return
        if (uri.host == BookServer.HOST && uri.path?.startsWith("/epub/") == true) {
            val path = uri.path!!.removePrefix("/epub/")
            val chapter = b.chapterOf(path)
            val anchor = uri.fragment?.takeIf { it.isNotBlank() }
            if (chapter < 0) return
            if (chapter == _ui.value.chapter && anchor != null && ready) js("R.goToAnchor(${jsString(anchor)})")
            else goToChapter(chapter, anchor)
        } else if (uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "mailto") {
            eventChannel.trySend(BookEvent.OpenUrl(href))
        }
    }

    // ------------------------------------------------------------------ Preferências

    fun updatePrefs(transform: (BookPrefs) -> BookPrefs) {
        viewModelScope.launch { prefs.updateBookPrefs(transform) }
    }

    /**
     * Prévia ao vivo (slider sendo arrastado): aplica no capítulo aberto sem gravar no DataStore.
     * A gravação vem depois por [updatePrefs] com o mesmo valor; como [appliedPrefs] já é igual,
     * não há segundo reflow.
     */
    fun previewPrefs(transform: (BookPrefs) -> BookPrefs) {
        if (!ready) return
        val p = transform(appliedPrefs ?: bookPrefs.value)
        if (p == appliedPrefs) return
        appliedPrefs = p
        js("R.preview(${settingsJson(p)})")
    }

    /** Painel fechado: se ficou alguma prévia não gravada (ex.: fechou arrastando), volta ao salvo. */
    fun endPreview() {
        viewModelScope.launch {
            delay(400)
            if (ready && appliedPrefs != bookPrefs.value) applyPrefs(bookPrefs.value)
        }
    }

    fun setBrightness(value: Float) {
        viewModelScope.launch { prefs.setReaderBrightness(value) }
    }

    fun applyPreset(slot: String) {
        val preset = bookPrefs.value.presets[slot] ?: return
        updatePrefs { it.withPreset(preset) }
        setBrightness(preset.brightness)
    }

    fun savePreset(slot: String) {
        val current = bookPrefs.value.toPreset(brightness.value)
        updatePrefs { it.copy(presets = it.presets + (slot to current)) }
        eventChannel.trySend(BookEvent.Message("Tema salvo"))
    }

    fun onScreenChanged(widthDp: Int, isLandscape: Boolean) {
        if (widthDp == screenWidthDp && isLandscape == landscape) return
        screenWidthDp = widthDp
        landscape = isLandscape
        if (ready) applyPrefs(bookPrefs.value)
    }

    private fun onPrefsChanged(p: BookPrefs) {
        if (p.font.downloadable && !fonts.isAvailable(p.font)) launchFontDownload(p.font)
        if (ready && appliedPrefs != p) applyPrefs(p)
    }

    private fun applyPrefs(p: BookPrefs) {
        appliedPrefs = p
        val c = _ui.value.chapter
        val count = _ui.value.chapterCount
        js("R.apply(${settingsJson(p)}, ${c > 0}, ${c < count - 1})")
    }

    private var fontJob: Job? = null

    private fun launchFontDownload(font: BookFont) {
        if (fontJob?.isActive == true) return
        fontJob = viewModelScope.launch {
            _ui.update { it.copy(fontDownloading = true) }
            val ok = fonts.ensure(font)
            _ui.update { it.copy(fontDownloading = false) }
            if (ok) {
                if (ready && bookPrefs.value.font == font) applyPrefs(bookPrefs.value)
            } else {
                eventChannel.trySend(BookEvent.Message("Não foi possível baixar a fonte ${font.label}. Usando uma fonte do sistema até haver conexão."))
            }
        }
    }

    /** Direção efetiva: preferência da pessoa ou a do livro (mangás/obras orientais). */
    fun effectiveRtl(p: BookPrefs = bookPrefs.value): Boolean = when (p.direction) {
        DirectionPref.RTL -> true
        DirectionPref.LTR -> false
        DirectionPref.AUTO -> book?.rtl == true
    }

    private fun settingsJson(p: BookPrefs) = buildJsonObject {
        val font = p.font
        put("font", font.css ?: "")
        put("fontFaces", fonts.fontFaceCss(font))
        put("fontSize", p.fontSize)
        put("weight", p.fontWeight)
        put("lineHeight", p.lineHeight)
        put("paraSpacing", p.paragraphSpacing)
        put("wordSpacing", p.wordSpacing)
        put("letterSpacing", p.letterSpacing)
        put(
            "align",
            when (p.textAlign) {
                TextAlignPref.PUBLISHER -> "publisher"
                TextAlignPref.LEFT -> "left"
                TextAlignPref.JUSTIFY -> "justify"
                TextAlignPref.CENTER -> "center"
            },
        )
        put("hyphens", p.hyphenate)
        put("bg", hex(p.theme.background))
        put("fg", hex(p.theme.text))
        put("link", hex(p.theme.link))
        put("dark", p.theme.dark)
        put("marginH", p.marginHorizontal)
        put("marginV", p.marginVertical)
        val two = when (p.columns) {
            ColumnsPref.ONE -> false
            ColumnsPref.TWO -> true
            ColumnsPref.AUTO -> screenWidthDp >= 600 && landscape
        }
        put("columns", if (two && !p.scroll) 2 else 1)
        put("scroll", p.scroll)
        put("animations", p.animations)
        put("tapToTurn", p.tapToTurn)
        put("rtl", effectiveRtl(p))
    }

    private fun hex(argb: Long) = String.format("#%06X", argb and 0xFFFFFF)

    // ------------------------------------------------------------------ Anotações

    private fun locOf(a: AnnotationEntity): BookLocator? = BookLocator.decode(a.locator)

    private fun highlightsJson(chapter: Int) = buildJsonArray {
        annotations.value.filter { it.kind == AnnotationKind.HIGHLIGHT }.forEach { a ->
            val loc = locOf(a) ?: return@forEach
            if (loc.chapter != chapter || loc.end <= loc.offset) return@forEach
            add(
                buildJsonObject {
                    put("id", a.id)
                    put("start", loc.offset)
                    put("end", loc.end)
                    put("color", a.color.ifBlank { "yellow" })
                    put("note", a.note)
                },
            )
        }
    }

    private fun virtualPageAt(chapter: Int, offset: Int): Int {
        val b = book ?: return 1
        val total = b.virtualPages
        return ((b.progression(chapter, offset) * total).toInt() + 1).coerceIn(1, total)
    }

    /** Marcador na página atual: cria, ou remove os que já estão nela. */
    fun toggleBookmark() {
        val s = _ui.value
        val b = book ?: return
        val existing = bookmarksOnPage()
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (existing.isNotEmpty()) {
                existing.forEach { annotationDao.upsert(it.copy(isDeleted = true, updatedAt = now, isDirty = true)) }
            } else {
                annotationDao.upsert(
                    AnnotationEntity(
                        id = "$fileId:bm:${s.chapter}:${s.offset}",
                        fileId = fileId,
                        page = virtualPageAt(s.chapter, s.offset),
                        isBookmark = true,
                        updatedAt = now,
                        isDirty = true,
                        kind = AnnotationKind.BOOKMARK,
                        locator = BookLocator(s.chapter, s.offset).encode(),
                        quote = b.textAt(s.chapter, s.offset, 120),
                    ),
                )
            }
            scheduler.syncReadingSoon()
        }
    }

    fun bookmarksOnPage(list: List<AnnotationEntity> = annotations.value, s: BookUi = _ui.value): List<AnnotationEntity> =
        list.filter { a ->
            a.kind == AnnotationKind.BOOKMARK && locOf(a)?.let { it.chapter == s.chapter && it.offset in s.offset..s.endOffset } == true
        }

    /** Pede ao WebView o trecho selecionado. */
    fun parseSelection(raw: String?): Selection? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val text = o["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val start = o["start"]?.jsonPrimitive?.int ?: return null
        val end = o["end"]?.jsonPrimitive?.int ?: return null
        if (text.isEmpty() || end <= start) return null
        val context = o["context"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return Selection(text, _ui.value.chapter, start, end, context)
    }

    fun addHighlight(sel: Selection, color: String = "yellow", note: String = "") {
        val now = System.currentTimeMillis()
        val entity = AnnotationEntity(
            id = "$fileId:hl:${UUID.randomUUID()}",
            fileId = fileId,
            page = virtualPageAt(sel.chapter, sel.start),
            note = note.trim(),
            updatedAt = now,
            isDirty = true,
            kind = AnnotationKind.HIGHLIGHT,
            locator = BookLocator(sel.chapter, sel.start, sel.end).encode(),
            quote = sel.text.take(2000),
            color = color,
        )
        viewModelScope.launch(Dispatchers.IO) {
            annotationDao.upsert(entity)
            scheduler.syncReadingSoon()
        }
        js("R.clearSelection()")
    }

    fun updateAnnotation(a: AnnotationEntity, note: String = a.note, color: String = a.color) {
        viewModelScope.launch(Dispatchers.IO) {
            annotationDao.upsert(a.copy(note = note.trim(), color = color, updatedAt = System.currentTimeMillis(), isDirty = true))
            scheduler.syncReadingSoon()
        }
    }

    fun deleteAnnotation(a: AnnotationEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            annotationDao.upsert(a.copy(isDeleted = true, updatedAt = System.currentTimeMillis(), isDirty = true))
            scheduler.syncReadingSoon()
        }
    }

    fun chapterTitleOf(a: AnnotationEntity): String =
        locOf(a)?.let { book?.chapterTitle(it.chapter) } ?: "Página ${a.page}"

    fun toggleFavorite() {
        val s = series.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            seriesDao.setCollection(s.slug, !s.inCollection, System.currentTimeMillis())
            scheduler.syncReadingSoon()
        }
    }

    // ------------------------------------------------------------------ Busca

    fun search(query: String) {
        val b = book ?: return
        lastQuery = query.trim()
        if (lastQuery.length < 2) { _search.value = null; return }
        viewModelScope.launch {
            _searching.value = true
            _search.value = withContext(Dispatchers.Default) { b.search(lastQuery) }
            _searching.value = false
        }
    }

    fun openSearchHit(hit: SearchHit) {
        if (hit.chapter == _ui.value.chapter && ready) js("R.find(${jsString(lastQuery)}, ${hit.occurrence})")
        else load(hit.chapter, target("search", query = lastQuery, occurrence = hit.occurrence))
    }

    fun clearSearch() {
        _search.value = null
        js("R.clearSearch()")
    }

    fun chapterTitle(chapter: Int): String = book?.chapterTitle(chapter) ?: ""

    // ------------------------------------------------------------------ Dicionário e tradução

    fun startLookup(sel: Selection, mode: LookupMode) {
        val target = bookPrefs.value.translateTarget
        _lookup.value = LookupState(sel, mode, target)
        runLookup()
    }

    fun setLookupTarget(lang: String) {
        val s = _lookup.value ?: return
        updatePrefs { it.copy(translateTarget = lang) }
        _lookup.value = s.copy(target = lang, loading = true, result = null, saved = false)
        runLookup()
    }

    fun setLookupMode(mode: LookupMode) {
        _lookup.update { it?.copy(mode = mode, saved = false) }
    }

    fun retryLookup() {
        _lookup.update { it?.copy(loading = true, result = null) }
        runLookup()
    }

    private fun runLookup() {
        val s = _lookup.value ?: return
        viewModelScope.launch {
            val r = lookupRepo.lookup(s.selection.text, s.target, s.selection.context)
            _lookup.update { cur -> if (cur?.selection == s.selection && cur.target == s.target) cur.copy(loading = false, result = r) else cur }
        }
    }

    /** Salva o significado/tradução como nota vinculada ao trecho (sincroniza com o resto). */
    fun saveLookupAsNote() {
        val s = _lookup.value ?: return
        val r = s.result as? LookupResult.Success ?: return
        val note = when (s.mode) {
            LookupMode.DEFINE -> buildString {
                append("Significado: ")
                if (r.definitions.isNotEmpty()) {
                    append(r.definitions.take(3).joinToString("; ") { d -> (if (d.partOfSpeech.isNotBlank()) "(${d.partOfSpeech}) " else "") + d.gloss })
                } else {
                    append(r.translation)
                }
            }
            LookupMode.TRANSLATE -> "Tradução (${r.sourceLang.ifBlank { "auto" }} → ${r.targetLang}): ${r.translation}"
        }
        addHighlight(s.selection, color = "blue", note = note)
        _lookup.value = s.copy(saved = true)
    }

    fun closeLookup() { _lookup.value = null }

    fun isOnline() = lookupRepo.isOnline()

    /** App em segundo plano / de volta: pausa e retoma o tempo de leitura (calendário). */
    fun onBackground() = history.endAsync(fileId, lastCompleted)

    fun onForeground() {
        if (book != null) viewModelScope.launch { history.begin(fileId) }
    }

    override fun onCleared() {
        if (book != null) history.endAsync(fileId, lastCompleted)
        readyJob?.cancel()
        book?.close()
        book = null
        super.onCleared()
    }

    companion object {
        fun jsString(s: String): String = kotlinx.serialization.json.JsonPrimitive(s).toString()
    }
}
