package com.goldrift.librora.data.sources

import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.SourceStateDao
import com.goldrift.librora.core.model.SourceId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceRegistryTest {
    @Test
    fun emptyAdapterSetIsValid() = runBlocking {
        val registry = registry()

        assertEquals(emptyList<SourceAdapter>(), registry.all())
        assertEquals(emptyList<SourceAdapter>(), registry.enabled())
        assertNull(registry.find(SourceId.LIBGEN))
    }

    @Test
    fun resolvesAdaptersBySourceIdInDeclarationOrder() {
        val libgen = FakeAdapter(SourceId.LIBGEN)
        val annas = FakeAdapter(SourceId.ANNAS)
        val registry = SourceRegistry(setOf(libgen, annas), repository())

        assertSame(libgen, registry.find(SourceId.LIBGEN))
        assertSame(annas, registry.find(SourceId.ANNAS))
        assertNull(registry.find(SourceId.WELIB))
        assertEquals(listOf(libgen, annas), registry.all())
    }

    @Test
    fun duplicateSourceIdsFailFast() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            SourceRegistry(
                setOf(FakeAdapter(SourceId.LIBGEN), FakeAdapter(SourceId.LIBGEN)),
                repository(),
            )
        }

        assertTrue(error.message.orEmpty().contains("LIBGEN"))
    }

    @Test
    fun enabledFiltersUsingTheSourceStateRepository() = runBlocking {
        val annas = FakeAdapter(SourceId.ANNAS)
        val libgen = FakeAdapter(SourceId.LIBGEN)
        val zlibrary = FakeAdapter(SourceId.ZLIBRARY)
        val registry = SourceRegistry(
            setOf(annas, libgen, zlibrary),
            repository(
                SourceState(sourceId = SourceId.ANNAS, enabled = true),
                SourceState(sourceId = SourceId.LIBGEN, enabled = false),
                SourceState(sourceId = SourceId.ZLIBRARY, enabled = false),
                SourceState(sourceId = SourceId.ABB, enabled = true),
            ),
        )

        assertEquals(listOf(annas), registry.enabled())
    }

    @Test
    fun enabledDefaultsToEveryRegisteredAdapterWithoutStoredState() = runBlocking {
        val annas = FakeAdapter(SourceId.ANNAS)
        val libgen = FakeAdapter(SourceId.LIBGEN)
        val registry = SourceRegistry(setOf(annas, libgen), repository())

        assertEquals(listOf(libgen, annas), registry.enabled())
    }

    @Test
    fun adaptersReportTheirDeclaredCapabilities() {
        val adapter = FakeAdapter(SourceId.LIBGEN)

        assertTrue(adapter.supports(SourceCapability.SEARCH))
        assertTrue(adapter.supports(SourceCapability.DETAIL))
        assertEquals(false, adapter.supports(SourceCapability.DOWNLOAD))
        assertEquals(false, adapter.supports(SourceCapability.TORRENT))
        assertEquals(false, adapter.supports(SourceCapability.CHALLENGE_WEBVIEW))
    }

    private fun registry(): SourceRegistry = SourceRegistry(emptySet(), repository())

    private fun repository(vararg states: SourceState): SourceStateRepository =
        SourceStateRepository(FakeSourceStateDao(states.toList()))

    private class FakeAdapter(
        override val sourceId: SourceId,
    ) : SourceAdapter {
        override val capabilities: Set<SourceCapability> =
            setOf(SourceCapability.SEARCH, SourceCapability.DETAIL)

        override suspend fun search(request: SourceSearchRequest): SourceResult = SourceResult.Empty

        override suspend fun detail(item: SourceItem): SourceResult = SourceResult.Empty
    }

    private class FakeSourceStateDao(initial: List<SourceState>) : SourceStateDao {
        private val rows = initial.associateBy { it.sourceId }.toMutableMap()

        override suspend fun insert(state: SourceState) {
            check(rows.put(state.sourceId, state) == null) { "Duplicate ${state.sourceId}" }
        }

        override suspend fun upsert(state: SourceState) {
            rows[state.sourceId] = state
        }

        override suspend fun update(state: SourceState) {
            rows[state.sourceId] = state
        }

        override suspend fun deleteById(sourceId: SourceId) {
            rows.remove(sourceId)
        }

        override suspend fun getById(sourceId: SourceId): SourceState? = rows[sourceId]

        override suspend fun getAll(): List<SourceState> = rows.values.sortedBy { it.sourceId.value }

        override fun observeAll(): Flow<List<SourceState>> = flowOf(rows.values.sortedBy { it.sourceId.value })
    }
}
