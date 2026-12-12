package com.goldrift.librora.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.download.DownloadServiceStarter
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.domain.library.AddOutcome
import com.goldrift.librora.domain.library.LibraryAdd
import com.goldrift.librora.domain.search.SearchPipeline
import com.goldrift.librora.domain.search.SearchRequest
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.domain.search.SearchUpdate
import com.goldrift.librora.domain.search.SourceSearchStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Drives one search screen. Every intent that reaches the pipeline cancels the search in flight, so
 * a page that answers late can never overwrite a newer one.
 *
 * The source chips only narrow this screen's [SearchFilters]: a disabled source stays governed by
 * the settings screen, and no chip writes [com.goldrift.librora.data.sources.SourceStateRepository].
 */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val pipeline: SearchPipeline,
    private val library: LibraryAdd,
    registry: SourceRegistry,
    private val starter: DownloadServiceStarter,
    private val folder: StorageFolder,
) : ViewModel() {

    private val availableSources = registry.all().map { it.sourceId }

    private val _state = MutableStateFlow(
        // A full chip row means "all sources", so the selection starts full and a tap removes one.
        SearchUiState(availableSources = availableSources, selectedSources = availableSources.toSet()),
    )
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var searchJob: Job? = null

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun submit() {
        if (refuseEmptySelection()) return
        val request = requestOrNull() ?: return
        launchSearch(request = request, page = 1, resetResults = true)
    }

    fun refresh() {
        val request = requestOrNull() ?: return
        launchSearch(request = request.copy(refresh = true), page = 1, resetResults = true)
    }

    fun loadMore() {
        val current = _state.value
        if (current.searching || !current.canLoadMore) return
        val request = requestOrNull() ?: return
        launchSearch(request = request, page = current.page + 1, seed = current.results)
    }

    fun toggleSource(sourceId: SourceId) {
        _state.update { current ->
            val selected = current.selectedSources
            current.copy(
                selectedSources = if (sourceId in selected) selected - sourceId else selected + sourceId,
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
            seed = _state.value.results,
            only = sourceId,
            completedPage = null,
        )
    }

    fun addResult(result: SearchResult) {
        viewModelScope.launch {
            val outcome = library.add(result)
            if (outcome is AddOutcome.Queued && folder.isAccessible()) {
                starter.start(outcome.jobId)
            }
            _state.update { it.copy(notice = outcome.toNotice()) }
        }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    /**
     * Runs one search and cancels the one in flight, so a cancelled page can never write a Results
     * update over a newer one. [completedPage] is the page the search owns the pagination cursor for;
     * a retry passes null because rerunning one source must not move that cursor.
     */
    private fun launchSearch(
        request: SearchRequest,
        page: Int,
        seed: List<SearchResult> = emptyList(),
        only: SourceId? = null,
        resetResults: Boolean = false,
        completedPage: Int? = page,
    ) {
        searchJob?.cancel()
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
                    is SearchUpdate.Results -> _state.update { it.copy(results = update.results) }
                    is SearchUpdate.SourceStatus -> _state.update { current ->
                        // A degraded source also reports Done, so its status sticks.
                        val staysDegraded = update.status == SourceSearchStatus.Done &&
                            current.statuses[update.sourceId] == SourceSearchStatus.Degraded
                        if (staysDegraded) {
                            current
                        } else {
                            current.copy(statuses = current.statuses + (update.sourceId to update.status))
                        }
                    }

                    SearchUpdate.Complete -> _state.update {
                        it.copy(
                            searching = false,
                            page = completedPage ?: it.page,
                            // A page that added nothing cannot be followed by a fuller one, so paging stops.
                            canLoadMore = it.results.isNotEmpty() && it.results.size > grownFrom,
                        )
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
                sourceIds = if (current.selectedSources.containsAll(availableSources)) {
                    emptySet()
                } else {
                    current.selectedSources
                },
            ),
        )
    }

    private fun AddOutcome.toNotice(): SearchNotice = when (this) {
        is AddOutcome.Queued -> SearchNotice.Added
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
}
