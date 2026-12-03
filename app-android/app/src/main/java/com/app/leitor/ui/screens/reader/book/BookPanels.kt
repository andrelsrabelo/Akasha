package com.app.leitor.ui.screens.reader.book

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.leitor.data.local.db.entity.AnnotationEntity
import com.app.leitor.data.local.db.entity.AnnotationKind
import com.app.leitor.data.remote.lookup.LookupRepository
import com.app.leitor.data.remote.lookup.LookupResult

val HighlightColors = linkedMapOf(
    "yellow" to Color(0xFFFFCC00),
    "green" to Color(0xFF4CD964),
    "blue" to Color(0xFF409CFF),
    "pink" to Color(0xFFFF4081),
    "purple" to Color(0xFFAF52DE),
)

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Trecho", text))
    Toast.makeText(context, "Copiado", Toast.LENGTH_SHORT).show()
}

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Toast.makeText(context, "Nenhum navegador disponível", Toast.LENGTH_SHORT).show() }
}

// ------------------------------------------------------------------ Sumário + anotações

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentsSheet(
    vm: BookReaderViewModel,
    annotations: List<AnnotationEntity>,
    currentChapter: Int,
    onDismiss: () -> Unit,
    onEdit: (AnnotationEntity) -> Unit,
) {
    val toc by vm.toc.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    val bookmarks = annotations.filter { it.kind == AnnotationKind.BOOKMARK || (it.kind.isEmpty() && it.isBookmark) }
    val highlights = annotations.filter { it.kind == AnnotationKind.HIGHLIGHT }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(tab == 0, onClick = { tab = 0 }, text = { Text("Sumário") })
            Tab(tab == 1, onClick = { tab = 1 }, text = { Text("Marcadores (${bookmarks.size})") })
            Tab(tab == 2, onClick = { tab = 2 }, text = { Text("Destaques (${highlights.size})") })
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 560.dp).padding(bottom = 16.dp)) {
            when (tab) {
                0 -> {
                    if (toc.isEmpty()) item { Empty("Este livro não tem sumário.") }
                    items(toc.size) { i ->
                        val t = toc[i]
                        val current = t.chapter == currentChapter
                        Text(
                            t.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                                .clickable { vm.goToChapter(t.chapter, t.anchor); onDismiss() }
                                .padding(start = (20 + 16 * t.level.coerceAtMost(4)).dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                        )
                    }
                }
                1 -> {
                    if (bookmarks.isEmpty()) item { Empty("Toque no marcador na barra superior para salvar a página.") }
                    items(bookmarks, key = { it.id }) { a ->
                        AnnotationRow(
                            title = vm.chapterTitleOf(a),
                            body = a.quote.ifBlank { a.note },
                            accent = MaterialTheme.colorScheme.primary,
                            icon = true,
                            onClick = { if (a.locator.isNotBlank()) vm.goToLocator(a.locator); onDismiss() },
                            onDelete = { vm.deleteAnnotation(a) },
                        )
                    }
                }
                else -> {
                    if (highlights.isEmpty()) item { Empty("Selecione um trecho e toque em Destacar ou Nota.") }
                    items(highlights, key = { it.id }) { a ->
                        AnnotationRow(
                            title = vm.chapterTitleOf(a),
                            body = a.quote,
                            note = a.note,
                            accent = HighlightColors[a.color] ?: HighlightColors.getValue("yellow"),
                            onClick = { vm.goToLocator(a.locator); onDismiss() },
                            onEdit = { onEdit(a) },
                            onDelete = { vm.deleteAnnotation(a) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Empty(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
}

@Composable
private fun AnnotationRow(
    title: String,
    body: String,
    accent: Color,
    note: String = "",
    icon: Boolean = false,
    onClick: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        if (icon) Icon(Icons.Filled.Bookmark, null, tint = accent, modifier = Modifier.padding(top = 2.dp))
        else Box(Modifier.width(4.dp).height(48.dp).clip(RoundedCornerShape(2.dp)).background(accent))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (body.isNotBlank()) Text("“$body”", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
        if (onEdit != null) IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "Editar") }
        IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Excluir") }
    }
}

// ------------------------------------------------------------------ Busca

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchSheet(vm: BookReaderViewModel, onDismiss: () -> Unit) {
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Buscar palavra ou frase no livro") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = ""; vm.clearSearch() }) { Icon(Icons.Outlined.Close, "Limpar") }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search(query) }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
        )
        val list = results
        Text(
            when {
                searching -> "Buscando…"
                list == null -> "Ignora maiúsculas e acentos."
                list.isEmpty() -> "Nada encontrado."
                list.size >= 300 -> "300+ resultados (mostrando os primeiros)"
                else -> "${list.size} resultado(s)"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(bottom = 16.dp)) {
            items(list.orEmpty()) { hit ->
                Column(
                    Modifier.fillMaxWidth().clickable { vm.openSearchHit(hit); onDismiss() }.padding(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text(vm.chapterTitle(hit.chapter), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                    val s = hit.snippet
                    val a = hit.matchStart.coerceIn(0, s.length)
                    val b = (a + hit.matchLength).coerceIn(a, s.length)
                    Text(
                        buildAnnotatedString {
                            append(s.substring(0, a))
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, background = Color(0x66FF9500))) { append(s.substring(a, b)) }
                            append(s.substring(b))
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }
    }
}

// ------------------------------------------------------------------ Notas e destaques

@Composable
fun NoteDialog(title: String, quote: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text("“${quote.take(280)}”", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, maxLines = 5, overflow = TextOverflow.Ellipsis)
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), minLines = 3)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HighlightSheet(vm: BookReaderViewModel, annotation: AnnotationEntity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var note by remember(annotation.id) { mutableStateOf(annotation.note) }
    val sel = remember(annotation.id) {
        com.app.leitor.data.reader.epub.BookLocator.decode(annotation.locator)?.let { Selection(annotation.quote, it.chapter, it.offset, it.end) }
    }
    ModalBottomSheet(onDismissRequest = { if (note != annotation.note) vm.updateAnnotation(annotation, note = note); onDismiss() }) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("“${annotation.quote.take(400)}”", style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic, maxLines = 6, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HighlightColors.forEach { (key, color) ->
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(color)
                            .border(if (annotation.color == key) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable { vm.updateAnnotation(annotation, note = note, color = key) },
                    )
                }
            }
            OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Nota") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.updateAnnotation(annotation, note = note); onDismiss() }) { Text("Salvar") }
                if (sel != null) {
                    OutlinedButton(onClick = { vm.startLookup(sel, LookupMode.DEFINE); onDismiss() }) { Text("Significado") }
                    OutlinedButton(onClick = { vm.startLookup(sel, LookupMode.TRANSLATE); onDismiss() }) { Text("Traduzir") }
                }
                IconButton(onClick = { copy(context, annotation.quote) }) { Icon(Icons.Outlined.ContentCopy, "Copiar") }
                IconButton(onClick = { vm.deleteAnnotation(annotation); onDismiss() }) { Icon(Icons.Outlined.Delete, "Excluir destaque") }
            }
        }
    }
}

// ------------------------------------------------------------------ Dicionário e tradução

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LookupSheet(vm: BookReaderViewModel, state: LookupState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text = state.selection.text
    ModalBottomSheet(onDismissRequest = onDismiss, scrimColor = Color.Black.copy(alpha = 0.2f)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(state.mode == LookupMode.DEFINE, onClick = { vm.setLookupMode(LookupMode.DEFINE) }, label = { Text("Significado") })
                FilterChip(state.mode == LookupMode.TRANSLATE, onClick = { vm.setLookupMode(LookupMode.TRANSLATE) }, label = { Text("Tradução") })
            }
            if (state.mode == LookupMode.TRANSLATE) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LookupRepository.LANGUAGES.forEach { (code, name) ->
                        FilterChip(state.target == code, onClick = { vm.setLookupTarget(code) }, label = { Text(name) })
                    }
                }
            }

            when (val r = state.result) {
                null -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Consultando o Google…", modifier = Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LookupResult.Offline -> Notice(Icons.Outlined.CloudOff, "Sem conexão. Significado e tradução funcionam apenas online.")
                LookupResult.RateLimited -> Notice(Icons.Outlined.CloudOff, "O Google limitou as consultas por agora. Aguarde um pouco ou abra no navegador.")
                is LookupResult.Failed -> Notice(Icons.Outlined.CloudOff, r.message)
                is LookupResult.Success -> SuccessContent(state, r)
            }

            if (state.result != null && state.result !is LookupResult.Success) {
                TextButton(onClick = vm::retryLookup) { Text("Tentar de novo") }
            }

            HorizontalDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (state.result is LookupResult.Success) {
                    Button(onClick = vm::saveLookupAsNote, enabled = !state.saved) { Text(if (state.saved) "Salvo como nota" else "Salvar como nota") }
                }
                OutlinedButton(onClick = { openUrl(context, LookupRepository.googleSearchUrl(text)) }) {
                    Icon(Icons.Outlined.OpenInBrowser, null, Modifier.size(18.dp)); Text(" Google")
                }
                OutlinedButton(onClick = { openUrl(context, LookupRepository.googleTranslateUrl(text, state.target)) }) {
                    Icon(Icons.Outlined.Translate, null, Modifier.size(18.dp)); Text(" Google Tradutor")
                }
                IconButton(onClick = { copy(context, text) }) { Icon(Icons.Outlined.ContentCopy, "Copiar trecho") }
            }
        }
    }
}

@Composable
private fun Notice(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun SuccessContent(state: LookupState, r: LookupResult.Success) {
    val sameLang = r.sourceLang.isNotBlank() && r.sourceLang.substringBefore('-') == r.targetLang.substringBefore('-')
    if (state.mode == LookupMode.DEFINE) {
        if (r.definitions.isEmpty() && r.dictionary.isEmpty()) {
            Notice(Icons.Outlined.Search, "Sem definição direta para este trecho. Use “Google” para pesquisar o significado.")
            if (!sameLang && r.translation.isNotBlank()) Text("Tradução: ${r.translation}", style = MaterialTheme.typography.bodyLarge)
        }
        r.definitions.groupBy { it.partOfSpeech }.forEach { (pos, defs) ->
            if (pos.isNotBlank()) Text(pos, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            defs.forEachIndexed { i, d ->
                Column(Modifier.padding(start = 4.dp)) {
                    Text("${i + 1}. ${d.gloss}", style = MaterialTheme.typography.bodyLarge)
                    d.example?.let { Text("“$it”", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        if (r.dictionary.isNotEmpty() && !sameLang) {
            Text("Em ${LookupRepository.LANGUAGES[r.targetLang] ?: r.targetLang}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            r.dictionary.forEach { g -> Text("${g.partOfSpeech}: ${g.terms.joinToString(", ")}", style = MaterialTheme.typography.bodyMedium) }
        }
    } else {
        if (sameLang) {
            Notice(Icons.Outlined.Translate, "O trecho já está em ${LookupRepository.LANGUAGES[r.targetLang] ?: r.targetLang}. Escolha outro idioma acima.")
        } else {
            Text(
                "${LookupRepository.LANGUAGES[r.sourceLang] ?: r.sourceLang.uppercase()} → ${LookupRepository.LANGUAGES[r.targetLang] ?: r.targetLang}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(r.translation, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
