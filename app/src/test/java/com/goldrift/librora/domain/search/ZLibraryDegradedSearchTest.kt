package com.goldrift.librora.domain.search

import android.app.Application
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.data.extensions.FakeSeedTransport
import com.goldrift.librora.data.extensions.seedExtensionAdapter
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.healthStatus
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Proves the degraded verdict survives the real (seed extension) Z-Library adapter, so the
 * search screen can report an unreadable page instead of claiming the source found nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ZLibraryDegradedSearchTest {
    @Test
    fun anUnreadableZLibraryPageReachesTheCallerAsDegraded() = runBlocking {
        val repository = SourceStateRepository(FakeSourceStateDao(emptyList()))
        val transport = FakeSeedTransport { request ->
            HttpResponse(
                request.url, 200, emptyMap(),
                """<html><body><div id="searchResultBox"><z-bookcard></z-bookcard></div></body></html>""",
            )
        }
        val adapter = seedExtensionAdapter(SourceId.ZLIBRARY, transport)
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
        Unit
    }

    @Test
    fun aGenuinelyEmptyZLibraryPageIsDoneRatherThanDegraded() = runBlocking {
        val repository = SourceStateRepository(FakeSourceStateDao(emptyList()))
        val transport = FakeSeedTransport { request ->
            HttpResponse(
                request.url, 200, emptyMap(),
                """<html><body><div id="searchResultBox"></div></body></html>""",
            )
        }
        val adapter = seedExtensionAdapter(SourceId.ZLIBRARY, transport)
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
        Unit
    }
}
