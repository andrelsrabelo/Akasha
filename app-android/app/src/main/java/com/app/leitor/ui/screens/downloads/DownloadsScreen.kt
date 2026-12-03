package com.app.leitor.ui.screens.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.db.dao.DownloadItem
import com.app.leitor.data.local.db.entity.DownloadStatus
import com.app.leitor.data.local.db.entity.LibraryKind
import com.app.leitor.data.repository.DownloadRepository
import com.app.leitor.data.repository.StorageUsage
import com.app.leitor.ui.components.CardSurface
import com.app.leitor.ui.components.EmptyState
import com.app.leitor.ui.components.IconTile
import com.app.leitor.ui.components.Pill
import com.app.leitor.ui.components.ScreenPadding
import com.app.leitor.ui.components.SkeletonRows
import com.app.leitor.ui.components.StackTopBar
import com.app.leitor.ui.components.SuccessGreen
import com.app.leitor.ui.components.formatBytes
import com.app.leitor.ui.screens.series.CoverImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repo: DownloadRepository,
    prefs: AppPreferences,
) : ViewModel() {
    val usage = MutableStateFlow<StorageUsage?>(null)
    val speed = MutableStateFlow<Long?>(null) // bytes/s do download em andamento

    private var lastSample: Triple<String, Long, Long>? = null // fileId, bytes, tempo

    val module: StateFlow<String> = prefs.module.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryKind.COMICS)

    /** Só os downloads do módulo ativo (HQs ou Livros). */
    val items: StateFlow<List<DownloadItem>?> = kotlinx.coroutines.flow.combine(repo.items, prefs.module) { list, k ->
        list.filter { (it.libraryKind ?: LibraryKind.COMICS) == k }
    }
        .onEach { list ->
            val running = list.firstOrNull { it.download.status == DownloadStatus.RUNNING }
            if (running == null) { lastSample = null; speed.value = null; return@onEach }
            val now = System.currentTimeMillis()
            val prev = lastSample
            if (prev != null && prev.first == running.download.fileId && now > prev.third) {
                val bps = (running.download.bytesDownloaded - prev.second) * 1000 / (now - prev.third)
                if (bps >= 0) speed.value = bps
            }
            lastSample = Triple(running.download.fileId, running.download.bytesDownloaded, now)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val wifiOnly: StateFlow<Boolean> = prefs.settings.map { it.downloadWifiOnly }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun refreshUsage() = viewModelScope.launch { usage.value = repo.usage() }

    fun clearCache() = viewModelScope.launch { repo.clearCache(); refreshUsage() }

    fun remove(fileId: String) = viewModelScope.launch { repo.remove(fileId); refreshUsage() }

    fun retry(fileId: String) = viewModelScope.launch { repo.remove(fileId); repo.enqueue(listOf(fileId)) }

    fun removeAllDone() = viewModelScope.launch {
        items.value.orEmpty().filter { it.download.status == DownloadStatus.DONE }.forEach { repo.remove(it.download.fileId) }
        refreshUsage()
    }
}

/** Downloads Offline (design Stitch "Downloads Offline"). */
@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onOpenEdition: (String) -> Unit,
    onOpenPreferences: () -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val speed by viewModel.speed.collectAsStateWithLifecycle()
    val wifiOnly by viewModel.wifiOnly.collectAsStateWithLifecycle()
    LaunchedEffect(items?.count { it.download.status == DownloadStatus.DONE }) { viewModel.refreshUsage() }

    Column(Modifier.fillMaxSize()) {
        var menu by remember { mutableStateOf(false) }
        StackTopBar("Downloads Offline", onBack) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Mais") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Remover todos os concluídos") },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null) },
                        onClick = { menu = false; viewModel.removeAllDone() },
                    )
                }
            }
        }
        val list = items
        if (list == null) { SkeletonRows(); return@Column }

        val queue = list.filter { it.download.status == DownloadStatus.QUEUED || it.download.status == DownloadStatus.RUNNING }
        val running = queue.firstOrNull { it.download.status == DownloadStatus.RUNNING }
        val saved = list.filter { it.download.status == DownloadStatus.DONE || it.download.status == DownloadStatus.FAILED }
        val shown = saved
        val isBooks = viewModel.module.collectAsStateWithLifecycle().value == LibraryKind.BOOKS

        LazyColumn(
            contentPadding = PaddingValues(ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "storage") { StorageCard(usage, saved, isBooks, onClear = viewModel::clearCache, onManage = onOpenPreferences) }

            if (queue.isNotEmpty()) item(key = "queue") {
                QueueCard(running ?: queue.first(), queue.size, speed, wifiOnly) { viewModel.remove(it) }
            }

            if (saved.isEmpty() && queue.isEmpty()) item(key = "empty") {
                EmptyState(
                    icon = Icons.Outlined.DownloadForOffline,
                    title = "Nenhum download ainda",
                    message = "Nos detalhes de uma série, toque em baixar para ler sem internet.",
                )
            }

            items(shown, key = { it.download.fileId }) { item ->
                SavedCard(
                    item,
                    onOpen = { onOpenEdition(item.download.fileId) },
                    onRemove = { viewModel.remove(item.download.fileId) },
                    onRetry = { viewModel.retry(item.download.fileId) },
                )
            }

            item(key = "info") { InfoCard(wifiOnly, onOpenPreferences) }
        }
    }
}

@Composable
private fun StorageCard(usage: StorageUsage?, saved: List<DownloadItem>, isBooks: Boolean, onClear: () -> Unit, onManage: () -> Unit) {
    CardSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Outlined.PieChart, container = MaterialTheme.colorScheme.surfaceVariant, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("Armazenamento Local", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    val done = saved.count { it.download.status == DownloadStatus.DONE }
                    Text(
                        "$done ${if (done == 1) "edição salva" else "edições salvas"} no dispositivo",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (usage == null) return@Column
            // Só o que é deste módulo + o cache temporário.
            val mine = saved.filter { it.download.status == DownloadStatus.DONE }.sumOf { it.download.totalBytes }
            val used = mine + usage.cacheBytes
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.Bottom) {
                Text(formatBytes(used), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    " usados · ${formatBytes(usage.freeBytes)} livres",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp).weight(1f),
                )
            }
            // Barra segmentada: downloads do módulo | cache.
            val total = (mine + usage.cacheBytes).coerceAtLeast(1).toFloat()
            Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(10.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (mine > 0) Box(Modifier.weight(mine / total).fillMaxSize().background(MaterialTheme.colorScheme.primary))
                if (usage.cacheBytes > 0) Box(Modifier.weight(usage.cacheBytes / total).fillMaxSize().background(MaterialTheme.colorScheme.outline))
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Legend(MaterialTheme.colorScheme.primary, (if (isBooks) "Livros" else "HQs") + " (${formatBytes(mine)})")
                Legend(MaterialTheme.colorScheme.outline, "Cache (${formatBytes(usage.cacheBytes)})")
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClear, contentPadding = PaddingValues(0.dp)) {
                    Icon(Icons.Outlined.CleaningServices, null, Modifier.size(18.dp))
                    Text("Limpar Cache Temporário", modifier = Modifier.padding(start = 6.dp))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onManage) { Text("Gerenciar", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun QueueCard(item: DownloadItem, queueSize: Int, speed: Long?, wifiOnly: Boolean, onCancel: (String) -> Unit) {
    val d = item.download
    val running = d.status == DownloadStatus.RUNNING
    val total = if (d.totalBytes > 0) d.totalBytes else item.sizeBytes
    val fraction = if (total > 0) (d.bytesDownloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
    CardSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                Text(
                    (if (running) "BAIXANDO AGORA" else "NA FILA") + " ($queueSize NA FILA)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                )
                when {
                    running && speed != null -> Text("${formatBytes(speed)}/s", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    !running && wifiOnly -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Wifi, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(" aguardando Wi‑Fi", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                CoverImage(item.coverPath, item.editionTitle, Modifier.size(width = 56.dp, height = 84.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        item.seriesTitle ?: item.editionTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.editionTitle.substringBeforeLast('.') + " • " + item.format.uppercase(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(Modifier.padding(top = 4.dp)) {
                        Text(
                            if (running) "${(fraction * 100).toInt()}% concluído" else "Aguardando",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        if (total > 0) {
                            Text(
                                "${formatBytes(d.bytesDownloaded)} / ${formatBytes(total)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                IconTile(
                    Icons.Outlined.Close,
                    size = 44,
                    container = MaterialTheme.colorScheme.surfaceVariant,
                    tint = MaterialTheme.colorScheme.onSurface,
                    contentDescription = "Cancelar download",
                    onClick = { onCancel(d.fileId) },
                )
            }
            LinearProgressIndicator(
                progress = { fraction },
                strokeCap = StrokeCap.Round,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(6.dp),
            )
        }
    }
}

private fun relativeTime(ts: Long): String {
    val diff = System.currentTimeMillis() - ts
    val day = 24L * 60 * 60 * 1000
    return when {
        diff < day -> "Hoje"
        diff < 2 * day -> "Ontem"
        diff < 7 * day -> "${diff / day}d atrás"
        diff < 30 * day -> "${diff / (7 * day)} sem atrás"
        else -> "${diff / (30 * day)} mês atrás"
    }
}

@Composable
private fun SavedCard(item: DownloadItem, onOpen: () -> Unit, onRemove: () -> Unit, onRetry: () -> Unit) {
    val d = item.download
    val failed = d.status == DownloadStatus.FAILED
    val total = item.totalPages?.coerceAtLeast(1)
    val fraction = when {
        item.isCompleted == true -> 1f
        item.currentPage != null && total != null -> item.currentPage.coerceIn(1, total).toFloat() / total
        else -> 0f
    }
    CardSurface(Modifier.fillMaxWidth(), onClick = if (failed) onRetry else onOpen) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(64.dp)) {
                CoverImage(item.coverPath, item.editionTitle, Modifier.size(width = 64.dp, height = 96.dp))
                if (item.currentPage != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = if (item.isCompleted == true) SuccessGreen else MaterialTheme.colorScheme.primary,
                        trackColor = Color.Black.copy(alpha = 0.4f),
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val size = if (d.totalBytes > 0) d.totalBytes else item.sizeBytes
                    Pill(
                        item.format.uppercase() + if (size > 0) " • ${formatBytes(size)}" else "",
                        MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        relativeTime(d.updatedAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Text(
                    item.seriesTitle ?: item.editionTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    item.editionTitle.substringBeforeLast('.'),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val (icon, label, color) = when {
                    failed -> Triple(Icons.Outlined.ErrorOutline, "Falhou — toque para tentar de novo", MaterialTheme.colorScheme.error)
                    item.isCompleted == true -> Triple(Icons.Outlined.DoneAll, "Concluído", SuccessGreen)
                    item.currentPage != null -> Triple(Icons.AutoMirrored.Outlined.MenuBook, "${(fraction * 100).toInt()}% lido (Pág. ${item.currentPage})", MaterialTheme.colorScheme.primary)
                    else -> Triple(Icons.Outlined.Schedule, "Não iniciado", MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(14.dp), tint = color)
                    Text(label, style = MaterialTheme.typography.labelMedium, color = color, modifier = Modifier.padding(start = 4.dp), maxLines = 1)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.MoreVert, "Mais opções") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Remover do aparelho") },
                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null) },
                            onClick = { menu = false; onRemove() },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                when {
                    failed -> FilledTonalButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Icon(Icons.Outlined.Refresh, null, Modifier.size(16.dp)); Text(" Tentar")
                    }
                    item.isCompleted == true -> FilledTonalButton(onClick = onOpen, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Icon(Icons.Outlined.Replay, null, Modifier.size(16.dp)); Text(" Reler")
                    }
                    item.currentPage != null -> FilledTonalButton(onClick = onOpen, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp)); Text(" Continuar")
                    }
                    else -> Button(onClick = onOpen, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(16.dp)); Text(" Ler")
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoCard(wifiOnly: Boolean, onOpenPreferences: () -> Unit) {
    CardSurface(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(18.dp)) {
            Row {
                IconTile(Icons.Outlined.DownloadForOffline, container = MaterialTheme.colorScheme.surfaceVariant, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("Leitura sem internet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Os arquivos baixados ficam criptografados no aparelho e abrem sem conexão. " +
                            "O progresso de leitura sincroniza com o PC quando a rede voltar." +
                            if (wifiOnly) " Novos downloads só começam no Wi‑Fi." else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            FilledTonalButton(
                onClick = onOpenPreferences,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp).height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Outlined.Settings, null, Modifier.size(18.dp))
                Text("Preferências de Armazenamento", modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}
