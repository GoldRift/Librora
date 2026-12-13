package com.goldrift.librora.data.sources

import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.SourceStateDao
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.extensions.ExtensionStore
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Singleton
class SourceStateRepository(
    private val sourceStateDao: SourceStateDao,
    private val remotelyDisabledIds: suspend () -> Set<SourceId> = { emptySet() },
    private val installedSourceIds: suspend () -> List<SourceId> = { SourceId.SEED_IDS },
) {
    // Provider breaks the cycle: ZLibrarySourceAdapter eagerly needs this repository,
    // and the legacy list contains ZLibrary. The list is only read when defaults are asked for.
    @Inject
    constructor(
        sourceStateDao: SourceStateDao,
        store: ExtensionStore,
        legacyAdapters: Provider<List<@JvmSuppressWildcards SourceAdapter>>,
    ) : this(
        sourceStateDao,
        { store.list().filter { it.entity.remotelyDisabled }.map { it.entity.sourceId }.toSet() },
        { legacyAdapters.get().map { it.sourceId } + store.list().map { it.entity.sourceId } },
    )

    constructor(
        sourceStateDao: SourceStateDao,
        store: ExtensionStore,
        legacyAdapters: List<@JvmSuppressWildcards SourceAdapter>,
    ) : this(
        sourceStateDao,
        { store.list().filter { it.entity.remotelyDisabled }.map { it.entity.sourceId }.toSet() },
        { legacyAdapters.map { it.sourceId } + store.list().map { it.entity.sourceId } },
    )

    suspend fun getAll(): List<SourceState> = withDefaults(sourceStateDao.getAll())

    fun observeAll(): Flow<List<SourceState>> =
        sourceStateDao.observeAll()
            .map { stored -> withDefaults(stored) }
            .distinctUntilChanged()

    /**
     * Enabling a remotely disabled (kill-switched) source is refused: nothing is
     * written and no exception is thrown, so the stored enabled flag cannot flip
     * while the kill switch holds. Disabling is always allowed.
     */
    suspend fun setEnabled(sourceId: SourceId, enabled: Boolean) {
        if (enabled && sourceId in remotelyDisabledIds()) return
        val current = sourceStateDao.getById(sourceId) ?: defaultState(sourceId)
        sourceStateDao.upsert(current.copy(enabled = enabled))
    }

    suspend fun recordError(sourceId: SourceId, rawMessage: String, health: SourceHealth? = null) {
        val current = sourceStateDao.getById(sourceId) ?: defaultState(sourceId)
        sourceStateDao.upsert(
            current.copy(
                lastError = Redactor.redactText(rawMessage),
                health = health?.storageValue ?: current.health,
            ),
        )
    }

    suspend fun recordSuccess(
        sourceId: SourceId,
        parserVersion: String,
        now: Long = System.currentTimeMillis(),
    ) {
        require(parserVersion.isNotBlank()) { "A parser version must not be blank" }
        val current = sourceStateDao.getById(sourceId) ?: defaultState(sourceId)
        sourceStateDao.upsert(
            current.copy(
                health = SourceHealth.HEALTHY.storageValue,
                lastError = null,
                lastSuccess = now,
                parserVersion = parserVersion,
            ),
        )
    }

    suspend fun setHealth(sourceId: SourceId, health: SourceHealth) {
        val current = sourceStateDao.getById(sourceId) ?: defaultState(sourceId)
        sourceStateDao.upsert(current.copy(health = health.storageValue))
    }

    // Defaults are synthesized for installed ids; stored rows for removed sources persist as extras.
    private suspend fun withDefaults(stored: List<SourceState>): List<SourceState> {
        val installed = installedSourceIds()
        val bySource = stored.associateBy { it.sourceId }
        val defaults = SourceId.orderedIds(installed).map { sourceId ->
            bySource[sourceId] ?: defaultState(sourceId)
        }
        val extras = stored.filter { it.sourceId !in installed }.sortedBy { it.sourceId.value }
        return defaults + extras
    }

    private fun defaultState(sourceId: SourceId) = SourceState(
        sourceId = sourceId,
        enabled = true,
        health = SourceState.UNKNOWN_HEALTH,
    )
}
