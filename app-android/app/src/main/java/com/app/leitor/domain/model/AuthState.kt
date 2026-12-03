package com.app.leitor.domain.model

sealed interface AuthState {
    /** Ainda lendo a sessão salva (mostra Splash). */
    data object Loading : AuthState

    data object Unauthenticated : AuthState

    /** [offline] = sessão salva válida, mas o refresh do token falhou por falta de rede. */
    /** [mustChangePassword] = senha temporária (flag `must_change_password` no perfil), igual ao app Web. */
    data class Authenticated(
        val userId: String,
        val email: String?,
        val offline: Boolean = false,
        val mustChangePassword: Boolean = false,
    ) : AuthState
}
