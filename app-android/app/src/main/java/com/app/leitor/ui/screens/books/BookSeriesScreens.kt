package com.app.leitor.ui.screens.books

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.datastore.FolderKind
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.dao.SeriesWithCount
import com.app.leitor.domain.model.normalizeSeriesSlug
import com.app.leitor.ui.components.EmptyState
import com.app.leitor.ui.screens.series.CoverImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Saga (série de livros): agrupa as séries de livros pelo nome da saga (ou pelo nome da pasta). */
data class BookSaga(val key: String, val name: String, val members: List<SeriesWithCount>) {
    val coverPath: String? get() = members.firstNotNullOfOrNull { it.series.coverPath }
    val readCount: Int get() = members.count { isRead(it) }
}

/** Lido = todas as edições concluídas (série com ao menos uma edição). */
internal fun isRead(m: SeriesWithCount): Boolean = m.editionCount > 0 && m.completedCount >= m.editionCount

/** Ordem de leitura: número da saga (1, 2, 2.5…), sem número por último, depois pelo título. */
internal fun sagaOrder(members: List<SeriesWithCount>): List<SeriesWithCount> =
    members.sortedWith(
        compareBy<SeriesWithCount>({ it.series.sagaIndex == null }, { it.series.sagaIndex ?: 0f }, { it.series.title.lowercase() }),
    )

internal fun buildSagas(list: List<SeriesWithCount>): List<BookSaga> =
    list.groupBy { normalizeSeriesSlug(it.series.sagaName ?: it.series.title) }
        .map { (key, members) ->
            val name = members.firstNotNullOfOrNull { it.series.sagaName } ?: members.first().series.title
            BookSaga(key, name, sagaOrder(members))
        }
        .sortedBy { it.name.lowercase() }

/** "2" ou "2.5" — número de ordem sem casas decimais quando for inteiro. */
internal fun formatIndex(v: Float?): String? = v?.let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }

@HiltViewModel
class BookSeriesViewModel @Inject constructor(seriesDao: SeriesDao) : ViewModel() {
    val sagas: StateFlow<List<BookSaga>?> = seriesDao.observeWithCount(FolderKind.BOOKS)
        .map { buildSagas(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@HiltViewModel
class BookSagaViewModel @Inject constructor(
    savedState: SavedStateHandle,
    seriesDao: SeriesDao,
    private val editionDao: EditionDao,
    progressDao: com.app.leitor.data.local.db.dao.ProgressDao,
) : ViewModel() {
    private val key: String = checkNotNull(savedState["key"])

    /** Percentual lido por livro da saga (slug -> 0..100). */
    val percents: StateFlow<Map<String, Int>> = progressDao.observePercentBySeries()
        .map { list -> list.associate { it.slug to it.percent } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val saga: StateFlow<BookSaga?> = seriesDao.observeWithCount(FolderKind.BOOKS)
        .map { list -> buildSagas(list).firstOrNull { it.key == key } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** fileId da primeira edição da série do livro (é o que o leitor abre). */
    suspend fun fileIdOf(member: SeriesWithCount): String? =
        editionDao.listBySeries(member.series.slug).firstOrNull()?.fileId
}

/** Aba Séries do módulo Livros: uma capa por saga, com quantos livros foram lidos. */
@Composable
fun BookSeriesScreen(
    onOpenSaga: (String) -> Unit,
    viewModel: BookSeriesViewModel = hiltViewModel(),
) {
    val sagas by viewModel.sagas.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text(
            "Séries",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
        )
        val list = sagas
        when {
            list == null -> Unit
            list.isEmpty() -> EmptyState(
                icon = Icons.Outlined.CollectionsBookmark,
                title = "Nenhuma série de livros",
                message = "Livros de uma mesma pasta, ou com nome como “Duna - Livro 2”, aparecem agrupados aqui.",
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(112.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(list, key = { it.key }) { saga ->
                    Column(Modifier.clickable { onOpenSaga(saga.key) }) {
                        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp))) {
                            CoverImage(saga.coverPath, saga.name, Modifier.fillMaxSize())
                        }
                        Text(
                            saga.name,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        Text(
                            "${saga.members.size} livro(s) · ${saga.readCount} lido(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Detalhes da saga: progresso, botão Continuar/Começar e lista na ordem de leitura. */
@Composable
fun BookSagaScreen(
    onBack: () -> Unit,
    onOpenSeries: (String) -> Unit,
    onOpenEdition: (String) -> Unit,
    viewModel: BookSagaViewModel = hiltViewModel(),
) {
    val saga by viewModel.saga.collectAsStateWithLifecycle()
    val percents by viewModel.percents.collectAsStateWithLifecycle()
    val s = saga ?: return
    val scope = rememberCoroutineScope()
    val next = s.members.firstOrNull { !isRead(it) }
    val nextPercent = next?.let { percents[it.series.slug] } ?: 0
    val anyRead = s.members.any { isRead(it) } || nextPercent > 0
    val percent = if (s.members.isEmpty()) 0 else s.readCount * 100 / s.members.size

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
                Text(
                    s.name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.width(120.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp))) {
                    CoverImage(s.coverPath, s.name, Modifier.fillMaxSize())
                }
                Column(Modifier.padding(start = 16.dp)) {
                    Text("${s.readCount} de ${s.members.size} lidos · $percent%", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${s.members.size} livro(s) na ordem de leitura",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        item {
            val target = next ?: s.members.firstOrNull()
            if (target != null) {
                val label = when {
                    next == null -> "Reler a partir do Livro ${formatIndex(s.members.first().series.sagaIndex) ?: "1"}"
                    anyRead -> "Continuar Livro ${formatIndex(next.series.sagaIndex) ?: "—"}" +
                        if (nextPercent in 1..99) " ($nextPercent%)" else ""
                    else -> "Começar Livro ${formatIndex(next.series.sagaIndex) ?: "1"}"
                }
                Button(
                    onClick = { scope.launch { viewModel.fileIdOf(target)?.let(onOpenEdition) } },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text(label) }
            }
        }
        items(s.members, key = { it.series.slug }) { m ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Row(
                Modifier.fillMaxWidth().clickable { onOpenSeries(m.series.slug) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(44.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))) {
                    CoverImage(m.series.coverPath, m.series.title, Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    formatIndex(m.series.sagaIndex)?.let {
                        Text("Livro $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(m.series.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        when {
                            isRead(m) -> "Concluído ✓"
                            m.editionCount == 0 -> "Sem arquivos"
                            (percents[m.series.slug] ?: 0) > 0 -> "Lendo · ${percents[m.series.slug]}%"
                            else -> "Não iniciado"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { onOpenSeries(m.series.slug) }) { Text("Abrir") }
            }
        }
    }
}
