package com.goldrift.librora.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.security.TorBoxApiKeyStore
import com.goldrift.librora.data.download.ClearCompletedDownloads
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.settings.AppearanceMode
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import com.goldrift.librora.data.torbox.TorBoxKeyTestResult
import com.goldrift.librora.data.torbox.TorBoxKeyTester
import com.goldrift.librora.domain.search.ClearSearchCache
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SettingsFolderMessage { REFUSED }

data class SettingsUiState(
    val einkEnabled: Boolean = false,
    val einkGrayscaleCovers: Boolean = true,
    val appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val downloadConcurrency: Int = LibroraSettingsSnapshot().downloadConcurrency,
    val downloadWifiOnly: Boolean = false,
    val downloadFolderUri: String? = null,
    val hasTorBoxKey: Boolean = false,
    val folderAccessible: Boolean = false,
    val folderMessage: SettingsFolderMessage? = null,
    val torBoxKeyMessage: String? = null,
    val torBoxKeyTesting: Boolean = false,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: LibroraSettings,
    private val keyStore: TorBoxApiKeyStore,
    private val tester: TorBoxKeyTester,
    private val folder: StorageFolder,
    private val clearCompletedDownloads: ClearCompletedDownloads,
    private val clearSearchCache: ClearSearchCache,
) : ViewModel() {

    private val revision = MutableStateFlow(0)
    private val folderMessageState = MutableStateFlow<SettingsFolderMessage?>(null)
    private val torBoxKeyMessageState = MutableStateFlow<String?>(null)
    private val torBoxKeyTestingState = MutableStateFlow(false)

    val state: StateFlow<SettingsUiState> = combine(
        settings.snapshot,
        keyStore.hasKey,
        combine(revision, folderMessageState, torBoxKeyMessageState, torBoxKeyTestingState) { _, folderMessage, keyMessage, testing ->
            Triple(folderMessage, keyMessage, testing)
        },
    ) { snapshot, hasKey, (folderMessage, keyMessage, testing) ->
        SettingsUiState(
            einkEnabled = snapshot.einkEnabled,
            einkGrayscaleCovers = snapshot.einkGrayscaleCovers,
            appearanceMode = snapshot.appearanceMode,
            dynamicColor = snapshot.dynamicColor,
            downloadConcurrency = snapshot.downloadConcurrency,
            downloadWifiOnly = snapshot.downloadWifiOnly,
            downloadFolderUri = snapshot.downloadFolderUri,
            hasTorBoxKey = hasKey,
            folderAccessible = folder.isAccessible(),
            folderMessage = folderMessage,
            torBoxKeyMessage = keyMessage,
            torBoxKeyTesting = testing,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setEinkEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setEinkEnabled(enabled) }
    }

    fun setEinkGrayscaleCovers(value: Boolean) {
        viewModelScope.launch { settings.setEinkGrayscaleCovers(value) }
    }

    fun setAppearanceMode(mode: AppearanceMode) {
        viewModelScope.launch { settings.setAppearanceMode(mode) }
    }

    fun setDynamicColor(value: Boolean) {
        viewModelScope.launch { settings.setDynamicColor(value) }
    }

    fun setDownloadConcurrency(value: Int) {
        viewModelScope.launch { settings.setDownloadConcurrency(value) }
    }

    fun setDownloadWifiOnly(value: Boolean) {
        viewModelScope.launch { settings.setDownloadWifiOnly(value) }
    }

    fun testAndSaveTorBoxKey(candidate: String) {
        viewModelScope.launch {
            torBoxKeyTestingState.value = true
            try {
                when (val result = tester.test(candidate)) {
                    TorBoxKeyTestResult.Ok -> {
                        keyStore.save(candidate)
                        torBoxKeyMessageState.value = null
                    }

                    is TorBoxKeyTestResult.Refused -> torBoxKeyMessageState.value = result.message
                }
            } finally {
                torBoxKeyTestingState.value = false
            }
        }
    }

    fun clearTorBoxKey() {
        keyStore.clear()
        torBoxKeyMessageState.value = null
    }

    fun rememberFolder(treeUri: String) {
        viewModelScope.launch {
            val granted = folder.remember(treeUri)
            folderMessageState.value = if (granted) null else SettingsFolderMessage.REFUSED
            revision.value++
        }
    }

    fun dismissFolderMessage() {
        folderMessageState.value = null
    }

    fun clearCompleted() {
        viewModelScope.launch { clearCompletedDownloads.clearCompletedDownloads() }
    }

    fun clearSearchCache() {
        clearSearchCache.clearSearchCache()
    }
}
