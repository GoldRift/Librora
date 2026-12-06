package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.healthStatus
import com.goldrift.librora.data.sources.zlibrary.InMemorySourceStateDao
import com.goldrift.librora.data.sources.zlibrary.ZLibraryMirrorSource
import com.goldrift.librora.data.sources.zlibrary.ZLibrarySourceAdapter
import com.goldrift.librora.data.sources.zlibrary.ZLibraryTransport
import com.goldrift.librora.data.sources.zlibrary.zLibraryHttpClientProvider
import com.goldrift.librora.data.sources.zlibrary.zLibraryMirror
import com.goldrift.librora.data.sources.zlibrary.zLibraryResponse
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Proves the degraded verdict survives the real Z-Library adapter, so the search screen can report
 * an unreadable page instead of claiming the source found nothing.
 */
class ZLibraryDegradedSearchTest {
    @Test
    fun anUnreadableZLibraryPageReachesTheCallerAsDegraded() = runTest {
        val repository = SourceStateRepository(InMemorySourceStateDao())
        val unreadableTransport = ZLibraryTransport { request ->
            zLibraryResponse(
                request.url,
                body = """<html><body><div id="searchResultBox"><z-bookcard></z-bookcard></div></body></html>""",
            )
        }
        val adapter = ZLibrarySourceAdapter(
            mirrorSource = ZLibraryMirrorSource { listOf(zLibraryMirror("https://z-lib.gd")) },
            httpClientProvider = zLibraryHttpClientProvider(unreadableTransport),
            sourceStateRepository = repository,
        )
        val registry = SourceRegistry(setOf(adapter), repository)
        val pipeline = SearchPipeline(
            registry = registry,
            orchestrator = SearchOrchestrator(registry, SearchConcurrencyGate(), SourceIdHostResolver()),
            cache = SearchCache(Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)),
            sourceStateRepository = repository,
        )

        val updates = pipeline.search(SearchRequest(query = "dune")).toList()

        assertEquals(
            listOf(
                SearchUpdate.SourceStatus(SourceId.ZLIBRARY, SourceSearchStatus.Searching),
                SearchUpdate.SourceStatus(SourceId.ZLIBRARY, SourceSearchStatus.Degraded),
                SearchUpdate.SourceStatus(SourceId.ZLIBRARY, SourceSearchStatus.Done),
                SearchUpdate.Complete,
            ),
            updates,
        )
        assertEquals(
            SourceHealth.DEGRADED,
            repository.getAll().single { it.sourceId == SourceId.ZLIBRARY }.healthStatus,
        )
    }

    @Test
    fun aGenuinelyEmptyZLibraryPageIsDoneRatherThanDegraded() = runTest {
        val repository = SourceStateRepository(InMemorySourceStateDao())
        val emptyTransport = ZLibraryTransport { request ->
            zLibraryResponse(
                request.url,
                body = """<html><body><div id="searchResultBox"></div></body></html>""",
            )
        }
        val adapter = ZLibrarySourceAdapter(
            mirrorSource = ZLibraryMirrorSource { listOf(zLibraryMirror("https://z-lib.gd")) },
            httpClientProvider = zLibraryHttpClientProvider(emptyTransport),
            sourceStateRepository = repository,
        )
        val registry = SourceRegistry(setOf(adapter), repository)
        val pipeline = SearchPipeline(
            registry = registry,
            orchestrator = SearchOrchestrator(registry, SearchConcurrencyGate(), SourceIdHostResolver()),
            cache = SearchCache(Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)),
            sourceStateRepository = repository,
        )

        val updates = pipeline.search(SearchRequest(query = "dune")).toList()

        assertEquals(
            listOf(
                SearchUpdate.SourceStatus(SourceId.ZLIBRARY, SourceSearchStatus.Searching),
                SearchUpdate.SourceStatus(SourceId.ZLIBRARY, SourceSearchStatus.Done),
                SearchUpdate.Complete,
            ),
            updates,
        )
        assertEquals(
            SourceHealth.UNKNOWN,
            repository.getAll().single { it.sourceId == SourceId.ZLIBRARY }.healthStatus,
        )
    }
}
