package com.app.leitor.ui.navigation

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.app.leitor.ui.screens.collection.CollectionScreen
import com.app.leitor.ui.screens.explore.ExploreScreen
import com.app.leitor.ui.screens.home.HomeScreen
import com.app.leitor.ui.screens.downloads.DownloadsScreen
import com.app.leitor.ui.screens.profile.ProfileScreen
import com.app.leitor.ui.screens.reader.ReaderScreen
import com.app.leitor.ui.screens.reader.ReaderTabScreen
import android.net.Uri
import com.app.leitor.ui.screens.folders.FolderSetupScreen
import com.app.leitor.ui.screens.series.SeriesDetailScreen
import com.app.leitor.ui.screens.series.SeriesScreen
import androidx.navigation.NavType
import androidx.navigation.navArgument

enum class MainTab(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Início", Icons.Outlined.Home),
    BookSeries("book_series", "Séries", Icons.Outlined.CollectionsBookmark),
    Series("series", "Séries", Icons.Outlined.CollectionsBookmark),
    Explore("explore", "Explorar", Icons.Outlined.Explore),
    Collection("collection", "Coleção", Icons.Outlined.MenuBook),
    Reader("reader", "Leitor", Icons.Outlined.AutoStories),
}

/** Abas da barra: Livros = Início · Séries · Livros · Explorar · Coleção; HQs = Início · Séries · Explorar · Coleção · Leitor. */
private fun tabsFor(isBooks: Boolean): List<MainTab> =
    if (isBooks) listOf(MainTab.Home, MainTab.BookSeries, MainTab.Series, MainTab.Explore, MainTab.Collection)
    else listOf(MainTab.Home, MainTab.Series, MainTab.Explore, MainTab.Collection, MainTab.Reader)

private fun isStacked(route: String?) =
    route != null && (route.contains("/") || route == ROUTE_FOLDERS || route == ROUTE_PROFILE || route == ROUTE_DOWNLOADS || route == ROUTE_CALENDAR)

private const val EXIT_WINDOW_MS = 2_000L
private const val ROUTE_FOLDERS = "folders"
private const val ROUTE_PROFILE = "profile"
private const val ROUTE_DOWNLOADS = "downloads"
private const val ROUTE_READ = "read"
private const val ROUTE_CALENDAR = "calendar"

@Composable
fun MainScreen(email: String?, offline: Boolean, module: String, onSignOut: () -> Unit) {
    val isBooks = module == com.app.leitor.data.local.datastore.FolderKind.BOOKS
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val context = LocalContext.current

    // Só na raiz (aba Início, sem tela empilhada): duplo toque em "voltar" minimiza o app.
    // Fora da raiz o gesto é tratado pelo NavHost: fecha modal/tela -> volta aba -> Início.
    val atRoot = destination?.route == MainTab.Home.route
    var lastBackAt by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = atRoot) {
        val now = System.currentTimeMillis()
        if (now - lastBackAt < EXIT_WINDOW_MS) {
            (context as? Activity)?.moveTaskToBack(true)
        } else {
            lastBackAt = now
            Toast.makeText(context, "Toque novamente para minimizar", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        bottomBar = {
            // No leitor a barra some (tela cheia imersiva).
            if (destination?.route?.startsWith("$ROUTE_READ/") != true) NavigationBar {
                tabsFor(isBooks).forEach { tab ->
                    NavigationBarItem(
                        selected = destination?.hierarchy?.any {
                            it.route == tab.route || it.route?.startsWith(tab.route + "/") == true
                        } == true,
                        onClick = {
                            navController.navigate(tab.route) {
                                // Preserva o estado (scroll, filtros, backstack) de cada aba.
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(if (isBooks && tab == MainTab.Series) "Livros" else tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = MainTab.Home.route,
            modifier = Modifier.padding(padding),
            // Abas: fade; telas empilhadas (detalhes/leitor/pastas): deslize curto + fade.
            enterTransition = {
                if (isStacked(targetState.destination.route)) slideInHorizontally(tween(260)) { it / 6 } + fadeIn(tween(260))
                else fadeIn(tween(200))
            },
            exitTransition = {
                if (isStacked(targetState.destination.route)) fadeOut(tween(160)) else fadeOut(tween(160))
            },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = {
                if (isStacked(initialState.destination.route)) slideOutHorizontally(tween(240)) { it / 6 } + fadeOut(tween(200))
                else fadeOut(tween(160))
            },
        ) {
            composable(MainTab.Home.route) {
                HomeScreen(
                    email = email,
                    offline = offline,
                    onSignOut = onSignOut,
                    onConfigureFolders = { navController.navigate(ROUTE_FOLDERS) },
                    onOpenEdition = { navController.navigate("$ROUTE_READ/${Uri.encode(it)}") },
                    onOpenSeries = { navController.navigate("${MainTab.Series.route}/$it") },
                    onOpenHistory = {
                        navController.navigate(MainTab.Reader.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onOpenPublisher = { navController.navigate("${MainTab.Explore.route}/${Uri.encode(it)}") },
                    onOpenProfile = { navController.navigate(ROUTE_PROFILE) },
                    onOpenDownloads = { navController.navigate(ROUTE_DOWNLOADS) },
                    onOpenCalendar = { navController.navigate(ROUTE_CALENDAR) },
                )
            }
            composable(MainTab.BookSeries.route) {
                com.app.leitor.ui.screens.books.BookSeriesScreen(
                    onOpenSaga = { navController.navigate("saga/${Uri.encode(it)}") },
                )
            }
            composable(
                route = "saga/{key}",
                arguments = listOf(navArgument("key") { type = NavType.StringType }),
            ) {
                com.app.leitor.ui.screens.books.BookSagaScreen(
                    onBack = { navController.popBackStack() },
                    onOpenSeries = { navController.navigate("${MainTab.Series.route}/${Uri.encode(it)}") },
                    onOpenEdition = { navController.navigate("$ROUTE_READ/${Uri.encode(it)}") },
                )
            }
            composable(MainTab.Series.route) {
                SeriesScreen(
                    onOpenSeries = { navController.navigate("${MainTab.Series.route}/$it") },
                    onConfigureFolders = { navController.navigate(ROUTE_FOLDERS) },
                )
            }
            composable(
                route = "${MainTab.Series.route}/{slug}",
                arguments = listOf(navArgument("slug") { type = NavType.StringType }),
            ) {
                SeriesDetailScreen(
                    onBack = { navController.popBackStack() },
                    onOpenEdition = { navController.navigate("$ROUTE_READ/${Uri.encode(it)}") },
                )
            }
            composable(
                route = "$ROUTE_READ/{fileId}",
                arguments = listOf(navArgument("fileId") { type = NavType.StringType }),
            ) { ReaderScreen(onBack = { navController.popBackStack() }) }
            composable(ROUTE_PROFILE) {
                ProfileScreen(
                    email = email,
                    offline = offline,
                    onBack = { navController.popBackStack() },
                    onConfigureFolders = { navController.navigate(ROUTE_FOLDERS) },
                    onOpenDownloads = { navController.navigate(ROUTE_DOWNLOADS) },
                    onOpenCalendar = { navController.navigate(ROUTE_CALENDAR) },
                    onSignOut = onSignOut,
                )
            }
            composable(ROUTE_CALENDAR) {
                com.app.leitor.ui.screens.calendar.ReadingCalendarScreen(
                    onBack = { navController.popBackStack() },
                    onOpenEdition = { navController.navigate("$ROUTE_READ/${Uri.encode(it)}") },
                )
            }
            composable(ROUTE_DOWNLOADS) {
                DownloadsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenEdition = { navController.navigate("$ROUTE_READ/${Uri.encode(it)}") },
                    onOpenPreferences = { navController.navigate(ROUTE_PROFILE) { launchSingleTop = true } },
                )
            }
            composable(ROUTE_FOLDERS) {
                FolderSetupScreen(onboarding = false, kind = module, onDone = { navController.popBackStack() })
            }
            composable(MainTab.Explore.route) {
                ExploreScreen(onOpenSeries = { navController.navigate("${MainTab.Series.route}/$it") })
            }
            composable(
                route = "${MainTab.Explore.route}/{publisher}",
                arguments = listOf(navArgument("publisher") { type = NavType.StringType }),
            ) {
                ExploreScreen(
                    onOpenSeries = { navController.navigate("${MainTab.Series.route}/$it") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(MainTab.Collection.route) {
                CollectionScreen(onOpenSeries = { navController.navigate("${MainTab.Series.route}/$it") })
            }
            composable(MainTab.Reader.route) {
                ReaderTabScreen(onOpen = { navController.navigate("$ROUTE_READ/${Uri.encode(it)}") })
            }
        }
    }
}
