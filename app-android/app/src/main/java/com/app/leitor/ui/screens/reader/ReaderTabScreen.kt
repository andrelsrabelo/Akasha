package com.app.leitor.ui.screens.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import com.app.leitor.ui.components.EmptyState
import com.app.leitor.ui.components.SkeletonRows
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.db.dao.ProgressDao
import com.app.leitor.data.local.db.dao.RecentRead
import com.app.leitor.ui.screens.series.CoverImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReaderTabViewModel @Inject constructor(
    progressDao: ProgressDao,
    prefs: com.app.leitor.data.local.datastore.AppPreferences,
) : ViewModel() {
    val recent: StateFlow<List<RecentRead>?> = prefs.module.flatMapLatest { progressDao.observeRecentReads(it, 30) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** Aba "Leitor": continuar lendo + histórico recente (vem do Room, inclusive progresso vindo do PC/Web). */
@Composable
fun ReaderTabScreen(onOpen: (String) -> Unit, viewModel: ReaderTabViewModel = hiltViewModel()) {
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text("Leitor", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp))
        val list = recent
        when {
            list == null -> { SkeletonRows(); return@Column }
            list.isEmpty() -> {
                EmptyState(
                    icon = Icons.Outlined.AutoStories,
                    title = "Nada lido ainda",
                    message = "Abra uma edição em Séries para começar. O progresso aparece aqui, inclusive o do app do PC.",
                )
                return@Column
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(list.orEmpty(), key = { it.progress.fileId }) { item ->
                val p = item.progress
                Row(Modifier.fillMaxWidth().clickable { onOpen(p.fileId) }, verticalAlignment = Alignment.CenterVertically) {
                    CoverImage(item.coverPath, item.seriesTitle ?: item.editionTitle, Modifier.width(56.dp).aspectRatio(2f / 3f))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(item.seriesTitle ?: "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                        Text(item.editionTitle.substringBeforeLast('.'), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val total = p.totalPages.coerceAtLeast(1)
                        LinearProgressIndicator(progress = { p.currentPage.coerceIn(1, total).toFloat() / total }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                        Text(
                            if (p.isCompleted) "Concluída" else "Página ${p.currentPage} de $total",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
