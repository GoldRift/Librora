package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId

/** The five search dimensions a filter can constrain. */
enum class FilterDimension { MEDIA_TYPE, FORMAT, LANGUAGE, YEAR, SOURCE }

/**
 * A search filter holds the allowed values per dimension. An empty set is no constraint, [only]
 * and [except] split the filter by dimension, and [matches] applies it to one source item.
 */
data class SearchFilters(
    val mediaTypes: Set<MediaType> = emptySet(),
    val formats: Set<AssetFormat> = emptySet(),
    val languages: Set<String> = emptySet(),
    val years: Set<Int> = emptySet(),
    val sourceIds: Set<SourceId> = emptySet(),
) {
    val isEmpty: Boolean
        get() = mediaTypes.isEmpty() && formats.isEmpty() && languages.isEmpty() &&
            years.isEmpty() && sourceIds.isEmpty()

    /** Keeps only the listed dimensions, so a request carries no dimension the caller cannot honour. */
    fun only(dimensions: Set<FilterDimension>): SearchFilters = SearchFilters(
        mediaTypes = if (FilterDimension.MEDIA_TYPE in dimensions) mediaTypes else emptySet(),
        formats = if (FilterDimension.FORMAT in dimensions) formats else emptySet(),
        languages = if (FilterDimension.LANGUAGE in dimensions) languages else emptySet(),
        years = if (FilterDimension.YEAR in dimensions) years else emptySet(),
        sourceIds = if (FilterDimension.SOURCE in dimensions) sourceIds else emptySet(),
    )

    /** Drops the listed dimensions, leaving the ones still to apply client-side. */
    fun except(dimensions: Set<FilterDimension>): SearchFilters = SearchFilters(
        mediaTypes = if (FilterDimension.MEDIA_TYPE in dimensions) emptySet() else mediaTypes,
        formats = if (FilterDimension.FORMAT in dimensions) emptySet() else formats,
        languages = if (FilterDimension.LANGUAGE in dimensions) emptySet() else languages,
        years = if (FilterDimension.YEAR in dimensions) emptySet() else years,
        sourceIds = if (FilterDimension.SOURCE in dimensions) emptySet() else sourceIds,
    )

    /**
     * A non-empty dimension rejects an item that leaves its field unset, because the item does not
     * prove it belongs. Languages compare case-insensitively.
     */
    fun matches(item: SourceItem): Boolean =
        (mediaTypes.isEmpty() || item.mediaType in mediaTypes) &&
            (formats.isEmpty() || (item.format != null && item.format in formats)) &&
            (languages.isEmpty() || matchesLanguage(item)) &&
            (years.isEmpty() || (item.year != null && item.year in years)) &&
            (sourceIds.isEmpty() || item.sourceId in sourceIds)

    private fun matchesLanguage(item: SourceItem): Boolean {
        val language = item.language ?: return false
        return languages.any { it.equals(language, ignoreCase = true) }
    }

    companion object {
        val NONE = SearchFilters()
    }
}
