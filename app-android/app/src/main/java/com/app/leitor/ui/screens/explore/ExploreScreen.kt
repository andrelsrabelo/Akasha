package com.app.leitor.ui.screens.explore

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.app.leitor.data.local.db.dao.PublisherSummary
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.dao.SeriesOverview
import com.app.leitor.ui.components.CardSurface
import com.app.leitor.ui.components.EmptyState
import com.app.leitor.ui.components.IconTile
import com.app.leitor.ui.components.OutlinePill
import com.app.leitor.ui.components.Pill
import com.app.leitor.ui.components.PublisherMonogram
import com.app.leitor.ui.components.ScreenPadding
import com.app.leitor.ui.components.SectionHeader
import com.app.leitor.ui.components.SkeletonRows
import com.app.leitor.ui.components.SuccessGreen
import com.app.leitor.ui.components.plural
import com.app.leitor.ui.screens.series.CoverImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import javax.inject.Inject

enum class ExploreSort(val label: String) { TITLE("A–Z"), EDITIONS("Mais edições"), RECENT("Lidas recentemente") }
enum class ExploreFilter(val label: String) { ALL("Todas as Séries"), READING("Em andamento"), UNREAD("Não iniciadas"), DONE("Concluídas") }

/** Chave "" = biblioteca inteira (pastas sem nível de editora). */
const val ALL_PUBLISHERS = ""

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExploreViewModel @Inject constructor(
    savedState: SavedStateHandle,
    seriesDao: SeriesDao,
    prefs: com.app.leitor.data.local.datastore.AppPreferences,
) : ViewModel() {
    private val module = prefs.module

    /** Aberto a partir do Início (card de editora) = rota empilhada com voltar. */
    val fromRoute: String? = savedState.get<String>("publisher")?.let(Uri::decode)

    val publishers: StateFlow<List<PublisherSummary>?> = module.flatMapLatest { seriesDao.observePublishers(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val chosen = MutableStateFlow(fromRoute)
    val sort = MutableStateFlow(ExploreSort.TITLE)
    val filter = MutableStateFlow(ExploreFilter.ALL)

    /** Editora em exibição: a escolhida, ou a com mais edições. */
    val selected: StateFlow<String?> = combine(chosen, publishers) { c, list ->
        when {
            c != null -> c
            list == null -> null
            else -> list.firstOrNull()?.name ?: ALL_PUBLISHERS
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), fromRoute)

    private val overview = combine(selected, module) { p, k -> p to k }
        .flatMapLatest { (p, k) -> seriesDao.observeOverview(k, p ?: ALL_PUBLISHERS) }

    val all: StateFlow<List<SeriesOverview>?> = overview
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val series: StateFlow<List<SeriesOverview>?> = combine(overview, sort, filter) { list, s, f ->
        list.filter {
            when (f) {
                ExploreFilter.ALL -> true
                ExploreFilter.READING -> it.lastReadAt != null && it.completedCount < it.editionCount
                ExploreFilter.UNREAD -> it.lastReadAt == null
                ExploreFilter.DONE -> it.editionCount > 0 && it.completedCount == it.editionCount
            }
        }.let { l ->
            when (s) {
                ExploreSort.TITLE -> l
                ExploreSort.EDITIONS -> l.sortedByDescending { it.editionCount }
                ExploreSort.RECENT -> l.sortedByDescending { it.lastReadAt ?: 0L }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun select(name: String) { chosen.value = name; filter.value = ExploreFilter.ALL }
}

private fun genres(json: String?): List<String> = runCatching {
    Json.parseToJsonElement(json ?: "[]").jsonArray.map { it.jsonPrimitive.content }
}.getOrDefault(emptyList())

/** Explorar (design Stitch "Editora - Séries & Catálogo"): página da editora com as séries dela. */
@Composable
fun ExploreScreen(
    onOpenSeries: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: ExploreViewModel = hiltViewModel(),
) {
    val publishers by viewModel.publishers.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val all by viewModel.all.collectAsStateWithLifecycle()
    val series by viewModel.series.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = if (onBack != null) 4.dp else ScreenPadding, end = 8.dp, top = 8.dp, bottom = 8.dp)
                    .height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
                Text("Explorar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        }

        val list = series
        val pubs = publishers
        if (list == null || pubs == null || selected == null) { SkeletonRows(); return@Column }
        if (pubs.isEmpty() && all.isNullOrEmpty()) {
            EmptyState(
                icon = Icons.Outlined.LibraryBooks,
                title = "Nada para explorar ainda",
                message = "Organize o Drive como Editora > Série > Edições para navegar por editora.",
            )
            return@Column
        }

        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Troca rápida de editora (só na aba; vindo do Início a editora é fixa).
            if (viewModel.fromRoute == null && pubs.size > 1) item(key = "switcher") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = ScreenPadding, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(pubs, key = { it.name }) { p ->
                        FilterChip(
                            selected = p.name == selected,
                            onClick = { viewModel.select(p.name) },
                            label = { Text(p.name, maxLines = 1) },
                            leadingIcon = { PublisherMonogram(p.name, size = 20) },
                        )
                    }
                }
            }

            item(key = "header") {
                PublisherHeader(
                    name = selected!!.ifEmpty { "Minha Biblioteca" },
                    series = all.orEmpty(),
                )
            }

            item(key = "filters") {
                Column {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = ScreenPadding),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(ExploreFilter.entries) { f ->
                            FilterChip(
                                selected = f == filter,
                                onClick = { viewModel.filter.value = f },
                                label = { Text(f.label) },
                                shape = RoundedCornerShape(50),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(start = ScreenPadding, end = ScreenPadding, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SortMenu(sort) { viewModel.sort.value = it }
                        Spacer(Modifier.weight(1f))
                        Text(
                            plural(list.size, "série", "séries"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item(key = "list-header") { SectionHeader("Séries da Editora") }
            if (list.isEmpty()) item(key = "empty") {
                Text(
                    "Nenhuma série neste filtro.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = ScreenPadding),
                )
            }
            items(list, key = { it.series.slug }) { s ->
                SeriesOverviewCard(s, Modifier.padding(horizontal = ScreenPadding)) { onOpenSeries(s.series.slug) }
            }
        }
    }
}

@Composable
private fun SortMenu(sort: ExploreSort, onSort: (ExploreSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(Icons.Outlined.Sort, null, Modifier.size(18.dp))
            Text(sort.label, modifier = Modifier.padding(start = 8.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ExploreSort.entries.forEach { s ->
                DropdownMenuItem(text = { Text((if (s == sort) "✓ " else "    ") + s.label) }, onClick = { onSort(s); open = false })
            }
        }
    }
}

@Composable
private fun PublisherHeader(name: String, series: List<SeriesOverview>) {
    val banner = series.firstOrNull { it.series.coverPath != null }?.series?.coverPath
    Column {
        Box(Modifier.fillMaxWidth().height(200.dp)) {
            if (banner != null) {
                AsyncImage(
                    model = File(banner),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().blur(18.dp),
                )
            } else {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer))
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.2f), 1f to MaterialTheme.colorScheme.background),
                ),
            )
            PublisherMonogram(
                name,
                size = 88,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = ScreenPadding)
                    .border(3.dp, MaterialTheme.colorScheme.background, RoundedCornerShape(22.dp)),
            )
        }
        Text(
            name,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = ScreenPadding).padding(top = 12.dp),
        )
        val editions = series.sumOf { it.editionCount }
        val read = series.sumOf { it.completedCount }
        CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).padding(top = 14.dp)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Stat(Icons.AutoMirrored.Outlined.MenuBook, "CATÁLOGO", plural(series.size, "Série", "Séries"), Modifier.weight(1f))
                VerticalDivider(Modifier.height(40.dp), color = MaterialTheme.colorScheme.outline)
                Stat(Icons.Outlined.Layers, "ACERVO", plural(editions, "Edição", "Edições"), Modifier.weight(1f).padding(start = 12.dp))
                VerticalDivider(Modifier.height(40.dp), color = MaterialTheme.colorScheme.outline)
                Stat(Icons.Outlined.CheckCircle, "LIDAS", "$read", Modifier.weight(0.7f).padding(start = 12.dp), SuccessGreen)
            }
        }
    }
}

@Composable
private fun Stat(icon: ImageVector, label: String, value: String, modifier: Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, size = 36, container = MaterialTheme.colorScheme.surfaceVariant, tint = tint)
        Column(Modifier.padding(start = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun SeriesOverviewCard(item: SeriesOverview, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val s = item.series
    CardSurface(modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(14.dp)) {
            Box {
                CoverImage(s.coverPath, s.title, Modifier.size(width = 104.dp, height = 156.dp))
                val (label, color) = when {
                    item.editionCount > 0 && item.completedCount == item.editionCount -> "LIDA" to SuccessGreen
                    item.lastReadAt != null -> "EM ANDAMENTO" to MaterialTheme.colorScheme.primary
                    else -> null to Color.Transparent
                }
                if (label != null) {
                    Pill(label, color, Color.White, Modifier.padding(6.dp))
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp).height(156.dp)) {
                val g = genres(item.genresJson)
                if (g.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinePill(g[0], color = MaterialTheme.colorScheme.primary)
                        g.getOrNull(1)?.let { OutlinePill(it) }
                    }
                }
                Text(
                    s.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = if (g.isNotEmpty()) 8.dp else 0.dp),
                )
                item.synopsis?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        plural(item.editionCount, "edição", "edições"),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 6.dp).weight(1f),
                    )
                    TextButton(
                        onClick = onClick,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text("Volumes", color = MaterialTheme.colorScheme.onSurface)
                        Icon(Icons.AutoMirrored.Outlined.ArrowForwardIos, null, Modifier.padding(start = 4.dp).size(12.dp), tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
