package com.goldrift.librora.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.security.TorBoxApiKeyStore
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.torbox.TorBoxKeyTestResult
import com.goldrift.librora.data.torbox.TorBoxKeyTester
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class OnboardingFolderMessage { REFUSED }

data class OnboardingUiState(
    val einkEnabled: Boolean = false,
    val downloadFolderUri: String? = null,
    val hasTorBoxKey: Boolean = false,
    val folderAccessible: Boolean = false,
    val folderMessage: OnboardingFolderMessage? = null,
    val torBoxKeyMessage: String? = null,
    val torBoxKeyTesting: Boolean = false,
)

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val settings: LibroraSettings,
    private val keyStore: TorBoxApiKeyStore,
    private val tester: TorBoxKeyTester,
    private val folder: StorageFolder,
) : ViewModel() {

    private val revision = MutableStateFlow(0)
    private val folderMessageState = MutableStateFlow<OnboardingFolderMessage?>(null)
    private val torBoxKeyMessageState = MutableStateFlow<String?>(null)
    private val torBoxKeyTestingState = MutableStateFlow(false)

    val state: StateFlow<OnboardingUiState> = combine(
        settings.snapshot,
        keyStore.hasKey,
        combine(revision, folderMessageState, torBoxKeyMessageState, torBoxKeyTestingState) { _, folderMessage, keyMessage, testing ->
            Triple(folderMessage, keyMessage, testing)
        },
    ) { snapshot, hasKey, (folderMessage, keyMessage, testing) ->
        OnboardingUiState(
            einkEnabled = snapshot.einkEnabled,
            downloadFolderUri = snapshot.downloadFolderUri,
            hasTorBoxKey = hasKey,
            folderAccessible = folder.isAccessible(),
            folderMessage = folderMessage,
            torBoxKeyMessage = keyMessage,
            torBoxKeyTesting = testing,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OnboardingUiState())

    fun setEinkEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setEinkEnabled(enabled) }
    }

    fun accept() {
        viewModelScope.launch { settings.acceptLegalNotice() }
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
            folderMessageState.value = if (granted) null else OnboardingFolderMessage.REFUSED
            revision.value++
        }
    }

    fun dismissFolderMessage() {
        folderMessageState.value = null
    }
}
