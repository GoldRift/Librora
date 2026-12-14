package com.goldrift.librora.ui.sources

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.extensions.ExtensionManifest
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionRollbackResult
import com.goldrift.librora.data.extensions.ExtensionSettingsRepository
import com.goldrift.librora.data.extensions.ExtensionSettingsWriteResult
import com.goldrift.librora.data.extensions.ExtensionStore
import com.goldrift.librora.data.extensions.RepoCheckOutcome
import com.goldrift.librora.data.extensions.RepoChecker
import com.goldrift.librora.data.extensions.RepoTrustStore
import com.goldrift.librora.data.sources.SourceStateRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SourcesMessage {
    INVALID_REPOSITORY_URL,
    REPOSITORY_CHECK_FAILED,
    REMOTELY_DISABLED_REFUSED,
    REMOVE_FAILED,
    ROLLBACK_FAILED,
    SETTING_REFUSED,
}

class PendingKeyConfirmation(
    val repoUrl: String,
    val keyId: String,
    val fingerprint: String,
    internal val publicKeyDer: ByteArray,
)

data class SourceRow(
    val manifest: ExtensionManifest,
    val origin: ExtensionOrigin,
    val enabled: Boolean,
    val health: String,
    val lastError: String?,
    val remotelyDisabled: Boolean,
    val hasPreviousVersion: Boolean,
    val settingsValues: Map<String, Any?>,
    val fieldErrors: Map<String, String> = emptyMap(),
)

data class SourcesUiState(
    val repos: List<String> = emptyList(),
    val repoUrlDraft: String = "",
    val busy: Boolean = false,
    val message: SourcesMessage? = null,
    val pendingConfirmation: PendingKeyConfirmation? = null,
    val sources: List<SourceRow> = emptyList(),
    val confirmRemoveSourceId: SourceId? = null,
)

data class SourceRepoGroup(val origin: ExtensionOrigin, val sources: List<SourceRow>)

/** Groups installed sources under their origin: known repos in [repos] order, then other repo origins, Seed, Dev. */
fun groupSourcesByRepo(sources: List<SourceRow>, repos: List<String>): List<SourceRepoGroup> {
    fun rank(origin: ExtensionOrigin): Int = when (origin) {
        is ExtensionOrigin.Repository -> {
            val index = repos.indexOfFirst { it.equals(origin.url, ignoreCase = true) }
            if (index >= 0) index else repos.size
        }
        ExtensionOrigin.Seed -> repos.size + 1
        ExtensionOrigin.Dev -> repos.size + 2
    }
    // sortedBy is stable, so equal ranks keep first-appearance order from groupBy.
    return sources.groupBy { it.origin }.entries
        .sortedBy { rank(it.key) }
        .map { SourceRepoGroup(it.key, it.value) }
}

@HiltViewModel
class SourcesViewModel @Inject constructor(
    private val store: ExtensionStore,
    private val sourceStates: SourceStateRepository,
    private val trustStore: RepoTrustStore,
    private val settingsRepository: ExtensionSettingsRepository,
    private val repoChecker: RepoChecker,
) : ViewModel() {

    private val _state = MutableStateFlow(SourcesUiState())
    val state: StateFlow<SourcesUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { refresh() }
    }

    fun onRepoUrlChange(value: String) {
        _state.update { it.copy(repoUrlDraft = value, message = if (it.message == SourcesMessage.INVALID_REPOSITORY_URL) null else it.message) }
    }

    fun addRepo() {
        val url = _state.value.repoUrlDraft.trim()
        if (url.isEmpty()) return
        viewModelScope.launch {
            setBusy(true)
            try {
                if (!trustStore.addRepo(url)) {
                    _state.update { it.copy(message = SourcesMessage.INVALID_REPOSITORY_URL) }
                    return@launch
                }
                val repos = trustStore.repos()
                val canonical = repos.lastOrNull { it.equals(url, ignoreCase = true) } ?: url
                _state.update { it.copy(repos = repos, repoUrlDraft = "", message = null) }
                handleOutcome(repoChecker.checkRepo(canonical, manual = true))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = SourcesMessage.REPOSITORY_CHECK_FAILED) }
            } finally {
                setBusy(false)
                refresh()
            }
        }
    }

    fun confirmPendingKey() {
        val pending = _state.value.pendingConfirmation ?: return
        viewModelScope.launch {
            setBusy(true)
            try {
                repoChecker.confirmKey(pending.keyId, pending.publicKeyDer)
                val outcome = repoChecker.checkRepo(pending.repoUrl, manual = true)
                _state.update { it.copy(pendingConfirmation = null) }
                handleOutcome(outcome)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = SourcesMessage.REPOSITORY_CHECK_FAILED) }
            } finally {
                setBusy(false)
                refresh()
            }
        }
    }

    fun dismissPendingKey() {
        _state.update { it.copy(pendingConfirmation = null) }
    }

    fun removeRepo(url: String) {
        viewModelScope.launch {
            setBusy(true)
            try {
                // Extensions first: if one fails the repo stays listed so the user can retry.
                store.list()
                    .filter { pkg ->
                        val origin = ExtensionOrigin.parse(pkg.entity.origin)
                        origin is ExtensionOrigin.Repository && origin.url.equals(url.trim(), ignoreCase = true)
                    }
                    .forEach { store.remove(it.entity.sourceId) }
                trustStore.removeRepo(url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = SourcesMessage.REPOSITORY_CHECK_FAILED) }
            } finally {
                setBusy(false)
                refresh()
            }
        }
    }

    fun refreshNow() {
        viewModelScope.launch {
            setBusy(true)
            try {
                repoChecker.checkAll(manual = true).forEach { handleOutcome(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = SourcesMessage.REPOSITORY_CHECK_FAILED) }
            } finally {
                setBusy(false)
                refresh()
            }
        }
    }

    fun toggleEnabled(sourceId: SourceId, enabled: Boolean) {
        val row = _state.value.sources.firstOrNull { it.manifest.id == sourceId }
        if (enabled && row?.remotelyDisabled == true) {
            _state.update { it.copy(message = SourcesMessage.REMOTELY_DISABLED_REFUSED) }
            return
        }
        viewModelScope.launch {
            try {
                sourceStates.setEnabled(sourceId, enabled)
                _state.update { s ->
                    s.copy(
                        message = if (s.message == SourcesMessage.REMOTELY_DISABLED_REFUSED) null else s.message,
                        sources = s.sources.map { r ->
                            if (r.manifest.id == sourceId) r.copy(enabled = enabled) else r
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = SourcesMessage.REPOSITORY_CHECK_FAILED) }
            }
            refresh()
        }
    }

    fun setSourceSetting(sourceId: SourceId, key: String, value: Any?) {
        val manifest = _state.value.sources.firstOrNull { it.manifest.id == sourceId }?.manifest ?: return
        viewModelScope.launch {
            try {
                when (val result = settingsRepository.setValues(sourceId, manifest, mapOf(key to value))) {
                    is ExtensionSettingsWriteResult.Written -> {
                        _state.update { s ->
                            s.copy(sources = s.sources.map { r ->
                                if (r.manifest.id == sourceId) {
                                    r.copy(
                                        settingsValues = r.settingsValues + result.values,
                                        fieldErrors = r.fieldErrors - key,
                                    )
                                } else r
                            })
                        }
                    }
                    is ExtensionSettingsWriteResult.Refused -> {
                        val reason = Redactor.redactText(result.reason)
                        _state.update { s ->
                            s.copy(
                                message = SourcesMessage.SETTING_REFUSED,
                                sources = s.sources.map { r ->
                                    if (r.manifest.id == sourceId) r.copy(fieldErrors = r.fieldErrors + (key to reason)) else r
                                },
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = SourcesMessage.SETTING_REFUSED) }
            }
            refresh()
        }
    }

    fun requestRemove(sourceId: SourceId) {
        _state.update { it.copy(confirmRemoveSourceId = sourceId) }
    }

    fun cancelRemove() {
        _state.update { it.copy(confirmRemoveSourceId = null) }
    }

    fun confirmRemove() {
        val sourceId = _state.value.confirmRemoveSourceId ?: return
        _state.update { it.copy(confirmRemoveSourceId = null) }
        viewModelScope.launch {
            setBusy(true)
            try {
                store.remove(sourceId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = SourcesMessage.REMOVE_FAILED) }
            } finally {
                setBusy(false)
                refresh()
            }
        }
    }

    fun rollback(sourceId: SourceId) {
        viewModelScope.launch {
            setBusy(true)
            try {
                if (store.rollback(sourceId) !is ExtensionRollbackResult.RolledBack) {
                    _state.update { it.copy(message = SourcesMessage.ROLLBACK_FAILED) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(message = SourcesMessage.ROLLBACK_FAILED) }
            } finally {
                setBusy(false)
                refresh()
            }
        }
    }

    private fun handleOutcome(outcome: RepoCheckOutcome) {
        when (outcome) {
            is RepoCheckOutcome.NeedsConfirmation -> {
                _state.update {
                    it.copy(
                        pendingConfirmation = PendingKeyConfirmation(
                            repoUrl = outcome.repoUrl,
                            keyId = outcome.keyId,
                            fingerprint = outcome.fingerprint,
                            publicKeyDer = outcome.publicKeyDer.copyOf(),
                        ),
                    )
                }
            }
            is RepoCheckOutcome.Failed -> _state.update { it.copy(message = SourcesMessage.REPOSITORY_CHECK_FAILED) }
            is RepoCheckOutcome.Checked -> _state.update { it.copy(message = null) }
            is RepoCheckOutcome.SkippedThrottled -> Unit
        }
    }

    private fun setBusy(busy: Boolean) {
        _state.update { it.copy(busy = busy) }
    }

    private suspend fun refresh() {
        try {
            val repos = trustStore.repos()
            val packages = store.list()
            val states = sourceStates.getAll().associateBy { it.sourceId }
            val previousErrors = _state.value.sources.associate { it.manifest.id to it.fieldErrors }
            val rows = packages.map { pkg ->
                val st = states[pkg.entity.sourceId]
                SourceRow(
                    manifest = pkg.manifest,
                    origin = ExtensionOrigin.parse(pkg.entity.origin),
                    enabled = st?.enabled ?: true,
                    health = st?.health ?: "",
                    lastError = st?.lastError,
                    remotelyDisabled = pkg.entity.remotelyDisabled,
                    hasPreviousVersion = hasPrevious(pkg.directory),
                    settingsValues = settingsRepository.values(pkg.manifest.id, pkg.manifest),
                    fieldErrors = previousErrors[pkg.manifest.id].orEmpty(),
                )
            }
            _state.update { it.copy(repos = repos, sources = rows) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the last rendered state; refresh is retryable from the UI.
        }
    }

    private fun hasPrevious(directory: File): Boolean {
        val parent = directory.parentFile ?: return false
        val previous = File(parent, "previous.txt")
        if (!previous.isFile) return false
        val version = previous.readText().trim()
        return version.isNotEmpty() && File(File(parent, version), "manifest.json").isFile
    }
}
