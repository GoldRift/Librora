package com.goldrift.librora.ui

import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.goldrift.librora.core.design.libroraNavTransitions
import com.goldrift.librora.ui.search.SearchRoute
import com.goldrift.librora.ui.search.SearchViewModel
import com.goldrift.librora.ui.settings.SettingsScreen

private object LibroraRoutes {
    const val Home = "home"
    const val Settings = "settings"
}

@Composable
fun LibroraNavHost(
    navController: NavHostController,
    searchViewModel: SearchViewModel,
    einkEnabled: Boolean,
    onEinkChange: (Boolean) -> Unit,
) {
    val transitions = libroraNavTransitions(einkEnabled, MaterialTheme.motionScheme)

    NavHost(
        navController = navController,
        startDestination = LibroraRoutes.Home,
        enterTransition = { transitions.enter },
        exitTransition = { transitions.exit },
        popEnterTransition = { transitions.popEnter },
        popExitTransition = { transitions.popExit },
    ) {
        composable(LibroraRoutes.Home) {
            SearchRoute(
                viewModel = searchViewModel,
                onOpenSettings = {
                    navController.navigate(LibroraRoutes.Settings) { launchSingleTop = true }
                },
            )
        }
        composable(LibroraRoutes.Settings) {
            SettingsScreen(
                einkEnabled = einkEnabled,
                onEinkChange = onEinkChange,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
