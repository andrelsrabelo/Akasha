package com.app.leitor.ui.screens.series

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.ui.graphics.Color
import com.app.leitor.ui.components.EmptyState
import com.app.leitor.ui.components.SkeletonGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.app.leitor.data.local.datastore.FolderKind
import com.app.leitor.data.local.db.dao.SeriesWithCount
import com.app.leitor.data.sync.SyncStatus
import java.io.File

@Composable
fun SeriesScreen(
    onOpenSeries: (String) -> Unit,
    onConfigureFolders: () -> Unit,
    viewModel: SeriesViewModel = hiltViewModel(),
) {
    val kind by viewModel.kind.collectAsStateWithLifecycle()
    val series by viewModel.series.collectAsStateWithLifecycle()
    val status by viewModel.syncStatus.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val running = status is SyncStatus.Running
    val folderConfigured = settings?.folder(kind)?.isConfigured == true
    val coverJob by viewModel.coverJob.collectAsStateWithLifecycle()
    val drivePausedUntil by viewModel.drivePausedUntil.collectAsStateWithLifecycle()
    val avulsos by viewModel.avulsosOnly.collectAsStateWithLifecycle()
    val booksList by viewModel.booksList.collectAsStateWithLifecycle()
    val hasAvulsos by viewModel.hasAvulsos.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (kind == FolderKind.BOOKS) "Livros" else "Séries", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            if (kind == FolderKind.BOOKS) {
                IconButton(onClick = viewModel::toggleBooksList) {
                    Icon(
                        if (booksList) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.List,
                        contentDescription = if (booksList) "Mostrar em grade" else "Mostrar em lista",
                    )
                }
            }
            IconButton(onClick = viewModel::refresh, enabled = !running) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar")
            }
        }

        when (val s = status) {
            is SyncStatus.Running -> Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(s.message, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            is SyncStatus.Failed -> Text(
                s.message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            is SyncStatus.Done -> if (s.added + s.removed > 0) Text(
                "+${s.added} novos · −${s.removed} removidos",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            SyncStatus.Idle -> Unit
        }

        CoverStatusBanner(
            job = coverJob,
            pausedUntil = drivePausedUntil,
            onPause = viewModel::pauseCovers,
            onResume = viewModel::resumeCovers,
            onRetry = viewModel::retryCovers,
        )
        if (hasAvulsos || avulsos) Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = !avulsos, onClick = { viewModel.setAvulsosOnly(false) }, label = { Text("Todas") })
            FilterChip(selected = avulsos, onClick = { viewModel.setAvulsosOnly(true) }, label = { Text("Avulsos") })
        }

        val list = series
        when {
            list == null -> SkeletonGrid() // só o instante da 1ª leitura do Room
            list.isEmpty() && running -> SkeletonGrid()
            list.isEmpty() -> if (!folderConfigured) EmptyState(
                icon = Icons.Outlined.FolderOpen,
                title = "Nenhuma pasta configurada",
                message = "Escolha a pasta do Google Drive ou do aparelho para montar sua biblioteca.",
                actionLabel = "Configurar pastas",
                onAction = onConfigureFolders,
            ) else EmptyState(
                icon = Icons.Outlined.LibraryBooks,
                title = "Nenhuma série encontrada",
                message = "Confira se a pasta tem arquivos CBZ, ZIP ou PDF e toque em Atualizar.",
                actionLabel = "Atualizar",
                onAction = viewModel::refresh,
            )
            kind == FolderKind.BOOKS && booksList -> androidx.compose.foundation.lazy.LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list, key = { it.series.slug }) { item ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenSeries(item.series.slug) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(width = 48.dp, height = 72.dp).clip(RoundedCornerShape(6.dp))) {
                            CoverImage(item.series.coverPath, item.series.title, Modifier.fillMaxSize())
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(item.series.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(
                                    item.series.publisher.takeIf { it.isNotBlank() },
                                    "${item.editionCount} arquivo(s)",
                                    item.series.sagaIndex?.let { "Livro ${if (it % 1f == 0f) it.toInt() else it}" },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(112.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(list, key = { it.series.slug }) { item -> SeriesCard(item) { onOpenSeries(item.series.slug) } }
            }
        }
    }
}

/** Faixa discreta com o andamento das capas, a pausa do Drive e o botão Pausar/Retomar/Tentar agora. */
@Composable
private fun CoverStatusBanner(
    job: com.app.leitor.data.repository.CoverJob?,
    pausedUntil: Long?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
) {
    val now = System.currentTimeMillis()
    val rateLimited = pausedUntil != null && pausedUntil > now
    val message: String
    val action: String
    val onAction: () -> Unit
    when {
        rateLimited -> {
            val minutes = ((pausedUntil!! - now) / 60_000).coerceAtLeast(1)
            message = "Google Drive limitou temporariamente as requisições. Retomando em $minutes min"
            action = "Tentar agora"; onAction = onRetry
        }
        job != null && job.paused -> {
            message = "Capas pausadas: ${job.done}/${job.total}"
            action = "Retomar"; onAction = onResume
        }
        job != null && job.running -> {
            message = "Organizando biblioteca: ${job.done}/${job.total} capas"
            action = "Pausar"; onAction = onPause
        }
        else -> return
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
fun SeriesCard(item: SeriesWithCount, onClick: () -> Unit) {
    Column(modifier = Modifier.clickable(onClick = onClick)) {
        Box {
            CoverImage(item.series.coverPath, item.series.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            if (item.downloadedCount > 0) {
                // Badge discreto: quantas edições estão disponíveis offline.
                Row(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.DownloadDone, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("${item.downloadedCount}", style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(start = 3.dp))
                }
            }
            if (item.completedCount > 0 && item.editionCount > 0) {
                LinearProgressIndicator(
                    progress = { item.completedCount.toFloat() / item.editionCount },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                    trackColor = Color.Black.copy(alpha = 0.4f),
                )
            }
        }
        Text(
            item.series.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            "${item.editionCount} ${if (item.editionCount == 1) "edição" else "edições"}" +
                if (item.completedCount > 0) " · ${item.completedCount} lida(s)" else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Capa lida do disco (filesDir/covers) via Coil; placeholder com inicial quando ainda não existe. */
@Composable
fun CoverImage(path: String?, title: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    if (path != null) {
        AsyncImage(
            model = File(path),
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape),
        )
    } else {
        Box(
            modifier = modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                title.firstOrNull()?.uppercase() ?: "?",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
