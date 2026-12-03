package com.app.leitor.ui.screens.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

data class ChangePasswordUi(
    val password: String = "",
    val confirm: String = "",
    val loading: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ChangePasswordViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    private val _state = MutableStateFlow(ChangePasswordUi())
    val state: StateFlow<ChangePasswordUi> = _state.asStateFlow()

    fun onPassword(v: String) = _state.update { it.copy(password = v, error = null) }
    fun onConfirm(v: String) = _state.update { it.copy(confirm = v, error = null) }

    fun submit() {
        val s = _state.value
        if (s.loading) return
        val error = when {
            s.password.length < MIN_LENGTH -> "A nova senha precisa ter pelo menos $MIN_LENGTH caracteres."
            s.password != s.confirm -> "As senhas não conferem."
            else -> null
        }
        if (error != null) { _state.update { it.copy(error = error) }; return }
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            // Sucesso: a sessão é atualizada sem a flag e o AppRoot segue para o app sozinho.
            auth.changeTemporaryPassword(s.password).onFailure { e ->
                _state.update { it.copy(loading = false, error = friendly(e)) }
            }.onSuccess {
                _state.update { ChangePasswordUi() }
            }
        }
    }

    fun signOut() = viewModelScope.launch { auth.signOut() }

    private fun friendly(e: Throwable): String {
        val msg = e.message.orEmpty().lowercase()
        return when {
            e is IOException || "unable to resolve" in msg || "timeout" in msg || "connect" in msg ->
                "Sem conexão. Conecte-se à internet para trocar a senha."
            "same" in msg || "different" in msg -> "Escolha uma senha diferente da temporária."
            "weak" in msg || "short" in msg -> "Senha fraca. Use uma senha mais longa."
            else -> "Não foi possível trocar a senha. Tente novamente."
        }
    }

    private companion object {
        const val MIN_LENGTH = 6
    }
}

/** Troca obrigatória da senha temporária no primeiro acesso (paridade com o app Web). */
@Composable
fun ChangePasswordScreen(email: String?, viewModel: ChangePasswordViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Crie sua nova senha", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            (email?.let { "$it · " }.orEmpty()) + "Você entrou com uma senha temporária. Defina uma senha sua para continuar.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
        )
        OutlinedTextField(
            value = ui.password,
            onValueChange = viewModel::onPassword,
            label = { Text("Nova senha") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = ui.confirm,
            onValueChange = viewModel::onConfirm,
            label = { Text("Repita a nova senha") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
        ui.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
        }
        Button(
            onClick = viewModel::submit,
            enabled = !ui.loading,
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).height(50.dp),
        ) {
            if (ui.loading) CircularProgressIndicator(Modifier.height(20.dp), strokeWidth = 2.dp)
            else Text("Salvar e continuar")
        }
        TextButton(onClick = { viewModel.signOut() }, modifier = Modifier.padding(top = 8.dp)) { Text("Sair") }
    }
}
