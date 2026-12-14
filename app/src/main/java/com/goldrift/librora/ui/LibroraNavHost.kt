package com.goldrift.librora.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.NavType
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.libroraNavTransitions
import com.goldrift.librora.ui.downloads.DownloadsRoute
import com.goldrift.librora.ui.downloads.DownloadsViewModel
import com.goldrift.librora.ui.library.LibraryRoute
import com.goldrift.librora.ui.library.LibraryViewModel
import com.goldrift.librora.ui.library.LibraryWorkRoute
import com.goldrift.librora.ui.search.SearchDetailRoute
import com.goldrift.librora.ui.search.SearchRoute
import com.goldrift.librora.ui.search.SearchViewModel
import com.goldrift.librora.ui.settings.SettingsRoute
import com.goldrift.librora.ui.settings.SettingsViewModel
import com.goldrift.librora.ui.sources.SourcesViewModel

internal object LibroraRoutes {
    const val Home = "home"
    const val Downloads = "downloads"
    const val Library = "library"
    const val LibraryWork = "library/work/{workId}"
    const val SearchDetail = "search/detail/{contentKey}"
    const val Settings = "settings"
}

internal data class TopLevelDestination(
    val route: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector,
)

internal val TOP_LEVEL_DESTINATIONS = listOf(
    TopLevelDestination(LibroraRoutes.Home, R.string.nav_search, LibroraIcons.Search),
    TopLevelDestination(LibroraRoutes.Downloads, R.string.downloads_title, LibroraIcons.Download),
    TopLevelDestination(LibroraRoutes.Library, R.string.nav_library, LibroraIcons.LibraryBooks),
)

internal val TOP_LEVEL_ROUTES: List<String> = TOP_LEVEL_DESTINATIONS.map { it.route }

internal fun showBottomBar(route: String?): Boolean = route in TOP_LEVEL_ROUTES

internal fun libraryWorkRoute(workId: String): String = "library/work/$workId"

internal fun searchDetailRoute(contentKey: String): String =
    "search/detail/" + android.net.Uri.encode(contentKey)

@Composable
fun LibroraNavHost(
    navController: NavHostController,
    searchViewModel: SearchViewModel,
    downloadsViewModel: DownloadsViewModel,
    libraryViewModel: LibraryViewModel,
    settingsViewModel: SettingsViewModel,
    sourcesViewModel: SourcesViewModel,
    einkEnabled: Boolean,
) {
    val transitions = libroraNavTransitions(einkEnabled, MaterialTheme.motionScheme)
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // No topBar here: each screen draws its own. Ripple is already disabled
    // globally in e-ink mode by LibroraTheme (LocalRippleConfiguration = null).
    Scaffold(
        bottomBar = {
            if (showBottomBar(currentRoute)) {
                Column {
                    if (einkEnabled) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
                    }
                    NavigationBar(
                        containerColor = if (einkEnabled) {
                            MaterialTheme.colorScheme.background
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        tonalElevation = if (einkEnabled) 0.dp else 3.dp,
                    ) {
                        val itemColors = if (einkEnabled) {
                            NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                                selectedTextColor = MaterialTheme.colorScheme.onBackground,
                                indicatorColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = MaterialTheme.colorScheme.onBackground,
                                unselectedTextColor = MaterialTheme.colorScheme.onBackground,
                            )
                        } else {
                            NavigationBarItemDefaults.colors()
                        }
                        TOP_LEVEL_DESTINATIONS.forEach { destination ->
                            val selected = currentRoute == destination.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(destination.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(destination.icon, contentDescription = null) },
                                label = { Text(text = stringResource(destination.labelRes)) },
                                colors = itemColors,
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = LibroraRoutes.Home,
            enterTransition = { transitions.enter },
            exitTransition = { transitions.exit },
            popEnterTransition = { transitions.popEnter },
            popExitTransition = { transitions.popExit },
            modifier = Modifier.padding(padding),
        ) {
            composable(LibroraRoutes.Home) {
                SearchRoute(
                    viewModel = searchViewModel,
                    onOpenSettings = {
                        navController.navigate(LibroraRoutes.Settings) { launchSingleTop = true }
                    },
                    onResultClick = { navController.navigate(searchDetailRoute(it)) },
                )
            }
            composable(
                route = LibroraRoutes.SearchDetail,
                arguments = listOf(navArgument("contentKey") { type = NavType.StringType }),
            ) { backStackEntry ->
                val contentKey = backStackEntry.arguments?.getString("contentKey").orEmpty()
                SearchDetailRoute(
                    viewModel = searchViewModel,
                    contentKey = contentKey,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(LibroraRoutes.Downloads) {
                DownloadsRoute(
                    viewModel = downloadsViewModel,
                    onOpenSettings = {
                        navController.navigate(LibroraRoutes.Settings) { launchSingleTop = true }
                    },
                )
            }
            composable(LibroraRoutes.Library) {
                LibraryRoute(
                    viewModel = libraryViewModel,
                    onWorkClick = { navController.navigate(libraryWorkRoute(it)) },
                    onOpenSettings = {
                        navController.navigate(LibroraRoutes.Settings) { launchSingleTop = true }
                    },
                )
            }
            composable(
                route = LibroraRoutes.LibraryWork,
                arguments = listOf(navArgument("workId") { type = NavType.StringType }),
            ) { backStackEntry ->
                val workId = backStackEntry.arguments?.getString("workId").orEmpty()
                LibraryWorkRoute(
                    viewModel = libraryViewModel,
                    workId = workId,
                    onBack = { navController.popBackStack() },
                    onViewInDownloads = {
                        navController.navigate(LibroraRoutes.Downloads) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                )
            }
            composable(LibroraRoutes.Settings) {
                SettingsRoute(
                    viewModel = settingsViewModel,
                    sourcesViewModel = sourcesViewModel,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
