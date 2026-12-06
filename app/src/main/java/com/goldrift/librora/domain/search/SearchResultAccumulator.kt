package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceItem

data class SearchOccurrence(val item: SourceItem, val isPrimary: Boolean)

data class SearchResult(
    val contentKey: ContentKey,
    val occurrences: List<SearchOccurrence>,
) {
    init {
        require(occurrences.count { it.isPrimary } == 1) {
            "A search result carries exactly one primary occurrence"
        }
    }

    val primary: SearchOccurrence
        get() = occurrences.first { it.isPrimary }
}

/**
 * Merges streamed search pages into one result per [ContentKey]. Per-search state: create one
 * accumulator for one search and feed it every page. [seed] pre-loads the outcome of an earlier
 * page, so a later page or a single-source retry merges into the keys it already returned.
 */
class SearchResultAccumulator(
    enabledSourceOrder: List<SourceId>,
    seed: List<SearchResult> = emptyList(),
) {
    private val enabledIndex: Map<SourceId, Int> =
        enabledSourceOrder.withIndex().associate { (index, sourceId) -> sourceId to index }

    // Groups keep first-seen key order, so a new page appends to the result list and a re-merge is a no-op.
    private val groups = linkedMapOf<ContentKey, MutableGroup>()

    /**
     * Ranked primary selection. "A later arrival never displaces the primary" holds only in its
     * weaker form: only a strictly higher-ranked occurrence takes over, so an equal-ranked
     * duplicate, a weaker-ranked arrival or a re-merged page never changes the primary.
     */
    private val rank = compareBy<Candidate>(
        // Grouping is by contentKey, so every occurrence in a group shares the key kind and this
        // term only discriminates if the group key ever widens.
        { if (it.item.hashType == HashType.NONE) 1 else 0 },
        // A source missing from the enabled order ranks after every listed source.
        { enabledIndex[it.item.sourceId] ?: Int.MAX_VALUE },
        { it.arrival },
    )

    private var arrivals = 0

    init {
        // Feeding the seeded occurrences back through merge keeps one arrival order and one seen set,
        // so a re-arrival of a seeded occurrence is skipped and the primary stays the same.
        for (result in seed) {
            for (occurrence in result.occurrences) {
                merge(listOf(occurrence.item))
            }
        }
    }

    fun merge(items: List<SourceItem>): List<SearchResult> {
        for (item in items) {
            val group = groups.getOrPut(item.contentKey) { MutableGroup() }
            if (!group.seen.add(item.sourceId to item.sourceRef)) continue
            group.candidates += Candidate(item, arrivals++)
            group.candidates.sortWith(rank)
        }
        return results()
    }

    fun results(): List<SearchResult> = groups.map { (contentKey, group) ->
        SearchResult(
            contentKey = contentKey,
            occurrences = group.candidates.mapIndexed { index, candidate ->
                SearchOccurrence(candidate.item, isPrimary = index == 0)
            },
        )
    }

    private class MutableGroup {
        // One occurrence per source id and source ref, so a repeated page adds no second copy.
        val seen = mutableSetOf<Pair<SourceId, String>>()
        val candidates = mutableListOf<Candidate>()
    }

    private data class Candidate(val item: SourceItem, val arrival: Int)
}
