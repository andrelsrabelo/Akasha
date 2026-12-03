package com.app.leitor.ui.screens.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.repository.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val loading: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val auth: AuthRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    fun onEmail(v: String) = _state.update { it.copy(email = v, error = null) }
    fun onPassword(v: String) = _state.update { it.copy(password = v, error = null) }

    fun submit() {
        val s = _state.value
        if (s.loading) return
        if (s.email.isBlank() || s.password.isBlank()) {
            _state.update { it.copy(error = "Informe e-mail e senha.") }
            return
        }
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            // Sucesso: sessionStatus muda e o AppRoot troca para Main sozinho.
            auth.signIn(s.email, s.password).onFailure { e ->
                _state.update { it.copy(loading = false, error = friendly(e)) }
            }.onSuccess {
                _state.update { it.copy(loading = false, password = "") }
            }
        }
    }

    // Nunca expõe JSON/stacktrace cru na UI.
    private fun friendly(e: Throwable): String {
        val msg = e.message.orEmpty().lowercase()
        return when {
            e is IOException || "unable to resolve" in msg || "timeout" in msg || "connect" in msg ->
                "Sem conexão. Conecte-se à internet para entrar."
            "invalid" in msg || "credentials" in msg -> "E-mail ou senha incorretos."
            else -> "Não foi possível entrar. Tente novamente."
        }
    }
}
