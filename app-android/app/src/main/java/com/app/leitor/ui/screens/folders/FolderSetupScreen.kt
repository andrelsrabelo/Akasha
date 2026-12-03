package com.app.leitor.ui.screens.folders

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.leitor.data.local.datastore.FolderConfig
import com.app.leitor.data.local.datastore.FolderKind
import com.app.leitor.data.local.datastore.SourceType

/**
 * Configuração de pastas independentes (HQs & Mangás / Livros), Google Drive ou Pasta Local.
 * [onboarding] = primeira configuração (sem botão voltar); senão é aberta a partir do Início.
 */
@Composable
fun FolderSetupScreen(
    onboarding: Boolean,
    /** Módulo (HQs ou Livros): mostra só a pasta dele. null = as duas. */
    kind: String? = null,
    onDone: () -> Unit,
    /** Onboarding: volta para a escolha de módulo. */
    onChangeModule: (() -> Unit)? = null,
    viewModel: FolderSetupViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val settings = ui.settings
    val anyConfigured = if (kind != null) settings?.folder(kind)?.isConfigured == true else settings?.hasAnyFolder == true
    val isBooks = kind == FolderKind.BOOKS

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!onboarding) {
                    IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
                }
                Text(
                    when {
                        onboarding && isBooks -> "Configure seus Livros"
                        onboarding -> "Configure suas HQs"
                        isBooks -> "Pasta dos Livros"
                        kind != null -> "Pasta das HQs"
                        else -> "Pastas da biblioteca"
                    },
                    style = MaterialTheme.typography.headlineMedium,
                )
            }
            Text(
                when (kind) {
                    FolderKind.BOOKS -> "Escolha a pasta do Google Drive ou do aparelho com seus livros (EPUB, PDF, MOBI, AZW3, FB2, DJVU)."
                    FolderKind.COMICS -> "Escolha a pasta do Google Drive ou do aparelho com suas HQs e mangás (CBZ, ZIP, CBR, PDF)."
                    else -> "Escolha de onde vêm seus arquivos. HQs & Mangás e Livros têm pastas independentes; configure uma ou as duas."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (kind != FolderKind.BOOKS) FolderCard(
                title = "HQs & Mangás",
                kind = FolderKind.COMICS,
                config = settings?.comicsFolder,
                ui = ui,
                viewModel = viewModel,
            )
            if (kind != FolderKind.COMICS) FolderCard(
                title = "Livros",
                kind = FolderKind.BOOKS,
                config = settings?.booksFolder,
                ui = ui,
                viewModel = viewModel,
            )

            if (onboarding) {
                Button(
                    onClick = onDone,
                    enabled = anyConfigured,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Continuar") }
                if (onChangeModule != null) {
                    TextButton(onClick = onChangeModule, modifier = Modifier.fillMaxWidth()) {
                        Text("Voltar para a escolha HQs ou Livros")
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderCard(
    title: String,
    kind: String,
    config: FolderConfig?,
    ui: FolderSetupUi,
    viewModel: FolderSetupViewModel,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        viewModel.saveLocal(kind, uri)
    }
    val busy = ui.busyKind == kind
    val editing = ui.driveEditing == kind

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(
                text = when {
                    config?.isConfigured != true -> "Nenhuma pasta configurada"
                    config.sourceType == SourceType.LOCAL -> "Pasta local selecionada"
                    else -> "Google Drive · ${config.gdriveRootFolderId?.take(12)}…"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (config?.isConfigured == true) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (editing) {
                OutlinedTextField(
                    value = ui.driveInput,
                    onValueChange = viewModel::onDriveInput,
                    label = { Text("Link da pasta do Google Drive") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                ui.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { viewModel.saveDrive(kind) }, enabled = !busy) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Salvar")
                    }
                    TextButton(onClick = viewModel::closeDrive, enabled = !busy) { Text("Cancelar") }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.openDrive(kind) }) { Text("Google Drive") }
                    OutlinedButton(onClick = { picker.launch(null) }) { Text("Pasta local") }
                }
                if (config?.isConfigured == true) {
                    TextButton(onClick = { viewModel.clear(kind) }) { Text("Remover pasta") }
                }
            }
        }
    }
    Spacer(Modifier.height(0.dp))
}
