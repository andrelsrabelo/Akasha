package com.app.leitor.ui.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.app.leitor.R
import com.app.leitor.data.local.db.dao.ActivityStats
import com.app.leitor.data.local.db.dao.PublisherSummary
import com.app.leitor.data.local.db.dao.RecentRead
import com.app.leitor.data.local.db.dao.SeriesWithCount
import com.app.leitor.data.sync.SyncStatus
import com.app.leitor.ui.components.CardSurface
import com.app.leitor.ui.components.EmptyState
import com.app.leitor.ui.components.Pill
import com.app.leitor.ui.components.PublisherMonogram
import com.app.leitor.ui.components.ScreenPadding
import com.app.leitor.ui.components.SectionHeader
import com.app.leitor.ui.components.SkeletonBox
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.SwapHoriz
import com.app.leitor.ui.screens.series.CoverImage
import java.io.File
import kotlin.math.abs

/** Início (design Stitch "Início - Biblioteca & Editoras"), montado só com dados reais do Room. */
@Composable
fun HomeScreen(
    email: String?,
    offline: Boolean,
    onSignOut: () -> Unit,
    onConfigureFolders: () -> Unit,
    onOpenEdition: (String) -> Unit,
    onOpenSeries: (String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenPublisher: (String) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenCalendar: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val continueReading by viewModel.continueReading.collectAsStateWithLifecycle()
    val featured by viewModel.featured.collectAsStateWithLifecycle()
    val publishers by viewModel.publishers.collectAsStateWithLifecycle()
    val mostRead by viewModel.mostRead.collectAsStateWithLifecycle()
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    val status by viewModel.syncStatus.collectAsStateWithLifecycle()
    val syncing = status is SyncStatus.Running
    val module by viewModel.module.collectAsStateWithLifecycle()
    val isBooks = module == com.app.leitor.data.local.datastore.FolderKind.BOOKS

    Column(Modifier.fillMaxSize()) {
        HomeTopBar(
            email = email,
            offline = offline,
            syncing = syncing,
            onRefresh = viewModel::refresh,
            onConfigureFolders = onConfigureFolders,
            onSignOut = onSignOut,
            onOpenProfile = onOpenProfile,
            onOpenDownloads = onOpenDownloads,
            onOpenCalendar = onOpenCalendar,
            isBooks = isBooks,
            onSwitchModule = { viewModel.switchModule(if (isBooks) com.app.leitor.data.local.datastore.FolderKind.COMICS else com.app.leitor.data.local.datastore.FolderKind.BOOKS) },
        )

        val library = mostRead
        when {
            library == null -> HomeSkeleton()
            library.isEmpty() && syncing -> HomeSkeleton()
            library.isEmpty() -> EmptyState(
                icon = Icons.Outlined.FolderOpen,
                title = if (isBooks) "Sua estante está vazia" else "Sua biblioteca está vazia",
                message = if (isBooks) "Escolha a pasta do Google Drive ou do aparelho com seus livros." else "Escolha a pasta do Google Drive ou do aparelho com suas HQs e mangás.",
                actionLabel = "Configurar pastas",
                onAction = onConfigureFolders,
            )
            else -> LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(28.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (status is SyncStatus.Failed) item {
                    Text(
                        (status as SyncStatus.Failed).message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = ScreenPadding),
                    )
                }

                val reading = continueReading.orEmpty()
                if (reading.isNotEmpty()) item(key = "continue") {
                    Column(Modifier.padding(top = 16.dp)) {
                        SectionHeader("Continue Lendo", action = "Histórico", onAction = onOpenHistory)
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = ScreenPadding),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(reading, key = { it.progress.fileId }) { ContinueCard(it) { onOpenEdition(it.progress.fileId) } }
                        }
                    }
                }

                featured?.let { f ->
                    item(key = "featured") {
                        FeaturedCard(
                            featured = f,
                            onRead = { f.next?.let { onOpenEdition(it.fileId) } ?: onOpenSeries(f.series.series.slug) },
                            onOpenSeries = { onOpenSeries(f.series.series.slug) },
                            onToggleCollection = { viewModel.toggleCollection(f.series.series.slug) },
                            modifier = Modifier.padding(horizontal = ScreenPadding).padding(top = if (reading.isEmpty()) 16.dp else 0.dp),
                        )
                    }
                }

                if (publishers.isNotEmpty()) item(key = "publishers") {
                    Column {
                        val n = publishers.size
                        SectionHeader("Editoras & Selos", trailing = "$n ${if (n == 1) "editora" else "editoras"}")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = ScreenPadding),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(publishers, key = { it.name }) { p -> PublisherCard(p) { onOpenPublisher(p.name) } }
                        }
                    }
                }

                item(key = "most-read-header") {
                    val anyRead = library.any { it.completedCount > 0 } || reading.isNotEmpty()
                    SectionHeader(
                        when {
                            isBooks && anyRead -> "Seus Livros Mais Lidos"
                            isBooks -> "Da Sua Estante"
                            anyRead -> "Suas Séries Mais Lidas"
                            else -> "Da Sua Biblioteca"
                        },
                    )
                }
                items(library, key = { "s-" + it.series.slug }) { s ->
                    SeriesRowCard(s, Modifier.padding(horizontal = ScreenPadding).padding(top = 0.dp)) { onOpenSeries(s.series.slug) }
                }

                activity?.let { a -> item(key = "activity") { ActivityCard(a, Modifier.padding(horizontal = ScreenPadding), onClick = onOpenCalendar) } }
            }
        }
    }
}

// ---------------------------------------------------------------- Top bar

@Composable
private fun HomeTopBar(
    email: String?,
    offline: Boolean,
    syncing: Boolean,
    onRefresh: () -> Unit,
    onConfigureFolders: () -> Unit,
    onSignOut: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenCalendar: () -> Unit,
    isBooks: Boolean,
    onSwitchModule: () -> Unit,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = ScreenPadding, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.logo_dark),
                contentDescription = "Akasha",
                modifier = Modifier.height(26.dp),
                contentScale = ContentScale.Fit,
            )
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text("Início", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    if (isBooks) "Livros" else "HQs & Mangás",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (offline) {
                Icon(
                    Icons.Outlined.CloudOff,
                    contentDescription = "Modo offline",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 8.dp).size(20.dp),
                )
            }
            IconButton(onClick = onRefresh, enabled = !syncing) {
                if (syncing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar biblioteca")
            }
            AccountMenu(email, onConfigureFolders, onSignOut, onOpenProfile, onOpenDownloads, onOpenCalendar, isBooks, onSwitchModule)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
}

@Composable
private fun AccountMenu(
    email: String?,
    onConfigureFolders: () -> Unit,
    onSignOut: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenCalendar: () -> Unit,
    isBooks: Boolean,
    onSwitchModule: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier
                .padding(start = 4.dp)
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer)
                .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                .clickable { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                email?.firstOrNull()?.uppercase() ?: "?",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (email != null) {
                Text(
                    email,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                HorizontalDivider()
            }
            DropdownMenuItem(
                text = { Text(if (isBooks) "Ir para HQs & Mangás" else "Ir para Livros") },
                leadingIcon = { Icon(Icons.Outlined.SwapHoriz, null) },
                onClick = { open = false; onSwitchModule() },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Perfil e preferências") },
                leadingIcon = { Icon(Icons.Outlined.AccountCircle, null) },
                onClick = { open = false; onOpenProfile() },
            )
            DropdownMenuItem(
                text = { Text("Downloads offline") },
                leadingIcon = { Icon(Icons.Outlined.DownloadForOffline, null) },
                onClick = { open = false; onOpenDownloads() },
            )
            DropdownMenuItem(
                text = { Text("Calendário de leituras") },
                leadingIcon = { Icon(Icons.Outlined.CalendarMonth, null) },
                onClick = { open = false; onOpenCalendar() },
            )
            DropdownMenuItem(
                text = { Text("Pastas da biblioteca") },
                leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                onClick = { open = false; onConfigureFolders() },
            )
            DropdownMenuItem(
                text = { Text("Sair") },
                leadingIcon = { Icon(Icons.Outlined.Logout, null) },
                onClick = { open = false; onSignOut() },
            )
        }
    }
}

// ---------------------------------------------------------------- Seções

@Composable
private fun ContinueCard(item: RecentRead, onContinue: () -> Unit) {
    val p = item.progress
    val total = p.totalPages.coerceAtLeast(1)
    val fraction = p.currentPage.coerceIn(1, total).toFloat() / total
    CardSurface(Modifier.width(300.dp), onClick = onContinue) {
        Row(Modifier.padding(14.dp)) {
            Box {
                CoverImage(item.coverPath, item.seriesTitle ?: item.editionTitle, Modifier.size(width = 92.dp, height = 138.dp))
                item.publisher?.takeIf { it.isNotBlank() }?.let {
                    Pill(it.take(10), Color.Black.copy(alpha = 0.7f), Color.White, Modifier.padding(6.dp))
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(
                    (item.seriesTitle ?: "").uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.editionTitle.substringBeforeLast('.'),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Pág. ${p.currentPage} de $total",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("Progresso", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
                LinearProgressIndicator(
                    progress = { fraction },
                    strokeCap = StrokeCap.Round,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).height(6.dp),
                )
                Button(onClick = onContinue, modifier = Modifier.fillMaxWidth().height(40.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                    Text("Continuar", modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun FeaturedCard(
    featured: Featured,
    onRead: () -> Unit,
    onOpenSeries: () -> Unit,
    onToggleCollection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = featured.series.series
    val meta = featured.metadata
    CardSurface(modifier.fillMaxWidth(), onClick = onOpenSeries) {
        Column {
            Box(Modifier.fillMaxWidth().height(200.dp)) {
                if (s.coverPath != null) {
                    AsyncImage(
                        model = File(s.coverPath),
                        contentDescription = s.title,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(0.45f to Color.Transparent, 1f to MaterialTheme.colorScheme.surface),
                    ),
                )
                Pill(
                    "DESTAQUE DA SEMANA",
                    MaterialTheme.colorScheme.primary,
                    MaterialTheme.colorScheme.onPrimary,
                    Modifier.padding(14.dp),
                )
            }
            Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
                val n = featured.series.editionCount
                val info = listOfNotNull(
                    s.publisher.takeIf { it.isNotBlank() },
                    featured.genres.firstOrNull(),
                    "$n ${if (n == 1) "edição" else "edições"}",
                ).joinToString("  •  ")
                Text(
                    info.uppercase(),
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.sp),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    meta?.cleanTitle?.takeIf { it.isNotBlank() } ?: s.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                meta?.synopsis?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onRead, modifier = Modifier.weight(1f).height(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(20.dp))
                        Text(
                            if (featured.next?.hasProgress == true) "Continuar Leitura" else "Começar Leitura",
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    OutlinedIconButton(
                        onClick = onToggleCollection,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.padding(start = 12.dp).size(48.dp),
                    ) {
                        Icon(
                            if (s.inCollection) Icons.Filled.Bookmark else Icons.Outlined.BookmarkAdd,
                            contentDescription = if (s.inCollection) "Remover da coleção" else "Adicionar à coleção",
                            tint = if (s.inCollection) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PublisherCard(p: PublisherSummary, onClick: () -> Unit) {
    CardSurface(Modifier.width(150.dp), onClick = onClick) {
        Column(Modifier.padding(14.dp)) {
            PublisherMonogram(p.name)
            Text(
                p.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                "${p.editionCount} ${if (p.editionCount == 1) "edição" else "edições"}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SeriesRowCard(item: SeriesWithCount, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val s = item.series
    CardSurface(modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(14.dp)) {
            Box {
                CoverImage(s.coverPath, s.title, Modifier.size(width = 88.dp, height = 132.dp))
                Pill(
                    "${item.editionCount} ed.",
                    Color.Black.copy(alpha = 0.7f),
                    Color.White,
                    Modifier.align(Alignment.BottomStart).padding(6.dp),
                )
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                if (s.publisher.isNotBlank()) {
                    Text(
                        s.publisher.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Text(
                    s.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.weight(1f))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (icon, label) = when {
                        item.editionCount > 0 && item.completedCount == item.editionCount ->
                            Icons.Outlined.CheckCircle to "Todas lidas"
                        item.completedCount > 0 -> Icons.Outlined.CheckCircle to "${item.completedCount} de ${item.editionCount} lidas"
                        item.downloadedCount > 0 -> Icons.Outlined.DownloadDone to "${item.downloadedCount} offline"
                        else -> Icons.AutoMirrored.Outlined.MenuBook to "Nenhuma lida ainda"
                    }
                    Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp).weight(1f),
                    )
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Abrir série", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityCard(a: ActivityStats, modifier: Modifier = Modifier, onClick: () -> Unit) {
    CardSurface(modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Bolt, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "ÚLTIMOS 7 DIAS",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    if (a.completed > 0) {
                        Pill(
                            "${a.completed} ${if (a.completed == 1) "CONCLUÍDA" else "CONCLUÍDAS"}",
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.onPrimary,
                            Modifier.padding(start = 8.dp),
                        )
                    }
                }
                Text(
                    when (a.opened) {
                        0 -> "Nenhuma leitura esta semana. Que tal começar o destaque?"
                        1 -> "Você avançou em 1 edição esta semana!"
                        else -> "Você avançou em ${a.opened} edições esta semana!"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Box(
                Modifier.size(40.dp).clip(CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Insights, null, Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun HomeSkeleton() {
    Column(Modifier.padding(ScreenPadding), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SkeletonBox(Modifier.size(width = 180.dp, height = 24.dp))
        SkeletonBox(Modifier.fillMaxWidth().height(166.dp), corner = 20.dp)
        SkeletonBox(Modifier.fillMaxWidth().height(320.dp), corner = 20.dp)
        SkeletonBox(Modifier.fillMaxWidth().height(110.dp), corner = 20.dp)
    }
}
