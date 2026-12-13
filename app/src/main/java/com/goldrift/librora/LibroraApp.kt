package com.goldrift.librora

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.rememberNavController
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.core.design.ThemeScheme
import com.goldrift.librora.core.design.resolveThemeScheme
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import com.goldrift.librora.ui.LibroraNavHost
import com.goldrift.librora.ui.downloads.DownloadsViewModel
import com.goldrift.librora.ui.library.LibraryViewModel
import com.goldrift.librora.ui.onboarding.OnboardingScreen
import com.goldrift.librora.ui.search.SearchViewModel
import com.goldrift.librora.ui.settings.SettingsViewModel
import kotlinx.coroutines.launch

@Composable
fun LibroraApp(settings: LibroraSettings) {
    val einkEnabled by settings.einkEnabled.collectAsState(initial = null)
    val settingsSnapshot by settings.snapshot.collectAsState(initial = null)
    val noticeAccepted by settings.legalNoticeAccepted.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val navController = rememberNavController()
    // The activity is the ViewModel owner, so the Hilt factory it installs resolves the ViewModel.
    val searchViewModel: SearchViewModel = viewModel()
    val downloadsViewModel: DownloadsViewModel = viewModel()
    val libraryViewModel: LibraryViewModel = viewModel()
    val settingsViewModel: SettingsViewModel = viewModel()

    val enabled = einkEnabled ?: false
    val snapshot = settingsSnapshot ?: LibroraSettingsSnapshot()
    val scheme = resolveThemeScheme(snapshot.appearanceMode, isSystemInDarkTheme(), enabled)

    LibroraTheme(eink = enabled, darkTheme = scheme == ThemeScheme.DARK, dynamicColor = snapshot.dynamicColor) {
        when {
            einkEnabled == null || noticeAccepted == null -> {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
            }

            noticeAccepted == false -> {
                OnboardingScreen(
                    einkEnabled = enabled,
                    onEinkChange = { newValue -> scope.launch { settings.setEinkEnabled(newValue) } },
                    onAccept = { scope.launch { settings.acceptLegalNotice() } },
                )
            }

            else -> {
                LibroraNavHost(
                    navController = navController,
                    searchViewModel = searchViewModel,
                    downloadsViewModel = downloadsViewModel,
                    libraryViewModel = libraryViewModel,
                    settingsViewModel = settingsViewModel,
                    einkEnabled = enabled,
                )
            }
        }
    }
}
