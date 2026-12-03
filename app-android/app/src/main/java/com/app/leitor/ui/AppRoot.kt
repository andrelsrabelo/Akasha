package com.app.leitor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.app.leitor.ui.screens.splash.OpeningSplash
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.leitor.ui.navigation.MainScreen
import com.app.leitor.ui.screens.folders.FolderSetupScreen
import com.app.leitor.ui.screens.login.LoginScreen
import com.app.leitor.ui.screens.module.ModuleSelectScreen
import com.app.leitor.ui.screens.splash.SplashScreen

/**
 * Raiz do app. Escolhe a tela pelo estado de hidratação (sessão + DataStore + perfil):
 * Splash -> Login (sem sessão) -> Escolha do módulo (HQs ou Livros) -> Pasta do módulo (se faltar) -> Main.
 * Derivado de estado: não há navegação imperativa que possa "resetar" para o onboarding.
 */
@Composable
fun AppRoot(viewModel: AppViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Abertura animada (marca) uma vez por inicialização; depois segue o fluxo normal
    // (se ainda hidratando, aparece a tela de carregamento).
    var introDone by rememberSaveable { mutableStateOf(false) }
    if (!introDone) {
        OpeningSplash(onFinished = { introDone = true })
        return
    }
    when (val s = state) {
        RootState.Hydrating -> SplashScreen()
        RootState.SignedOut -> LoginScreen()
        is RootState.MustChangePassword -> com.app.leitor.ui.screens.login.ChangePasswordScreen(email = s.email)
        is RootState.ChooseModule -> ModuleSelectScreen(
            email = s.email,
            comicsConfigured = s.comicsConfigured,
            booksConfigured = s.booksConfigured,
            onSelect = viewModel::chooseModule,
            onSignOut = viewModel::signOut,
        )
        is RootState.NeedsOnboarding -> FolderSetupScreen(
            onboarding = true,
            kind = s.module,
            onDone = viewModel::finishOnboarding,
            onChangeModule = viewModel::backToModules,
        )
        // key(module): trocar HQs <-> Livros recria a navegação do zero (nada do outro módulo fica na pilha).
        is RootState.SignedIn -> key(s.module) {
            MainScreen(
                email = s.email,
                offline = s.offline,
                module = s.module,
                onSignOut = viewModel::signOut,
            )
        }
    }
}
