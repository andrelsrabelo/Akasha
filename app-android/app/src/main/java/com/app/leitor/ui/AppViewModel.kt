package com.app.leitor.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.repository.AuthRepository
import com.app.leitor.data.repository.SettingsRepository
import com.app.leitor.domain.model.AuthState
import com.app.leitor.workers.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

sealed interface RootState {
    /** Lendo sessão + DataStore (+ perfil no Supabase se necessário). Mostra Splash. */
    data object Hydrating : RootState
    data object SignedOut : RootState
    /** Logado com senha temporária: precisa trocar antes de usar o app (paridade com o Web). */
    data class MustChangePassword(val email: String?) : RootState
    /** Logado e ainda sem módulo escolhido (HQs ou Livros). Decidido sem rede. */
    data class ChooseModule(val email: String?, val comicsConfigured: Boolean, val booksConfigured: Boolean) : RootState
    /** Logado, módulo escolhido, mas sem pasta dele (nem local, nem no Supabase). */
    data class NeedsOnboarding(val module: String) : RootState
    data class SignedIn(val email: String?, val offline: Boolean, val module: String) : RootState
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AppViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val prefs: AppPreferences,
    private val settingsRepo: SettingsRepository,
    private val scheduler: SyncScheduler,
) : ViewModel() {

    /** Mantém a configuração de pasta aberta até "Continuar". */
    private val holdOnboarding = MutableStateFlow(false)

    /** Módulos cuja pasta já foi procurada no Supabase nesta sessão (evita repetir a consulta). */
    private val remoteChecked = mutableSetOf<String>()

    private val base: Flow<RootState> = auth.state.flatMapLatest { a ->
        // Senha temporária: troca obrigatória antes de usar o app. Sem rede não dá para trocar,
        // então segue offline e pede na próxima abertura online.
        if (a is AuthState.Authenticated && a.mustChangePassword && !a.offline) {
            return@flatMapLatest flowOf(RootState.MustChangePassword(a.email))
        }
        when (a) {
            AuthState.Loading -> flowOf(RootState.Hydrating)
            AuthState.Unauthenticated -> flowOf(RootState.SignedOut)
            is AuthState.Authenticated -> prefs.settings.transformLatest { s ->
                val module = s.activeModule
                when {
                    // 1) Escolha do módulo logo após o login (sem rede).
                    module == null -> emit(
                        RootState.ChooseModule(
                            a.email,
                            s.comicsFolder?.isConfigured == true,
                            s.booksFolder?.isConfigured == true,
                        ),
                    )
                    // 2) Pasta do módulo salva localmente: rota decidida sem rede.
                    s.folder(module)?.isConfigured == true -> {
                        if (s.settingsDirty) scheduler.syncNow()
                        scheduler.syncReadingNow() // pull incremental + pendências ao abrir
                        emit(RootState.SignedIn(a.email, a.offline, module))
                    }
                    // 3) Aparelho novo/dados limpos: consulta o perfil no Supabase antes de pedir a pasta.
                    module !in remoteChecked -> {
                        emit(RootState.Hydrating)
                        remoteChecked += module
                        val remote = withTimeoutOrNull(6_000) { settingsRepo.pullRemoteFolders() }
                        val hasIt = remote != null && (if (module == com.app.leitor.data.local.datastore.FolderKind.BOOKS) remote.books else remote.comics)?.isConfigured == true
                        if (remote != null) prefs.applyRemote(remote.comics, remote.books) // nova emissão reavalia
                        if (hasIt) {
                            scheduler.syncNow()
                        } else {
                            holdOnboarding.value = true
                            emit(RootState.NeedsOnboarding(module))
                        }
                    }
                    else -> {
                        holdOnboarding.value = true
                        emit(RootState.NeedsOnboarding(module))
                    }
                }
            }
        }
    }

    val state: StateFlow<RootState> = combine(base, holdOnboarding) { s, hold ->
        if (s is RootState.SignedIn && hold) RootState.NeedsOnboarding(s.module) else s
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RootState.Hydrating)

    fun chooseModule(kind: String) {
        viewModelScope.launch { prefs.setActiveModule(kind) }
    }

    fun finishOnboarding() {
        holdOnboarding.value = false
    }

    /** Volta para a escolha de módulo (sem sair da conta). */
    fun backToModules() {
        holdOnboarding.value = false
        viewModelScope.launch { prefs.setActiveModule(null) }
    }

    fun signOut() {
        viewModelScope.launch {
            prefs.setActiveModule(null) // no próximo login a pessoa escolhe de novo
            remoteChecked.clear()
            auth.signOut()
        }
    }
}
