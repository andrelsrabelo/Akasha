package com.app.leitor.data.local.datastore

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "app_prefs")

object FolderKind {
    const val COMICS = "comics"
    const val BOOKS = "books"
}

object SourceType {
    const val GDRIVE = "gdrive"
    const val LOCAL = "local"
}

/** Configuração de uma pasta de biblioteca (HQs & Mangás ou Livros). */
data class FolderConfig(
    val sourceType: String, // SourceType.*
    val gdriveFolderUrl: String? = null,
    val gdriveRootFolderId: String? = null,
    val localDirectoryUri: String? = null,
) {
    val isConfigured: Boolean
        get() = when (sourceType) {
            SourceType.GDRIVE -> !gdriveRootFolderId.isNullOrBlank()
            SourceType.LOCAL -> !localDirectoryUri.isNullOrBlank()
            else -> false
        }

    /** Identidade da origem: se mudar, a biblioteca em cache daquela pasta é descartada. */
    val identity: String
        get() = if (sourceType == SourceType.LOCAL) "local:$localDirectoryUri" else "gdrive:$gdriveRootFolderId"
}

enum class ReadingMode { LTR, RTL, WEBTOON }

data class AppSettings(
    val comicsFolder: FolderConfig?,
    val booksFolder: FolderConfig?,
    val readingMode: ReadingMode,
    val onboardingDone: Boolean,
    /** true = mudança local ainda não enviada ao Supabase. */
    val settingsDirty: Boolean = false,
    /** 0.05..1 = fixo no leitor; -1 = brilho do sistema. */
    val readerBrightness: Float = -1f,
    /** Escala da fonte dos livros de texto (EPUB/MOBI/FB2). */
    val readerFontScale: Float = 1f,
    /** Downloads offline só em rede não medida (Wi‑Fi). */
    val downloadWifiOnly: Boolean = false,
    /** Módulo escolhido após o login: FolderKind.COMICS ou FolderKind.BOOKS (null = ainda não escolheu). */
    val activeModule: String? = null,
) {
    val hasAnyFolder: Boolean
        get() = comicsFolder?.isConfigured == true || booksFolder?.isConfigured == true

    fun folder(kind: String): FolderConfig? = if (kind == FolderKind.BOOKS) booksFolder else comicsFolder
}

@Singleton
class AppPreferences @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private class FolderKeys(
        val type: Preferences.Key<String>,
        val url: Preferences.Key<String>,
        val rootId: Preferences.Key<String>,
        val localUri: Preferences.Key<String>,
    )

    private object Keys {
        val comics = FolderKeys(
            stringPreferencesKey("comics_source_type"),
            stringPreferencesKey("comics_gdrive_url"),
            stringPreferencesKey("comics_gdrive_root_id"),
            stringPreferencesKey("comics_local_uri"),
        )
        val books = FolderKeys(
            stringPreferencesKey("books_source_type"),
            stringPreferencesKey("books_gdrive_url"),
            stringPreferencesKey("books_gdrive_root_id"),
            stringPreferencesKey("books_local_uri"),
        )
        val readingMode = stringPreferencesKey("reading_mode")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val settingsDirty = booleanPreferencesKey("settings_dirty")
        val brightness = floatPreferencesKey("reader_brightness")
        val fontScale = floatPreferencesKey("reader_font_scale")
        val wifiOnly = booleanPreferencesKey("download_wifi_only")
        val activeModule = stringPreferencesKey("active_module")
        val booksListView = booleanPreferencesKey("books_list_view")
        val readingSyncAt = longPreferencesKey("reading_sync_at")
        val readingSyncFailed = booleanPreferencesKey("reading_sync_failed")
    }

    /** Resultado da última sincronização de leitura (progresso/anotações/coleção/calendário). */
    data class ReadingSyncState(val lastOkAt: Long?, val failed: Boolean)

    val readingSync: Flow<ReadingSyncState> = context.dataStore.data
        .map { ReadingSyncState(it[Keys.readingSyncAt], it[Keys.readingSyncFailed] ?: false) }
        .distinctUntilChanged()

    /** Grava o resultado de uma rodada de sync; `lastOkAt` só avança quando a rodada inteira deu certo. */
    suspend fun setReadingSyncResult(failed: Boolean) {
        context.dataStore.edit {
            it[Keys.readingSyncFailed] = failed
            if (!failed) it[Keys.readingSyncAt] = System.currentTimeMillis()
        }
    }

    /** Emite somente após a primeira leitura do disco (hidratação). */
    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            comicsFolder = p.folder(Keys.comics),
            booksFolder = p.folder(Keys.books),
            readingMode = p[Keys.readingMode]?.let { runCatching { ReadingMode.valueOf(it) }.getOrNull() }
                ?: ReadingMode.LTR,
            onboardingDone = p[Keys.onboardingDone] ?: false,
            settingsDirty = p[Keys.settingsDirty] ?: false,
            readerBrightness = p[Keys.brightness] ?: -1f,
            readerFontScale = p[Keys.fontScale] ?: 1f,
            downloadWifiOnly = p[Keys.wifiOnly] ?: false,
            activeModule = p[Keys.activeModule],
        )
    }

    /** Módulo ativo (HQs ou Livros); cada tela mostra só esse tipo. */
    val module: Flow<String> = settings.map { it.activeModule ?: FolderKind.COMICS }.distinctUntilChanged()

    /** Biblioteca de Livros em lista (true) ou em grade de capas (false, padrão). */
    val booksListView: Flow<Boolean> = context.dataStore.data.map { it[Keys.booksListView] ?: false }.distinctUntilChanged()

    suspend fun setBooksListView(on: Boolean) {
        context.dataStore.edit { it[Keys.booksListView] = on }
    }

    suspend fun setActiveModule(kind: String?) {
        context.dataStore.edit { if (kind == null) it.remove(Keys.activeModule) else it[Keys.activeModule] = kind }
    }

    private val bookPrefsKey = stringPreferencesKey("book_reader_prefs")
    private val bookJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun decodeBookPrefs(raw: String?): BookPrefs =
        raw?.let { runCatching { bookJson.decodeFromString(BookPrefs.serializer(), it) }.getOrNull() } ?: BookPrefs()

    /** Preferências do leitor de livros (tipografia, tema, layout, atalhos). */
    val bookPrefs: Flow<BookPrefs> = context.dataStore.data
        .map { decodeBookPrefs(it[bookPrefsKey]) }
        .distinctUntilChanged()

    suspend fun updateBookPrefs(transform: (BookPrefs) -> BookPrefs) {
        context.dataStore.edit { p ->
            p[bookPrefsKey] = bookJson.encodeToString(BookPrefs.serializer(), transform(decodeBookPrefs(p[bookPrefsKey])))
        }
    }

    suspend fun setDownloadWifiOnly(value: Boolean) {
        context.dataStore.edit { it[Keys.wifiOnly] = value }
    }

    suspend fun setReaderFontScale(value: Float) {
        context.dataStore.edit { it[Keys.fontScale] = value }
    }

    suspend fun setReaderBrightness(value: Float) {
        context.dataStore.edit { it[Keys.brightness] = value }
    }

    /** Id aleatório e fixo deste aparelho (separa o tempo de leitura por aparelho no calendário). */
    suspend fun deviceId(): String {
        val key = stringPreferencesKey("device_id")
        context.dataStore.data.first()[key]?.let { return it }
        val id = java.util.UUID.randomUUID().toString().take(8)
        context.dataStore.edit { if (it[key] == null) it[key] = id }
        return context.dataStore.data.first()[key] ?: id
    }

    /** Bloqueios seguidos do Drive (disjuntor da fila de capas); sobrevive ao fechamento do app. */
    suspend fun driveConsecutiveBlocks(): Int = context.dataStore.data.first()[intPreferencesKey("drive_consecutive_blocks")] ?: 0

    suspend fun setDriveConsecutiveBlocks(n: Int) {
        context.dataStore.edit { it[intPreferencesKey("drive_consecutive_blocks")] = n }
    }

    /** "Pausar" da fila de capas, mantido entre aberturas do app. */
    suspend fun coverQueuePaused(): Boolean = context.dataStore.data.first()[booleanPreferencesKey("cover_queue_paused")] ?: false

    suspend fun setCoverQueuePaused(on: Boolean) {
        context.dataStore.edit { it[booleanPreferencesKey("cover_queue_paused")] = on }
    }

    /** Cursor de pull incremental (maior `updated_at` remoto já aplicado). */
    suspend fun cursor(name: String): String? =
        context.dataStore.data.first()[stringPreferencesKey("cursor_$name")]

    suspend fun setCursor(name: String, value: String) {
        context.dataStore.edit { it[stringPreferencesKey("cursor_$name")] = value }
    }

    /** Grava a pasta escolhida pelo usuário e marca para sincronizar com o Supabase. */
    suspend fun saveFolder(kind: String, config: FolderConfig?) {
        context.dataStore.edit {
            writeFolder(it, keysFor(kind), config)
            it[Keys.settingsDirty] = true
        }
    }

    /** Aplica configuração vinda do Supabase (não marca como dirty). */
    suspend fun applyRemote(comics: FolderConfig?, books: FolderConfig?) {
        context.dataStore.edit {
            if (comics != null) writeFolder(it, Keys.comics, comics)
            if (books != null) writeFolder(it, Keys.books, books)
        }
    }

    suspend fun setSettingsDirty(dirty: Boolean) {
        context.dataStore.edit { it[Keys.settingsDirty] = dirty }
    }

    suspend fun setReadingMode(mode: ReadingMode) {
        context.dataStore.edit { it[Keys.readingMode] = mode.name }
    }

    suspend fun setOnboardingDone(done: Boolean) {
        context.dataStore.edit { it[Keys.onboardingDone] = done }
    }

    private fun keysFor(kind: String) = if (kind == FolderKind.BOOKS) Keys.books else Keys.comics

    private fun writeFolder(p: MutablePreferences, keys: FolderKeys, config: FolderConfig?) {
        if (config == null) {
            p.remove(keys.type); p.remove(keys.url); p.remove(keys.rootId); p.remove(keys.localUri)
            return
        }
        p[keys.type] = config.sourceType
        p.putOrRemove(keys.url, config.gdriveFolderUrl)
        p.putOrRemove(keys.rootId, config.gdriveRootFolderId)
        p.putOrRemove(keys.localUri, config.localDirectoryUri)
    }

    private fun Preferences.folder(k: FolderKeys): FolderConfig? {
        val t = this[k.type] ?: return null
        return FolderConfig(t, this[k.url], this[k.rootId], this[k.localUri])
    }

    private fun MutablePreferences.putOrRemove(key: Preferences.Key<String>, value: String?) {
        if (value == null) remove(key) else this[key] = value
    }
}
