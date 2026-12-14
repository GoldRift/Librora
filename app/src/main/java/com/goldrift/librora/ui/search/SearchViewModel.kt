package com.goldrift.librora.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.database.SearchHistory
import com.goldrift.librora.core.database.SearchHistoryDao
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MagnetUri
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.updater.UpdateChecker
import com.goldrift.librora.data.download.CoverStore
import com.goldrift.librora.data.download.DownloadServiceStarter
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceLabelProvider
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.domain.library.AddOutcome
import com.goldrift.librora.domain.library.LibraryAdd
import com.goldrift.librora.domain.search.SearchPipeline
import com.goldrift.librora.domain.search.SearchRequest
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.domain.search.SearchUpdate
import com.goldrift.librora.domain.search.SourceSearchStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Drives one search screen. Every intent that reaches the pipeline cancels the search in flight, so
 * a page that answers late can never overwrite a newer one.
 *
 * The source chips narrow this screen's [SearchFilters] for the next search and instantly show or
 * hide the current results: a disabled source stays governed by the settings screen, and no chip
 * writes [com.goldrift.librora.data.sources.SourceStateRepository].
 * The chips mirror the installed extensions: [refreshAvailableSources] re-reads the registry when
 * the screen is entered and before a search runs, so a source has a chip only while its extension
 * is installed, labelled with the manifest name.
 */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val pipeline: SearchPipeline,
    private val library: LibraryAdd,
    private val registry: SourceRegistry,
    private val starter: DownloadServiceStarter,
    private val folder: StorageFolder,
    private val coverStore: CoverStore,
    private val labelProvider: SourceLabelProvider,
    settings: LibroraSettings,
    updateChecker: UpdateChecker,
    private val searchHistoryDao: SearchHistoryDao,
) : ViewModel() {

    private val _state = MutableStateFlow(initialUiState())

    // A full chip row means "all sources", so the selection starts full and a tap removes one.
    private fun initialUiState(): SearchUiState {
        val sources = registry.all().map { it.sourceId }
        return SearchUiState(
            availableSources = sources,
            selectedSources = sources.toSet(),
            sourceLabels = labelsFor(sources),
        )
    }
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var detailJob: Job? = null

    // Full unfiltered results behind the visible [SearchUiState.results], so a chip tap can hide and
    // restore a source's results instantly instead of searching again.
    private var allResults: List<SearchResult> = emptyList()

    init {
        viewModelScope.launch {
            settings.einkGrayscaleCovers.collect { grayscale ->
                _state.update { it.copy(einkGrayscaleCovers = grayscale) }
            }
        }
        viewModelScope.launch {
            updateChecker.updateAvailable.collect { badge ->
                _state.update { it.copy(updateBadgeVisible = badge) }
            }
        }
        viewModelScope.launch {
            refreshRecentQueries()
        }
    }

    fun onQueryChange(query: String) {
        if (query.isEmpty()) {
            searchJob?.cancel()
            allResults = emptyList()
            _state.update {
                it.copy(
                    query = "",
                    results = emptyList(),
                    statuses = emptyMap(),
                    searching = false,
                    page = 0,
                    canLoadMore = false,
                )
            }
        } else {
            _state.update { it.copy(query = query) }
        }
    }

    fun submit() {
        refreshAvailableSources()
        if (refuseEmptySelection()) return
        val request = requestOrNull() ?: return
        viewModelScope.launch {
            searchHistoryDao.insert(
                SearchHistory(
                    query = request.query,
                    lastUsedAt = System.currentTimeMillis(),
                ),
            )
            refreshRecentQueries()
        }
        launchSearch(request = request, page = 1, resetResults = true)
    }

    fun selectRecentQuery(query: String) {
        _state.update { it.copy(query = query) }
        submit()
    }

    fun clearRecentQueries() {
        viewModelScope.launch {
            searchHistoryDao.clear()
            _state.update { it.copy(recentQueries = emptyList()) }
        }
    }

    private suspend fun refreshRecentQueries() {
        val queries = searchHistoryDao.getRecent(RECENT_FETCH_LIMIT)
            .map { it.query.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(RECENT_DISPLAY_LIMIT)
        _state.update { it.copy(recentQueries = queries) }
    }

    fun refresh() {
        val request = requestOrNull() ?: return
        launchSearch(request = request.copy(refresh = true), page = 1, resetResults = true)
    }

    fun loadMore() {
        val current = _state.value
        if (current.searching || !current.canLoadMore) return
        val request = requestOrNull() ?: return
        launchSearch(request = request, page = current.page + 1, seed = allResults)
    }

    /**
     * Re-reads the registry so the chip row mirrors the installed extensions: a newly installed
     * source starts selected, a removed one drops out of the selection, and labels come from the
     * extension manifests. Installs can land while this view model lives (it is activity-scoped),
     * so the initial snapshot alone would keep showing chips for removed extensions and miss new
     * ones until the process restarts.
     */
    fun refreshAvailableSources() {
        val sources = registry.all().map { it.sourceId }
        val newlyInstalled = sources.toSet() - _state.value.availableSources.toSet()
        _state.update { current ->
            val selected = (current.selectedSources intersect sources.toSet()) + newlyInstalled
            current.copy(
                availableSources = sources,
                selectedSources = selected,
                results = allResults.visibleForSources(selected),
                sourceLabels = current.sourceLabels + labelsFor(sources),
            )
        }
    }

    fun toggleSource(sourceId: SourceId) {
        _state.update { current ->
            val selected = current.selectedSources
            val toggled = if (sourceId in selected) selected - sourceId else selected + sourceId
            current.copy(
                selectedSources = toggled,
                results = allResults.visibleForSources(toggled),
            )
        }
    }

    fun setMediaTypes(mediaTypes: Set<MediaType>) {
        val previous = _state.value
        if (previous.mediaTypes == mediaTypes) return
        _state.update { it.copy(mediaTypes = mediaTypes) }
        if (previous.page > 0) {
            val request = requestOrNull() ?: return
            launchSearch(request = request, page = 1, resetResults = true)
        }
    }

    /** The retry a failed or blocked source offers: only that source runs, the seed keeps the rest. */
    fun retrySource(sourceId: SourceId) {
        val request = requestOrNull() ?: return
        launchSearch(
            request = request,
            page = 1,
            seed = allResults,
            only = sourceId,
            completedPage = null,
        )
    }

    fun openDetail(contentKey: String) {
        val result = _state.value.results.firstOrNull { it.contentKey.value == contentKey }
        if (result == null) {
            detailJob?.cancel()
            _state.update { it.copy(detail = SearchDetailUiState.Unavailable(contentKey)) }
            return
        }
        detailJob?.cancel()
        _state.update { it.copy(detail = SearchDetailUiState.Loading(result)) }
        detailJob = viewModelScope.launch {
            val primary = result.primary.item
            val adapter = registry.find(primary.sourceId)
            val fetched = try {
                adapter?.let {
                    withTimeoutOrNull(10_000L) {
                        (it.detail(primary) as? SourceResult.Success)?.items?.firstOrNull()
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                null
            }
            val displayedItem = fetched ?: primary
            val storedCoverUri = displayedItem.coverUrl?.let {
                runCatching { coverStore.uriFor(it) }.getOrNull()
            }
            // The hash comes from the fetched detail (a search card may not carry one yet);
            // the display name stays the title the user picked.
            val magnetUri = if (displayedItem.hashType == HashType.BTIH) {
                displayedItem.hashValue?.let { MagnetUri.btih(it, primary.title) }
            } else {
                null
            }
            _state.update {
                it.copy(
                    detail = SearchDetailUiState.Ready(
                        result = result,
                        displayedItem = displayedItem,
                        detailsUnavailable = fetched == null,
                        storedCoverUri = storedCoverUri,
                        magnetUri = magnetUri,
                    ),
                ).withLabels(
                    result.occurrences.map { it.item.sourceId } + displayedItem.sourceId,
                )
            }
        }
    }

    fun addResult(result: SearchResult) {
        viewModelScope.launch { executeAdd(result) }
    }

    fun addDetailResult(onOutcome: (AddOutcome) -> Unit) {
        val ready = _state.value.detail as? SearchDetailUiState.Ready ?: return
        viewModelScope.launch { onOutcome(executeAdd(ready.result)) }
    }

    private suspend fun executeAdd(result: SearchResult): AddOutcome {
        val outcome = library.add(result)
        if (outcome is AddOutcome.Queued && folder.isAccessible()) {
            starter.start(outcome.jobId)
        }
        if (outcome is AddOutcome.Queued || outcome is AddOutcome.Remote) {
            val url = result.primary.item.coverUrl
            if (!url.isNullOrBlank()) {
                viewModelScope.launch { runCatching { coverStore.fetchAndStore(url) } }
            }
        }
        _state.update { current ->
            current.copy(
                notice = outcome.toNotice(),
                addedContentKeys = if (outcome is AddOutcome.Queued) {
                    current.addedContentKeys + result.contentKey
                } else {
                    current.addedContentKeys
                },
            )
        }
        return outcome
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    /**
     * Runs one search and cancels the one in flight, so a cancelled page can never write a Results
     * update over a newer one. [completedPage] is the page the search owns the pagination cursor for;
     * a retry passes null because rerunning one source must not move that cursor.
     */
    private fun labelsFor(ids: Collection<SourceId>): Map<SourceId, String> =
        ids.associateWith { labelProvider.nameFor(it) ?: it.value }

    private fun SearchUiState.withLabels(ids: Collection<SourceId>): SearchUiState =
        copy(sourceLabels = sourceLabels + labelsFor(ids))

    private fun launchSearch(
        request: SearchRequest,
        page: Int,
        seed: List<SearchResult> = emptyList(),
        only: SourceId? = null,
        resetResults: Boolean = false,
        completedPage: Int? = page,
    ) {
        searchJob?.cancel()
        if (resetResults) allResults = emptyList()
        // A first page replaces the result set, so the previous query never bleeds into this one. A
        // later page or a retry keeps the list, because its seed carries the results to merge into.
        _state.update { current ->
            current.copy(
                results = if (resetResults) emptyList() else current.results,
                statuses = if (resetResults) emptyMap() else current.statuses,
                searching = true,
                page = if (resetResults) 0 else current.page,
                canLoadMore = false,
            )
        }
        val grownFrom = if (resetResults) 0 else seed.size
        searchJob = viewModelScope.launch {
            pipeline.search(request, page = page, only = only, seed = seed).collect { update ->
                when (update) {
                    is SearchUpdate.Results -> {
                        allResults = update.results
                        _state.update { current ->
                            current.copy(results = update.results.visibleForSources(current.selectedSources))
                                .withLabels(update.results.flatMap { r -> r.occurrences.map { o -> o.item.sourceId } })
                        }
                    }
                    is SearchUpdate.SourceStatus -> _state.update { current ->
                        // A degraded source also reports Done, so its status sticks.
                        val staysDegraded = update.status == SourceSearchStatus.Done &&
                            current.statuses[update.sourceId] == SourceSearchStatus.Degraded
                        if (staysDegraded) {
                            current
                        } else {
                            current.copy(statuses = current.statuses + (update.sourceId to update.status))
                                .withLabels(listOf(update.sourceId))
                        }
                    }

                    SearchUpdate.Complete -> {
                        // Paging follows the full result set, not the source-filtered view shown.
                        val completedResults = allResults
                        _state.update {
                            it.copy(
                                searching = false,
                                page = completedPage ?: it.page,
                                // A page that added nothing cannot be followed by a fuller one, so paging stops.
                                canLoadMore = completedResults.isNotEmpty() && completedResults.size > grownFrom,
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Deselecting the last chip leaves nothing to search, and an empty source set would read to the
     * pipeline as no constraint, so the press explains the empty row instead of fanning out.
     */
    private fun refuseEmptySelection(): Boolean {
        if (_state.value.selectedSources.isNotEmpty()) return false
        _state.update { it.copy(notice = SearchNotice.NoSource) }
        return true
    }

    private fun requestOrNull(): SearchRequest? {
        refreshAvailableSources()
        val current = _state.value
        val query = current.query.trim()
        if (query.isEmpty()) return null
        // An empty selection is not a search over every source, so it starts nothing.
        if (current.selectedSources.isEmpty()) return null
        return SearchRequest(
            query = query,
            filters = SearchFilters(
                mediaTypes = current.mediaTypes,
                // The pipeline reads an empty source set as no constraint, so a full row normalises
                // back to it and still hits the cache entry a plain search wrote. A partially
                // selected row is never empty, because requestOrNull refuses an empty selection.
                sourceIds = if (current.selectedSources.containsAll(current.availableSources)) {
                    emptySet()
                } else {
                    current.selectedSources
                },
            ),
        )
    }

    // Queued needs no notice: the result's own button becomes "Added". The rest explain a
    // download that did not start, so they stay as notices.
    private fun AddOutcome.toNotice(): SearchNotice? = when (this) {
        is AddOutcome.Queued -> null
        is AddOutcome.Refused -> SearchNotice.Refused
        is AddOutcome.Remote -> {
            val magnet = magnet
            val refusal = refusal
            when {
                magnet != null -> SearchNotice.Magnet(magnet)
                refusal != null -> SearchNotice.NotQueued(refusal)
                else -> SearchNotice.AddedRemote
            }
        }
    }

    private companion object {
        const val RECENT_FETCH_LIMIT = 20
        const val RECENT_DISPLAY_LIMIT = 6
    }
}
