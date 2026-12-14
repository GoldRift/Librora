package com.goldrift.librora.domain.library

import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MagnetUri
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.DownloadRefusal
import com.goldrift.librora.data.download.DownloadStart
import com.goldrift.librora.data.download.DownloadStartResult
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxStartOutcome
import com.goldrift.librora.domain.search.SearchResult
import java.net.URI
import java.net.URISyntaxException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withTimeoutOrNull

sealed interface AddOutcome {
    /** Library rows written and a job queued. */
    data class Queued(val kind: DownloadKind, val jobId: String? = null) : AddOutcome

    /**
     * Library rows written, no job created: either the torrent has no TorBox key, so [magnet] is
     * offered instead, or the device refused a slot for [refusal].
     */
    data class Remote(
        val magnet: String? = null,
        val refusal: DownloadRefusal? = null,
    ) : AddOutcome

    /** Nothing was written: no Work, no Asset, no AssetSource, no DownloadJob. */
    data class Refused(val reason: AddRefusal) : AddOutcome
}

enum class AddRefusal { NO_OCCURRENCE, SOURCE_UNAVAILABLE, MISSING_FORMAT, MERGE_REFUSED, UNRESOLVED_TORRENT }

/**
 * The narrow add seam a screen depends on. The one production implementation is [AddToLibrary]; a
 * caller that only adds a search result needs no database, download or TorBox dependency for it.
 */
fun interface LibraryAdd {
    suspend fun add(result: SearchResult): AddOutcome
}

/**
 * The one seam between a search result and the library. It writes through
 * [AssetMergeRepository.insertOrMerge] so a hash that is already held merges instead of
 * duplicating, then hands the asset to the download path that its source can serve.
 *
 * It starts no foreground service and touches no notification: the caller owns starting the
 * service for the [AddOutcome.Queued.jobId] it returns.
 */
@Singleton
class AddToLibrary @Inject constructor(
    private val database: LibroraDatabase,
    private val assets: AssetMergeRepository,
    private val registry: SourceRegistry,
    private val downloads: DownloadController,
    private val torbox: TorBoxJobManager,
    private val now: () -> Long = { System.currentTimeMillis() },
) : LibraryAdd {
    override suspend fun add(result: SearchResult): AddOutcome {
        val occurrence = result.occurrences.firstOrNull { it.isPrimary }
            ?: return AddOutcome.Refused(AddRefusal.NO_OCCURRENCE)
        var item = occurrence.item
        val adapter = registry.find(item.sourceId)
            ?: return AddOutcome.Refused(AddRefusal.SOURCE_UNAVAILABLE)
        // A format is never invented: a download writes the library filename from it.
        val format = item.format ?: return AddOutcome.Refused(AddRefusal.MISSING_FORMAT)
        // A search card for a torrent-only source carries no hash yet; resolve it from the
        // detail page now, or the download would be queued as a direct link the source
        // cannot serve.
        item = resolveTorrentItem(adapter, item)
            ?: return AddOutcome.Refused(AddRefusal.UNRESOLVED_TORRENT)

        val heldWorkId = database.assetDao().getByContentKey(item.contentKey.value)?.workId
        val createdWorkId = heldWorkId ?: UUID.randomUUID().toString().also { workId ->
            database.workDao().insert(
                Work(
                    id = workId,
                    title = Redactor.redactText(item.title),
                    author = item.author?.let { Redactor.redactText(it) },
                    description = item.description?.let { Redactor.redactText(it) },
                    coverUrl = item.coverUrl?.let { Redactor.redactText(it) },
                    language = item.language?.let { Redactor.redactText(it) },
                    year = item.year,
                    publisher = item.publisher?.let { Redactor.redactText(it) },
                    metadataSource = Redactor.redactText(item.sourceId.value),
                    createdAt = now(),
                    updatedAt = now(),
                ),
            )
        }

        val merge = assets.insertOrMerge(
            incoming = IncomingAsset(
                workId = createdWorkId,
                mediaType = item.mediaType,
                format = format,
                canonicalHashType = item.hashType,
                canonicalHashValue = item.hashValue,
                contentKey = item.contentKey,
            ),
            occurrence = SourceOccurrence(
                sourceId = item.sourceId,
                sourceRef = item.sourceRef,
                hashType = item.hashType,
                hashValue = item.hashValue,
                sourceUrl = item.sourceUrl,
            ),
        )

        val assetId = when (merge) {
            is MergeOutcome.Inserted -> merge.assetId
            is MergeOutcome.Merged -> merge.canonicalAssetId
            is MergeOutcome.Promoted -> merge.assetId
            is MergeOutcome.Kept -> merge.assetId
            is MergeOutcome.Refused -> {
                // A refusal writes nothing, so the Work row above is the only write left to undo.
                // A well-formed item never reaches this branch.
                if (heldWorkId == null) database.workDao().deleteById(createdWorkId)
                return AddOutcome.Refused(AddRefusal.MERGE_REFUSED)
            }
        }

        return startDownload(assetId, item)
    }

    private suspend fun resolveTorrentItem(adapter: SourceAdapter, item: SourceItem): SourceItem? {
        if (item.mediaType != MediaType.AUDIOBOOK || item.hashType != HashType.NONE) return item
        if (!adapter.supports(SourceCapability.TORRENT) || adapter.supports(SourceCapability.DOWNLOAD)) {
            return item
        }
        val result = withTimeoutOrNull(RESOLVE_TORRENT_TIMEOUT_MILLIS) {
            adapter.resolveTorrent(SourceResolutionTarget(item.sourceRef, item.sourceUrl))
        } ?: return null
        val torrent = (result as? SourceResult.Resolved)?.resolution as? SourceResolution.Torrent
            ?: return null
        return item.copy(hashType = HashType.BTIH, hashValue = torrent.infoHash)
    }

    private suspend fun startDownload(assetId: String, item: SourceItem): AddOutcome {
        if (item.mediaType == MediaType.AUDIOBOOK && item.hashType == HashType.BTIH) {
            val infoHash = requireNotNull(item.hashValue) { "A BTIH item carries its info hash" }
            val magnet = requireNotNull(MagnetUri.btih(infoHash, item.title)) {
                "A BTIH item carries a 40-hex hash"
            }
            val started = torbox.startBtihDownload(assetId, infoHash, item.title, magnet)
            return when (started) {
                is TorBoxStartOutcome.MagnetOnly -> AddOutcome.Remote(magnet = started.magnet)
                is TorBoxStartOutcome.Started -> AddOutcome.Queued(DownloadKind.TORBOX, started.job.id)
                is TorBoxStartOutcome.Queued -> AddOutcome.Queued(DownloadKind.TORBOX, started.job.id)
                is TorBoxStartOutcome.Failed -> AddOutcome.Remote(magnet = magnet)
            }
        }

        val started = downloads.start(
            DownloadStart(assetId = assetId, host = hostOf(item.sourceUrl), kind = DownloadKind.HTTP),
        )
        return when (started) {
            is DownloadStartResult.Queued -> AddOutcome.Queued(DownloadKind.HTTP, started.job.id)
            is DownloadStartResult.Refused -> AddOutcome.Remote(refusal = started.reason)
        }
    }

    private companion object {
        const val RESOLVE_TORRENT_TIMEOUT_MILLIS = 45_000L
    }

    /** Only the host reaches the queue; the page URL itself is never persisted here. */
    private fun hostOf(url: String): String? = try {
        URI(url).host
    } catch (_: URISyntaxException) {
        null
    }
}
