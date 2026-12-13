package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.SourceId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SourceRegistry @Inject constructor(
    adapters: Set<@JvmSuppressWildcards SourceAdapter>,
    private val sourceStateRepository: SourceStateRepository,
) {
    private val bySourceId: Map<SourceId, SourceAdapter>

    init {
        val duplicates = adapters.groupBy { it.sourceId }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate source adapters: $duplicates" }
        bySourceId = adapters.associateBy { it.sourceId }
    }

    fun all(): List<SourceAdapter> =
        SourceId.SEED_IDS.mapNotNull(bySourceId::get) +
            bySourceId.values.filter { it.sourceId !in SourceId.SEED_IDS }.sortedBy { it.sourceId.value }

    fun find(sourceId: SourceId): SourceAdapter? = bySourceId[sourceId]

    suspend fun enabled(): List<SourceAdapter> {
        val states = sourceStateRepository.getAll().associateBy { it.sourceId }
        return all().filter { states[it.sourceId]?.enabled ?: true }
    }
}
