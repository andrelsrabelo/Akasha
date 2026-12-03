package com.app.leitor.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ChromeReaderMode
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.app.leitor.BuildConfig
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.datastore.AppSettings
import com.app.leitor.data.local.datastore.FolderConfig
import com.app.leitor.data.local.datastore.ReadingMode
import com.app.leitor.data.local.datastore.SourceType
import com.app.leitor.data.local.db.dao.KindCount
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.LibraryKind
import com.app.leitor.data.repository.CoverJob
import com.app.leitor.data.repository.CoverRepository
import com.app.leitor.data.repository.DownloadRepository
import com.app.leitor.data.repository.MetadataRepository
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import com.app.leitor.data.repository.StorageUsage
import com.app.leitor.data.sync.LibrarySyncManager
import com.app.leitor.data.sync.SyncStatus
import com.app.leitor.ui.components.CardSurface
import com.app.leitor.ui.components.IconTile
import com.app.leitor.ui.components.Pill
import com.app.leitor.ui.components.ScreenPadding
import com.app.leitor.ui.components.SectionHeader
import com.app.leitor.ui.components.formatBytes
import com.app.leitor.workers.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val prefs: AppPreferences,
    seriesDao: SeriesDao,
    private val downloads: DownloadRepository,
    private val scheduler: SyncScheduler,
    syncManager: LibrarySyncManager,
    private val coverRepo: CoverRepository,
    private val metadataRepo: MetadataRepository,
) : ViewModel() {
    val coverJob: StateFlow<CoverJob?> = coverRepo.job
    val drivePausedUntil: StateFlow<Long?> = coverRepo.rateLimitedUntil.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun retryCovers() = coverRepo.retryNow()
    val metaBatch: StateFlow<MetadataRepository.Batch?> = metadataRepo.batch
    val module: StateFlow<String> = prefs.module.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryKind.COMICS)
    fun fetchCovers() = coverRepo.start(kind = module.value)
    fun replaceBookCovers() = coverRepo.start(kind = LibraryKind.BOOKS, replaceBooks = true)
    fun fetchMetadata() = metadataRepo.startBatch(module.value)

    private fun <T> kotlinx.coroutines.flow.Flow<T>.state(initial: T) =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val settings: StateFlow<AppSettings?> = prefs.settings.state(null)
    val completed: StateFlow<List<KindCount>> = seriesDao.observeCompletedByKind().state(emptyList())
    val editions: StateFlow<List<KindCount>> = seriesDao.observeEditionCountByKind().state(emptyList())
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val collectionSize: StateFlow<Int> = prefs.module.flatMapLatest { seriesDao.observeCollectionByKind(it) }.map { it.size }.state(0)
    val syncStatus: StateFlow<SyncStatus> = syncManager.status
    val readingSync: StateFlow<AppPreferences.ReadingSyncState> =
        prefs.readingSync.state(AppPreferences.ReadingSyncState(lastOkAt = null, failed = false))
    val usage = MutableStateFlow<StorageUsage?>(null)

    fun refreshUsage() = viewModelScope.launch { usage.value = downloads.usage() }
    fun clearCache() = viewModelScope.launch { downloads.clearCache(); refreshUsage() }
    fun setWifiOnly(v: Boolean) = viewModelScope.launch { downloads.setWifiOnly(v) }
    fun setMode(m: ReadingMode) = viewModelScope.launch { prefs.setReadingMode(m) }
    fun syncNow() = scheduler.syncNow()
}

private fun List<KindCount>.of(kind: String) = firstOrNull { it.kind == kind }?.n ?: 0

/** Área do Usuário (design Stitch "Área do Usuário - Perfil & Preferências"). Tudo salva na hora. */
@Composable
fun ProfileScreen(
    email: String?,
    offline: Boolean,
    onBack: () -> Unit,
    onConfigureFolders: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenCalendar: () -> Unit,
    onSignOut: () -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val completed by viewModel.completed.collectAsStateWithLifecycle()
    val editions by viewModel.editions.collectAsStateWithLifecycle()
    val collection by viewModel.collectionSize.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val status by viewModel.syncStatus.collectAsStateWithLifecycle()
    val readingSync by viewModel.readingSync.collectAsStateWithLifecycle()
    val drivePausedUntil by viewModel.drivePausedUntil.collectAsStateWithLifecycle()
    val coverJob by viewModel.coverJob.collectAsStateWithLifecycle()
    val metaBatch by viewModel.metaBatch.collectAsStateWithLifecycle()
    val module by viewModel.module.collectAsStateWithLifecycle()
    val isBooks = module == LibraryKind.BOOKS
    LaunchedEffect(Unit) { viewModel.refreshUsage() }

    Column(Modifier.fillMaxSize()) {
        com.app.leitor.ui.components.StackTopBar("Área do Usuário", onBack)
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            // ---- Cartão do perfil ----
            item(key = "profile") {
                CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).padding(top = 16.dp)) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
                                .border(3.dp, MaterialTheme.colorScheme.outline, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                email?.firstOrNull()?.uppercase() ?: "?",
                                style = MaterialTheme.typography.displaySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Text(
                            email?.substringBefore('@') ?: "Leitor",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        email?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Pill(
                            if (offline) "MODO OFFLINE" else "SINCRONIZADO COM O PC",
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer,
                            Modifier.padding(top = 10.dp),
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(top = 16.dp).clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.background).padding(vertical = 14.dp),
                        ) {
                            ProfileStat(
                                if (isBooks) Icons.Outlined.AutoStories else Icons.AutoMirrored.Outlined.MenuBook,
                                completed.of(module),
                                if (isBooks) "Livros Lidos" else "HQs Lidas",
                                Modifier.weight(1f),
                            )
                            ProfileStat(Icons.Outlined.LibraryBooks, editions.of(module), if (isBooks) "Na Estante" else "Edições", Modifier.weight(1f))
                            ProfileStat(Icons.Outlined.CollectionsBookmark, collection, "Na Coleção", Modifier.weight(1f))
                        }
                    }
                }
            }

            // ---- Downloads e dados ----
            item(key = "downloads") {
                Column {
                    SectionHeader("Downloads e Dados", icon = Icons.Outlined.CloudDownload, trailing = "TRÁFEGO")
                    CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding)) {
                        Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                            ToggleRow(
                                "Baixar apenas via Wi‑Fi",
                                "Economize sua franquia: downloads de edições esperam uma rede Wi‑Fi.",
                                settings?.downloadWifiOnly == true,
                                viewModel::setWifiOnly,
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Armazenamento interno", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        usage?.let { "${formatBytes(it.downloadsBytes)} em downloads · ${formatBytes(it.cacheBytes)} de cache" } ?: "Calculando…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                FilledTonalButton(onClick = viewModel::clearCache, contentPadding = PaddingValues(horizontal = 12.dp)) {
                                    Icon(Icons.Outlined.CleaningServices, null, Modifier.size(16.dp))
                                    Text(" Limpar Cache")
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            Row(
                                Modifier.fillMaxWidth().clickable(onClick = onOpenDownloads).padding(vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.DownloadForOffline, null, tint = MaterialTheme.colorScheme.primary)
                                Text("Gerenciar downloads offline", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp).weight(1f))
                                Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            Row(
                                Modifier.fillMaxWidth().clickable(onClick = onOpenCalendar).padding(vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.CalendarMonth, null, tint = MaterialTheme.colorScheme.primary)
                                Text("Calendário de leituras", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp).weight(1f))
                                Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            // ---- Biblioteca (Drive / pasta local) ----
            item(key = "library") {
                Column {
                    val syncing = status is SyncStatus.Running
                    SectionHeader(
                        "Biblioteca",
                        icon = Icons.Outlined.Sync,
                        trailing = when (val s = status) {
                            is SyncStatus.Running -> "Sincronizando…"
                            is SyncStatus.Failed -> "Falha na sync"
                            else -> if (settings?.hasAnyFolder == true) "Conectada" else "Sem pastas"
                        },
                    )
                    CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding)) {
                        Column(Modifier.padding(18.dp)) {
                            if (isBooks) FolderBlock(
                                Icons.Outlined.LibraryBooks, "Pasta de Livros & E‑books", "EPUB / PDF",
                                settings?.booksFolder, editions.of(LibraryKind.BOOKS), "volumes prontos",
                                syncing, viewModel::syncNow,
                            ) else FolderBlock(
                                Icons.Outlined.Image, "Pasta de HQs & Mangás", "CBZ / ZIP / PDF",
                                settings?.comicsFolder, editions.of(LibraryKind.COMICS), "edições catalogadas",
                                syncing, viewModel::syncNow,
                            )
                            // Estado da sincronização de leitura (progresso, anotações, favoritos, calendário).
                            ReadingSyncLine(readingSync, onRetry = viewModel::syncNow)
                            FilledTonalButton(
                                onClick = onConfigureFolders,
                                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp))
                                Text("Alterar pastas", modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }

            // ---- Capas e metadados ----
            item(key = "enrich") {
                Column {
                    SectionHeader("Capas e Metadados", icon = Icons.Outlined.AutoAwesome)
                    CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding)) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            // Capas
                            val cj = coverJob
                            FilledTonalButton(
                                onClick = viewModel::fetchCovers,
                                enabled = cj?.running != true,
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Outlined.ImageSearch, null, Modifier.size(18.dp))
                                Text(if (cj?.running == true) "Buscando capas…" else "Buscar capas que faltam", modifier = Modifier.padding(start = 8.dp))
                            }
                            if (isBooks) {
                                OutlinedButton(
                                    onClick = viewModel::replaceBookCovers,
                                    enabled = cj?.running != true,
                                    modifier = Modifier.fillMaxWidth().height(46.dp),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                                    Text("Buscar capas dos livros na internet", modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                            Text(
                                if (isBooks) "Livros usam título e autor dos metadados para achar a capa (Google Books / Open Library). " +
                                    "Pesquise os metadados antes para resultados melhores. As capas ficam salvas no aparelho."
                                else "HQs usam a 1ª página do arquivo como capa; sem sucesso, buscam na internet. As capas ficam salvas no aparelho.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (cj != null) {
                                if (cj.running && cj.total > 0) {
                                    LinearProgressIndicator(progress = { cj.done.toFloat() / cj.total }, modifier = Modifier.fillMaxWidth())
                                }
                                Text(
                                    when {
                                        cj.total == 0 && !cj.running -> "Todas as séries já têm capa."
                                        cj.running -> "Capas ${cj.done}/${cj.total} · ${cj.saved} salvas"
                                        else -> "${cj.saved} capas salvas" + if (cj.failed > 0) " · ${cj.failed} falharam" else ""
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                cj.lastError?.let {
                                    Text("Último erro: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                            }
                            // Pausa do Drive (disjuntor): a fila espera e retoma sozinha; "Tentar agora" libera antes.
                            drivePausedUntil?.let { until ->
                                val minutes = ((until - System.currentTimeMillis()) / 60_000).coerceAtLeast(1)
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "Google Drive limitou temporariamente as requisições. Retomando em $minutes min",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = viewModel::retryCovers) { Text("Tentar agora") }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            // Metadados em lote (Room -> Supabase -> Groq, sequencial com rate-limit)
                            val mb = metaBatch
                            Text("Pesquisar metadados e sinopses que faltam", style = MaterialTheme.typography.titleMedium)
                            FilledTonalButton(
                                onClick = viewModel::fetchMetadata,
                                enabled = mb?.running != true,
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                                Text(
                                    if (mb?.running == true) "Pesquisando…" else if (isBooks) "Pesquisar metadados dos livros" else "Pesquisar metadados das HQs",
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                            if (mb != null) {
                                if (mb.running && mb.total > 0) {
                                    LinearProgressIndicator(progress = { mb.done.toFloat() / mb.total }, modifier = Modifier.fillMaxWidth())
                                }
                                Text(
                                    when {
                                        mb.total == 0 -> "Nada pendente: todas já têm sinopse."
                                        mb.running -> "${mb.done}/${mb.total} · ${mb.current.orEmpty()}"
                                        else -> "${mb.total - mb.failed} atualizadas" + if (mb.failed > 0) " · ${mb.failed} sem resultado" else ""
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // ---- Leitura ----
            item(key = "reading") {
                Column {
                    SectionHeader("Leitura", icon = Icons.Outlined.ChromeReaderMode, trailing = "PADRÃO")
                    CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding)) {
                        Column(Modifier.padding(18.dp)) {
                            Text("Modo de leitura padrão", style = MaterialTheme.typography.titleMedium)
                            Row(
                                Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.background).padding(4.dp),
                            ) {
                                listOf(
                                    Triple(ReadingMode.LTR, "HQ", Icons.Outlined.ChromeReaderMode),
                                    Triple(ReadingMode.RTL, "Mangá", Icons.Outlined.SwapHoriz),
                                    Triple(ReadingMode.WEBTOON, "Webtoon", Icons.Outlined.SwapVert),
                                ).forEach { (m, label, icon) ->
                                    val on = settings?.readingMode == m
                                    Column(
                                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                            .background(if (on) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                            .clickable { viewModel.setMode(m) }.padding(vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Icon(icon, null, tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                                    }
                                }
                            }
                            Text(
                                "Também dá para trocar o modo dentro do leitor.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }

            // ---- Sair ----
            item(key = "signout") {
                Column(Modifier.padding(horizontal = ScreenPadding)) {
                    TextButton(
                        onClick = onSignOut,
                        modifier = Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Logout, null, tint = MaterialTheme.colorScheme.error)
                        Text("Encerrar Sessão no Aparelho", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 8.dp))
                    }
                    Text(
                        "Akasha • v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                    )
                    Text(
                        "Preferências salvas automaticamente",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileStat(icon: ImageVector, value: Int, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text("$value", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun FolderBlock(
    icon: ImageVector,
    title: String,
    formats: String,
    folder: FolderConfig?,
    count: Int,
    countLabel: String,
    syncing: Boolean,
    onSync: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 10.dp).weight(1f))
        Text(formats, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
    val location = when {
        folder == null || !folder.isConfigured -> "Nenhuma pasta escolhida"
        folder.sourceType == SourceType.LOCAL -> "Pasta do aparelho: " + android.net.Uri.decode(folder.localDirectoryUri.orEmpty()).substringAfterLast(':')
        else -> folder.gdriveFolderUrl ?: "Google Drive"
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.background).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(
            if (folder?.sourceType == SourceType.LOCAL) Icons.Outlined.FolderOpen else Icons.Outlined.CloudDownload,
            size = 28, container = Color.Transparent, tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            location,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
    if (folder?.isConfigured == true) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Text("$count $countLabel", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp).weight(1f))
            Button(
                onClick = onSync,
                enabled = !syncing,
                contentPadding = PaddingValues(horizontal = 14.dp),
                shape = RoundedCornerShape(50),
            ) {
                Icon(Icons.Outlined.Sync, null, Modifier.size(16.dp))
                Text(if (syncing) " Sincronizando" else " Sincronizar")
            }
        }
    }
}

/** Linha de status da sincronização de leitura: "Leitura sincronizada: há 5 min" ou erro com "Tentar agora". */
@Composable
private fun ReadingSyncLine(state: AppPreferences.ReadingSyncState, onRetry: () -> Unit) {
    if (state.failed) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "Falha ao sincronizar leitura",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry) { Text("Tentar agora") }
        }
    } else {
        Text(
            state.lastOkAt?.let { "Leitura sincronizada: ${formatAgo(System.currentTimeMillis() - it)}" }
                ?: "Leitura ainda não sincronizada",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatAgo(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(0)
    return when {
        min < 1 -> "agora"
        min < 60 -> "há $min min"
        min < 60 * 24 -> "há ${min / 60} h"
        else -> "há ${min / (60 * 24)} d"
    }
}
