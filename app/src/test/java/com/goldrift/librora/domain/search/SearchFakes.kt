package com.goldrift.librora.domain.search

import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.SourceStateDao
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.FilterDimension
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.SourceStateRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal fun searchRegistry(
    vararg adapters: SourceAdapter,
    disabled: Set<SourceId> = emptySet(),
): SourceRegistry = SourceRegistry(
    adapters.toSet(),
    SourceStateRepository(
        FakeSourceStateDao(disabled.map { SourceState(sourceId = it, enabled = false) }),
    ),
)

internal fun searchItem(sourceId: SourceId, title: String, author: String? = null): SourceItem =
    SourceItem(
        sourceId = sourceId,
        sourceRef = "ref-" + title.replace(' ', '-'),
        sourceUrl = "https://example.invalid/$title",
        title = title,
        author = author,
        mediaType = MediaType.EBOOK,
        format = AssetFormat.EPUB,
        hashType = HashType.NONE,
    )

internal fun md5Item(
    sourceId: SourceId,
    md5: String,
    sourceRef: String = md5,
    title: String = "Dune",
    author: String? = "Frank Herbert",
    mediaType: MediaType = MediaType.EBOOK,
    format: AssetFormat = if (mediaType == MediaType.EBOOK) AssetFormat.EPUB else AssetFormat.M4B,
    sourceUrl: String = "https://example.invalid/$sourceRef",
    sizeBytes: Long? = 1_048_576,
): SourceItem = SourceItem(
    sourceId = sourceId,
    sourceRef = sourceRef,
    sourceUrl = sourceUrl,
    title = title,
    author = author,
    mediaType = mediaType,
    format = format,
    sizeBytes = sizeBytes,
    hashType = HashType.MD5,
    hashValue = md5,
)

internal class FakeSearchAdapter(
    override val sourceId: SourceId,
    override val searchFilterDimensions: Set<FilterDimension> = emptySet(),
    private val declaredCapabilities: Set<SourceCapability> =
        setOf(SourceCapability.SEARCH, SourceCapability.DETAIL),
    private val detailRespond: suspend (SourceItem) -> SourceResult = { SourceResult.Empty },
    private val torrentRespond: suspend (SourceResolutionTarget) -> SourceResult =
        { SourceResult.Refused("this fake does not resolve torrents") },
    private val respond: suspend (SourceSearchRequest) -> SourceResult,
) : SourceAdapter {
    override val capabilities: Set<SourceCapability> = declaredCapabilities

    val requests = mutableListOf<SourceSearchRequest>()
    val detailRequests = mutableListOf<SourceItem>()

    var completed: Boolean = false
        private set

    var cancelled: Boolean = false
        private set

    override suspend fun search(request: SourceSearchRequest): SourceResult {
        requests += request
        try {
            return respond(request).also { completed = true }
        } catch (cancellation: CancellationException) {
            cancelled = true
            throw cancellation
        }
    }

    override suspend fun detail(item: SourceItem): SourceResult {
        detailRequests += item
        return detailRespond(item)
    }

    val torrentTargets = mutableListOf<SourceResolutionTarget>()

    override suspend fun resolveTorrent(target: SourceResolutionTarget): SourceResult {
        torrentTargets += target
        return torrentRespond(target)
    }
}

internal class FakeSourceStateDao(initial: List<SourceState>) : SourceStateDao {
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

/** Drives time by hand so expiry is proven from the injected clock instead of a real wait. */
internal class MutableClock(
    private var now: Instant = Instant.parse("2026-02-01T12:00:00Z"),
) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now

    fun advanceBy(duration: Duration) {
        now = now.plus(duration)
    }
}
