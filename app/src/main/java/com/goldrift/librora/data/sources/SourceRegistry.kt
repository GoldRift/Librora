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

    fun all(): List<SourceAdapter> = SourceId.entries.mapNotNull(bySourceId::get)

    fun find(sourceId: SourceId): SourceAdapter? = bySourceId[sourceId]

    suspend fun enabled(): List<SourceAdapter> {
        val enabledIds = sourceStateRepository.getAll()
            .asSequence()
            .filter { it.enabled }
            .map { it.sourceId }
            .toSet()
        return all().filter { it.sourceId in enabledIds }
    }
}
