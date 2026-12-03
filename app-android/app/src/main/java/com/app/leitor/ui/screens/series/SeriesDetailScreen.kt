package com.app.leitor.ui.screens.series

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RestartAlt
import com.app.leitor.data.local.db.entity.isStarted
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.leitor.data.local.db.entity.DownloadEntity
import com.app.leitor.data.local.db.entity.DownloadStatus
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.db.entity.ReadingProgressEntity
import com.app.leitor.data.repository.MetaState
import com.app.leitor.ui.components.CardSurface
import com.app.leitor.ui.components.OutlinePill
import com.app.leitor.ui.components.Pill
import com.app.leitor.ui.components.ScreenPadding
import com.app.leitor.ui.components.SkeletonRows
import com.app.leitor.ui.components.StackTopBar
import com.app.leitor.ui.components.SuccessGreen
import com.app.leitor.ui.components.formatBytes
import com.app.leitor.ui.components.plural
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

private enum class EditionFilter(val label: String) { ALL("Todas"), UNREAD("Não lidas"), OFFLINE("Offline") }

/** Detalhes da Série (design Stitch "Detalhes da Série"). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SeriesDetailScreen(
    onBack: () -> Unit,
    onOpenEdition: (String) -> Unit,
    viewModel: SeriesDetailViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val coverMessage by viewModel.coverSearch.collectAsStateWithLifecycle()
    val series = ui.series

    // Android 13+: pede a permissão de notificação (o download funciona mesmo se negada, só sem aviso).
    val notifPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    var filter by rememberSaveable { mutableStateOf(EditionFilter.ALL) }
    var synopsisOpen by rememberSaveable { mutableStateOf(false) }

    val picker by viewModel.coverPicker.collectAsStateWithLifecycle()
    picker?.let {
        CoverPickerSheet(
            state = it,
            onSearch = viewModel::searchCovers,
            onPick = viewModel::pickCover,
            onUseFile = viewModel::useFileCover,
            onDismiss = viewModel::closeCoverPicker,
        )
    }

    // Edição manual da saga (livros): nome da série e número de ordem deste livro.
    var sagaEdit by rememberSaveable { mutableStateOf(false) }
    val bookSeries = series
    if (sagaEdit && bookSeries != null) {
        var nameText by rememberSaveable { mutableStateOf(bookSeries.sagaName.orEmpty()) }
        var indexText by rememberSaveable {
            mutableStateOf(bookSeries.sagaIndex?.let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }.orEmpty())
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { sagaEdit = false },
            title = { Text("Série e ordem") },
            text = {
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = nameText,
                        onValueChange = { nameText = it },
                        label = { Text("Série (saga)") },
                        singleLine = true,
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = indexText,
                        onValueChange = { indexText = it },
                        label = { Text("Número de ordem (ex.: 2 ou 2.5)") },
                        singleLine = true,
                    )
                    Text(
                        "Deixe o nome vazio para marcar como livro avulso (sem coleção). A edição manual não é trocada pelos metadados.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    viewModel.saveSaga(nameText, indexText.replace(',', '.').trim().toFloatOrNull())
                    sagaEdit = false
                }) { Text("Salvar") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { sagaEdit = false }) { Text("Cancelar") } },
        )
    }

    // Confirmação do "Resetar leitura": null = fechado; "" = série inteira; fileId = uma edição.
    var resetTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    resetTarget?.let { (fileId, label) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { resetTarget = null },
            title = { Text("Resetar leitura?") },
            text = {
                Text(
                    "$label volta a ficar como não lido (página 1), aqui e nos outros aparelhos. " +
                        "Leituras já concluídas continuam registradas no calendário.",
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    if (fileId.isEmpty()) viewModel.resetSeries() else viewModel.resetEdition(fileId)
                    resetTarget = null
                }) { Text("Resetar", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { resetTarget = null }) { Text("Cancelar") } },
        )
    }

    Column(Modifier.fillMaxSize()) {
        StackTopBar("Detalhes da Obra", onBack) {
            IconButton(onClick = viewModel::openCoverPicker) {
                Icon(Icons.Outlined.ImageSearch, contentDescription = "Escolher capa")
            }
            val anyStarted = ui.progress.values.any { it.isStarted }
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "Mais opções") }
                androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Resetar leitura da série") },
                        leadingIcon = { Icon(Icons.Outlined.RestartAlt, null) },
                        enabled = anyStarted,
                        onClick = { menu = false; resetTarget = "" to "A série inteira" },
                    )
                    if (series?.libraryKind == com.app.leitor.data.local.db.entity.LibraryKind.BOOKS) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Editar série e ordem") },
                            leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                            onClick = { menu = false; sagaEdit = true },
                        )
                    }
                }
            }
            IconButton(onClick = viewModel::toggleFavorite) {
                val fav = series?.inCollection == true
                Icon(
                    if (fav) Icons.Filled.Bookmark else Icons.Outlined.BookmarkAdd,
                    contentDescription = if (fav) "Remover da coleção" else "Adicionar à coleção",
                    tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (series == null) { SkeletonRows(); return@Column }

        val meta = ui.metadata
        val genres = runCatching {
            Json.parseToJsonElement(meta?.genresJson ?: "[]").jsonArray.map { it.jsonPrimitive.content }
        }.getOrDefault(emptyList())
        val editions = ui.editions
        val completed = editions.count { ui.progress[it.fileId]?.isCompleted == true }
        val driveEditions = editions.filter { it.sourceUri.isEmpty() }
        // Próxima edição: a primeira não concluída (ou a primeira, se todas lidas).
        val nextIndex = editions.indexOfFirst { ui.progress[it.fileId]?.isCompleted != true }.let { if (it < 0) 0 else it }
        val next = editions.getOrNull(nextIndex)

        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            // ---- Capa + título ----
            item(key = "hero") {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).padding(top = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box {
                        // Tocar na capa abre o seletor (trocar capa).
                        CoverImage(
                            series.coverPath,
                            series.title,
                            Modifier.size(width = 180.dp, height = 270.dp).clickable(onClick = viewModel::openCoverPicker),
                        )
                        if (series.publisher.isNotBlank()) {
                            Pill(series.publisher.uppercase(), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, Modifier.padding(10.dp))
                        }
                    }
                    coverMessage?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                    val sub = listOfNotNull(
                        series.libraryKind.let { if (it == "books") "LIVRO" else "HQ / MANGÁ" },
                        meta?.status?.takeIf { it.isNotBlank() }?.uppercase(),
                    ).joinToString("  •  ")
                    Text(
                        sub,
                        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 18.dp),
                    )
                    Text(
                        meta?.cleanTitle?.takeIf { it.isNotBlank() } ?: series.title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    meta?.authors?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            "Por $it",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    FlowRow(
                        Modifier.padding(top = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        meta?.releasePeriod?.takeIf { it.isNotBlank() }?.let { InfoChip(Icons.Outlined.CalendarMonth, it) }
                        InfoChip(Icons.Outlined.Layers, plural(editions.size, "edição", "edições"))
                        if (editions.isNotEmpty() && completed == editions.size) {
                            InfoChip(Icons.Outlined.CheckCircle, "Lida", SuccessGreen)
                        } else if (completed > 0) {
                            InfoChip(Icons.Outlined.CheckCircle, "$completed de ${editions.size} lidas", SuccessGreen)
                        }
                        if (genres.isNotEmpty()) InfoChip(null, genres.take(2).joinToString(" • "))
                    }
                }
            }

            // ---- Ações ----
            item(key = "actions") {
                Column(Modifier.padding(horizontal = ScreenPadding).padding(top = 20.dp)) {
                    if (next != null) {
                        val started = ui.progress[next.fileId] != null && ui.progress[next.fileId]?.isCompleted != true
                        Button(
                            onClick = { onOpenEdition(next.fileId) },
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, null)
                            Text(
                                (if (started) "Continuar: " else "Começar a Ler: ") + editionLabel(next, nextIndex),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = viewModel::toggleFavorite,
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(if (series.inCollection) Icons.Filled.Bookmark else Icons.Outlined.BookmarkAdd, null, Modifier.size(18.dp))
                            Text(if (series.inCollection) "Na Coleção" else "Colecionar", modifier = Modifier.padding(start = 6.dp))
                        }
                        if (driveEditions.isNotEmpty()) {
                            val allOffline = driveEditions.all { ui.downloads[it.fileId]?.status == DownloadStatus.DONE }
                            OutlinedButton(
                                onClick = { askNotifications(); viewModel.downloadAll() },
                                enabled = !allOffline,
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(if (allOffline) Icons.Filled.DownloadDone else Icons.Outlined.DownloadForOffline, null, Modifier.size(18.dp))
                                Text(if (allOffline) "Tudo Offline" else "Baixar Tudo", modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                    }
                    // Buscar/atualizar informações (metadados: título, autores, sinopse, gêneros, status).
                    val loadingMeta = ui.metaState == MetaState.Loading
                    val hasMeta = !meta?.synopsis.isNullOrBlank()
                    OutlinedButton(
                        onClick = if (hasMeta) viewModel::refreshMetadata else viewModel::retryMetadata,
                        enabled = !loadingMeta,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (loadingMeta) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Buscando informações…", modifier = Modifier.padding(start = 8.dp))
                        } else {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                            Text(if (hasMeta) "Atualizar informações" else "Buscar informações", modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                    (ui.metaState as? MetaState.Unavailable)?.let {
                        Text(
                            it.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    HorizontalDivider(Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                }
            }

            // ---- Sinopse (cascata Room -> Supabase -> Groq, ver MetadataRepository) ----
            item(key = "synopsis") {
                CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).padding(top = 20.dp)) {
                    Column(Modifier.padding(18.dp).animateContentSize()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Outlined.Notes, null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "Sinopse da Série",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 10.dp).weight(1f),
                            )
                            meta?.status?.takeIf { it.isNotBlank() }?.let { OutlinePill(it.uppercase()) }
                        }
                        val synopsis = meta?.synopsis?.takeIf { it.isNotBlank() }
                        // Pesquisar/atualizar metadados (como o "Atualizar" do app Web).
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (ui.metaState == MetaState.Loading) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(
                                    "Pesquisando metadados…",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            } else {
                                TextButton(
                                    onClick = if (synopsis != null) viewModel::refreshMetadata else viewModel::retryMetadata,
                                    contentPadding = PaddingValues(horizontal = 0.dp),
                                ) {
                                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp))
                                    Text(
                                        if (synopsis != null) "Atualizar sinopse e metadados" else "Pesquisar metadados",
                                        modifier = Modifier.padding(start = 6.dp),
                                    )
                                }
                            }
                        }
                        if (synopsis != null && ui.metaState is MetaState.Unavailable) {
                            Text(
                                (ui.metaState as MetaState.Unavailable).message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (synopsis != null) {
                            Text(
                                synopsis,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (synopsisOpen) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                            if (synopsis.length > 140) {
                                Row(
                                    Modifier.padding(top = 8.dp).clickable { synopsisOpen = !synopsisOpen },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (synopsisOpen) "Ler menos" else "Ler mais",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Icon(
                                        if (synopsisOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        } else when (val m = ui.metaState) {
                            MetaState.Loading -> Unit
                            is MetaState.Unavailable -> Text(
                                m.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            MetaState.Idle -> Text(
                                "Sinopse indisponível. Toque em \"Pesquisar metadados\".",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }

            // ---- Edições ----
            item(key = "editions-header") {
                Column(Modifier.padding(horizontal = ScreenPadding).padding(top = 28.dp, bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Capítulos & Edições",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Pill(
                            "${editions.size} disponíveis",
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    SegmentedFilter(filter) { filter = it }
                }
            }
            val shown = editions.withIndex().filter { (_, e) ->
                when (filter) {
                    EditionFilter.ALL -> true
                    EditionFilter.UNREAD -> ui.progress[e.fileId]?.isCompleted != true
                    EditionFilter.OFFLINE -> e.sourceUri.isNotEmpty() || ui.downloads[e.fileId]?.status == DownloadStatus.DONE
                }
            }
            if (shown.isEmpty()) item(key = "no-editions") {
                Text(
                    "Nenhuma edição neste filtro.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = ScreenPadding),
                )
            }
            items(shown, key = { it.value.fileId }) { (i, e) ->
                EditionCard(
                    edition = e,
                    index = i,
                    cover = e.coverPath ?: series.coverPath,
                    progress = ui.progress[e.fileId]?.takeIf { it.isStarted },
                    download = ui.downloads[e.fileId],
                    onOpen = { onOpenEdition(e.fileId) },
                    onDownload = { askNotifications(); viewModel.download(e.fileId) },
                    onRemoveDownload = { viewModel.removeDownload(e.fileId) },
                    onReset = { resetTarget = e.fileId to "“${e.title.substringBeforeLast('.')}”" },
                    modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 6.dp),
                )
            }
        }
    }
}

private fun editionLabel(e: EditionEntity, index: Int): String {
    val title = e.title.substringBeforeLast('.')
    return if (title.length <= 22) title else "Edição #${index + 1}"
}

@Composable
private fun InfoChip(icon: ImageVector?, text: String, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint = tint)
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (tint == MaterialTheme.colorScheme.onSurfaceVariant) MaterialTheme.colorScheme.onSurface else tint,
            modifier = Modifier.padding(start = if (icon != null) 6.dp else 0.dp),
        )
    }
}

@Composable
private fun SegmentedFilter(selected: EditionFilter, onSelect: (EditionFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp)).padding(4.dp),
    ) {
        EditionFilter.entries.forEach { f ->
            val on = f == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (on) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                    .clickable { onSelect(f) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    f.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun EditionCard(
    edition: EditionEntity,
    index: Int,
    cover: String?,
    progress: ReadingProgressEntity?,
    download: DownloadEntity?,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val done = progress?.isCompleted == true
    val total = progress?.totalPages?.coerceAtLeast(1) ?: 1
    val fraction = when {
        progress == null -> 0f
        done -> 1f
        else -> progress.currentPage.coerceIn(1, total).toFloat() / total
    }
    CardSurface(modifier.fillMaxWidth(), onClick = onOpen) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(64.dp)) {
                CoverImage(cover, edition.title, Modifier.size(width = 64.dp, height = 92.dp))
                if (done) {
                    Box(
                        Modifier.align(Alignment.Center).size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary) }
                }
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                        trackColor = Color.Black.copy(alpha = 0.4f),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "EDIÇÃO #%02d".format(index + 1),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (progress != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                    )
                    when {
                        done -> Pill("LIDA", SuccessGreen.copy(alpha = 0.15f), SuccessGreen, Modifier.padding(start = 8.dp))
                        progress != null -> Pill(
                            "${(fraction * 100).toInt()}%",
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer,
                            Modifier.padding(start = 8.dp),
                        )
                    }
                }
                Text(
                    edition.title.substringBeforeLast('.'),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Description, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    val info = buildList {
                        add(edition.format.uppercase())
                        if (progress != null) add("$total págs") else if (edition.sizeBytes > 0) add(formatBytes(edition.sizeBytes))
                    }.joinToString(" • ")
                    Text(
                        info,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    Text(
                        when {
                            done -> "  •  100% lido"
                            progress != null -> "  •  Continuar lendo"
                            else -> "  •  Não lido"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            done -> SuccessGreen
                            progress != null -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
            if (progress != null) {
                Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Opções da edição") }
                    androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Resetar leitura") },
                            leadingIcon = { Icon(Icons.Outlined.RestartAlt, null) },
                            onClick = { menu = false; onReset() },
                        )
                    }
                }
            }
            EditionAction(edition, progress, download, onOpen, onDownload, onRemoveDownload)
        }
    }
}

/** Botão à direita: estado do download (edições do Drive) ou ler/reler. */
@Composable
private fun EditionAction(
    edition: EditionEntity,
    progress: ReadingProgressEntity?,
    download: DownloadEntity?,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
) {
    val circle = Modifier.size(44.dp).clip(CircleShape)
    val outlined = circle.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
    when {
        edition.sourceUri.isEmpty() && (download?.status == DownloadStatus.QUEUED || download?.status == DownloadStatus.RUNNING) ->
            Box(outlined.clickable(onClick = onRemoveDownload), contentAlignment = Alignment.Center) {
                if (download.status == DownloadStatus.RUNNING && download.totalBytes > 0) {
                    CircularProgressIndicator(
                        progress = { (download.bytesDownloaded.toFloat() / download.totalBytes).coerceIn(0f, 1f) },
                        modifier = Modifier.size(32.dp), strokeWidth = 2.dp,
                    )
                } else CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 2.dp)
                Icon(Icons.Outlined.Close, "Cancelar download", Modifier.size(14.dp))
            }
        edition.sourceUri.isEmpty() && download?.status != DownloadStatus.DONE && progress == null ->
            Box(outlined.clickable(onClick = onDownload), contentAlignment = Alignment.Center) {
                val failed = download?.status == DownloadStatus.FAILED
                Icon(
                    Icons.Outlined.Download,
                    if (failed) "Falhou — tentar de novo" else "Baixar para ler offline",
                    tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        progress?.isCompleted == true -> Box(outlined.clickable(onClick = onOpen), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Replay, "Reler")
        }
        progress != null -> Box(circle.background(MaterialTheme.colorScheme.primary).clickable(onClick = onOpen), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, "Continuar", tint = MaterialTheme.colorScheme.onPrimary)
        }
        else -> Box(
            outlined.clickable(onClick = if (download?.status == DownloadStatus.DONE) onRemoveDownload else onOpen),
            contentAlignment = Alignment.Center,
        ) {
            if (download?.status == DownloadStatus.DONE) {
                Icon(Icons.Filled.DownloadDone, "Disponível offline (toque para remover)", tint = MaterialTheme.colorScheme.primary)
            } else {
                Icon(Icons.Filled.PlayArrow, "Ler")
            }
        }
    }
}
