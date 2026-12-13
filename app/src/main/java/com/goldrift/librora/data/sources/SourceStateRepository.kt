package com.goldrift.librora.data.sources

import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.SourceStateDao
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.security.Redactor
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Singleton
class SourceStateRepository @Inject constructor(
    private val sourceStateDao: SourceStateDao,
) {
    suspend fun getAll(): List<SourceState> = withDefaults(sourceStateDao.getAll())

    fun observeAll(): Flow<List<SourceState>> =
        sourceStateDao.observeAll()
            .map { stored -> withDefaults(stored) }
            .distinctUntilChanged()

    suspend fun setEnabled(sourceId: SourceId, enabled: Boolean) {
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

    private fun withDefaults(stored: List<SourceState>): List<SourceState> {
        val bySource = stored.associateBy { it.sourceId }
        val seeds = SourceId.SEED_IDS.map { sourceId -> bySource[sourceId] ?: defaultState(sourceId) }
        val extras = stored.filter { it.sourceId !in SourceId.SEED_IDS }.sortedBy { it.sourceId.value }
        return seeds + extras
    }

    private fun defaultState(sourceId: SourceId) = SourceState(
        sourceId = sourceId,
        enabled = true,
        health = SourceState.UNKNOWN_HEALTH,
    )
}
