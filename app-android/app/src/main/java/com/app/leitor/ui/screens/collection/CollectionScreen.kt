package com.app.leitor.ui.screens.collection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import com.app.leitor.ui.components.EmptyState
import com.app.leitor.ui.components.SkeletonGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.dao.SeriesWithCount
import com.app.leitor.ui.screens.series.SeriesCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CollectionViewModel @Inject constructor(
    seriesDao: SeriesDao,
    prefs: com.app.leitor.data.local.datastore.AppPreferences,
) : ViewModel() {
    /** Só a coleção do módulo ativo (HQs ou Livros). */
    val series: StateFlow<List<SeriesWithCount>?> = prefs.module.flatMapLatest { seriesDao.observeCollectionByKind(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** Favoritos = coleção do usuário (`user_collection`, a mesma do app Web). */
@Composable
fun CollectionScreen(onOpenSeries: (String) -> Unit, viewModel: CollectionViewModel = hiltViewModel()) {
    val series by viewModel.series.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text("Coleção", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp))
        val list = series
        when {
            list == null -> { SkeletonGrid(); return@Column }
            list.isEmpty() -> {
                EmptyState(
                    icon = Icons.Outlined.FavoriteBorder,
                    title = "Sua coleção está vazia",
                    message = "Toque no coração em uma série ou dentro do leitor para guardá-la aqui. Sincroniza com o app do PC.",
                )
                return@Column
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(112.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(list.orEmpty(), key = { it.series.slug }) { item -> SeriesCard(item) { onOpenSeries(item.series.slug) } }
        }
    }
}
