package com.app.leitor.ui.screens.folders

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.datastore.AppSettings
import com.app.leitor.data.local.datastore.FolderConfig
import com.app.leitor.data.local.datastore.SourceType
import com.app.leitor.data.local.storage.LocalFolderSource
import com.app.leitor.data.remote.drive.DriveApi
import com.app.leitor.data.repository.SettingsRepository
import com.app.leitor.data.sync.LibrarySyncManager
import com.app.leitor.domain.model.LibraryAccessException
import com.app.leitor.domain.model.extractDriveFolderId
import com.app.leitor.workers.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FolderSetupUi(
    val settings: AppSettings? = null,
    /** Tipo (comics/books) cujo campo de link do Drive está aberto. */
    val driveEditing: String? = null,
    val driveInput: String = "",
    val busyKind: String? = null,
    val error: String? = null,
)

@HiltViewModel
class FolderSetupViewModel @Inject constructor(
    private val prefs: AppPreferences,
    private val drive: DriveApi,
    private val local: LocalFolderSource,
    private val settingsRepo: SettingsRepository,
    private val library: LibrarySyncManager,
    private val scheduler: SyncScheduler,
) : ViewModel() {

    private val transient = MutableStateFlow(FolderSetupUi())

    val state: StateFlow<FolderSetupUi> = combine(prefs.settings, transient) { s, t -> t.copy(settings = s) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FolderSetupUi())

    fun openDrive(kind: String) = transient.update { it.copy(driveEditing = kind, driveInput = "", error = null) }
    fun closeDrive() = transient.update { it.copy(driveEditing = null, error = null) }
    fun onDriveInput(v: String) = transient.update { it.copy(driveInput = v, error = null) }

    fun saveDrive(kind: String) {
        val input = transient.value.driveInput
        val id = extractDriveFolderId(input)
        if (id == null) {
            transient.update { it.copy(error = "Link da pasta inválido. Cole o link de compartilhamento do Drive.") }
            return
        }
        transient.update { it.copy(busyKind = kind, error = null) }
        viewModelScope.launch {
            try {
                drive.validateFolder(id)
                applyFolder(kind, FolderConfig(SourceType.GDRIVE, gdriveFolderUrl = input.trim(), gdriveRootFolderId = id))
                transient.update { it.copy(busyKind = null, driveEditing = null) }
            } catch (e: LibraryAccessException) {
                transient.update { it.copy(busyKind = null, error = e.message) }
            } catch (e: Exception) {
                transient.update { it.copy(busyKind = null, error = "Não foi possível validar a pasta.") }
            }
        }
    }

    fun saveLocal(kind: String, uri: Uri?) {
        if (uri == null) return
        local.persistPermission(uri)
        viewModelScope.launch {
            applyFolder(kind, FolderConfig(SourceType.LOCAL, localDirectoryUri = uri.toString()))
            transient.update { it.copy(driveEditing = null, error = null) }
        }
    }

    fun clear(kind: String) {
        viewModelScope.launch {
            library.resetKind(kind)
            prefs.saveFolder(kind, null)
            scheduler.syncNow() // envia a mudança ao Supabase
        }
    }

    private suspend fun applyFolder(kind: String, config: FolderConfig) {
        val old = prefs.settings.first().folder(kind)
        // Origem diferente => descarta o cache daquela biblioteca; mesma origem => preserva tudo.
        if (old?.identity != config.identity) library.resetKind(kind)
        prefs.saveFolder(kind, config)
        runCatching { settingsRepo.pushIfDirty() } // melhor esforço; se offline, o SyncWorker reenvia
        scheduler.syncNow()
    }
}
