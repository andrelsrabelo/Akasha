package com.app.leitor.data.repository

import com.app.leitor.domain.model.AuthState
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val supabase: SupabaseClient,
) {
    /**
     * Estado de autenticação derivado do session manager do supabase-kt.
     * Sessão salva + falha de refresh (sem rede) => continua autenticado em modo offline.
     */
    val state: Flow<AuthState> = supabase.auth.sessionStatus.map { status ->
        when (status) {
            is SessionStatus.Initializing -> AuthState.Loading
            is SessionStatus.Authenticated -> status.session.toState(offline = false)
            is SessionStatus.RefreshFailure -> {
                val saved = supabase.auth.currentSessionOrNull()
                if (saved != null) saved.toState(offline = true) else AuthState.Unauthenticated
            }
            is SessionStatus.NotAuthenticated -> AuthState.Unauthenticated
        }
    }

    suspend fun signIn(email: String, password: String): Result<Unit> = runCatching {
        supabase.auth.signInWith(Email) {
            this.email = email.trim()
            this.password = password
        }
    }

    suspend fun signOut() {
        runCatching { supabase.auth.signOut() }
            // Sem rede o signOut remoto falha; limpa a sessão local mesmo assim.
            .onFailure { runCatching { supabase.auth.clearSession() } }
    }

    /** Troca a senha temporária e limpa a flag `must_change_password` (mesmo fluxo do app Web). */
    suspend fun changeTemporaryPassword(newPassword: String): Result<Unit> = runCatching {
        supabase.auth.updateUser {
            password = newPassword
            data = buildJsonObject { put("must_change_password", false) }
        }
        Unit
    }

    private fun io.github.jan.supabase.auth.user.UserSession.toState(offline: Boolean): AuthState.Authenticated {
        val flag = user?.userMetadata?.get("must_change_password") as? JsonPrimitive
        val mustChange = flag?.booleanOrNull ?: (flag?.contentOrNull == "true")
        return AuthState.Authenticated(
            userId = user?.id.orEmpty(),
            email = user?.email,
            offline = offline,
            mustChangePassword = mustChange,
        )
    }
}
