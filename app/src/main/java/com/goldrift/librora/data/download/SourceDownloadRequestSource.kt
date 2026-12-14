package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LibraryFilename
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxStartOutcome
import com.goldrift.librora.domain.library.AssetMergeRepository
import com.goldrift.librora.domain.library.IncomingAsset
import com.goldrift.librora.domain.library.MergeOutcome
import com.goldrift.librora.domain.library.SourceOccurrence
import kotlinx.coroutines.withTimeoutOrNull

/** What a source-backed HTTP job resolved to, or why it could not. */
internal sealed interface SourceDownloadResolution {
    data class Resolved(
        val asset: Asset,
        val work: Work,
        val download: SourceResolution.Download,
        val sourceRef: String,
    ) : SourceDownloadResolution

    /** The source serves torrents only; the caller promotes the asset and starts TorBox. */
    data class Torrent(
        val asset: Asset,
        val work: Work,
        val source: AssetSource,
        val torrent: SourceResolution.Torrent,
    ) : SourceDownloadResolution

    /** A user-safe [code] and [message] for the job; no adapter text travels through it. */
    data class Unavailable(val code: String, val message: String) : SourceDownloadResolution
}

/**
 * Resolves an HTTP job from the library rows it already has: the asset, its primary source
 * occurrence and the adapter for that source. Shared by the request source and the link refresher
 * so both map failures the same way.
 *
 * An adapter reason is never passed on: it can quote the page URL or its query string, and nothing
 * like that belongs in `DownloadJob.errorMessage`.
 */
internal class SourceDownloadResolver(
    private val database: LibroraDatabase,
    private val registry: SourceRegistry,
) {
    suspend fun resolve(job: DownloadJob): SourceDownloadResolution {
        val asset = database.assetDao().getById(job.assetId)
            ?: return unavailable(ASSET_MISSING_CODE, ASSET_MISSING_MESSAGE)
        val work = database.workDao().getById(asset.workId)
            ?: return unavailable(ASSET_MISSING_CODE, ASSET_MISSING_MESSAGE)
        val source = database.assetSourceDao().getByAssetId(asset.id).firstOrNull { it.isPrimary }
            ?: return unavailable(NO_PRIMARY_CODE, NO_PRIMARY_MESSAGE)
        val target = resolutionTarget(source)
            ?: return unavailable(NO_PAGE_CODE, NO_PAGE_MESSAGE)
        val adapter = registry.find(source.sourceId)
            ?: return unavailable(SOURCE_UNAVAILABLE_CODE, SOURCE_UNAVAILABLE_MESSAGE)
        if (!adapter.supports(SourceCapability.DOWNLOAD)) {
            // A torrent-only audiobook source (AudiobookBay) has no direct link to offer:
            // resolve its magnet instead, and let the caller hand the job to TorBox.
            if (asset.mediaType == MediaType.AUDIOBOOK &&
                adapter.supports(SourceCapability.TORRENT)
            ) {
                return resolveTorrent(asset, work, source, adapter, target)
            }
            return unavailable(NO_DOWNLOAD_CODE, NO_DOWNLOAD_MESSAGE)
        }

        // A source that never answers must fail the job, not hold RESOLVING open for ever.
        val result = withTimeoutOrNull(RESOLVE_TIMEOUT_MILLIS) {
            adapter.resolveDownload(target)
        } ?: return unavailable(TIMEOUT_CODE, TIMEOUT_MESSAGE)

        return when (result) {
            is SourceResult.Resolved -> when (val resolution = result.resolution) {
                is SourceResolution.Download ->
                    SourceDownloadResolution.Resolved(asset, work, resolution, source.sourceRef)

                is SourceResolution.Torrent -> unavailable(UNEXPECTED_CODE, UNEXPECTED_MESSAGE)
            }

            else -> failureOf(result)
        }
    }

    private suspend fun resolveTorrent(
        asset: Asset,
        work: Work,
        source: AssetSource,
        adapter: SourceAdapter,
        target: SourceResolutionTarget,
    ): SourceDownloadResolution {
        val result = withTimeoutOrNull(RESOLVE_TIMEOUT_MILLIS) {
            adapter.resolveTorrent(target)
        } ?: return unavailable(TIMEOUT_CODE, TIMEOUT_MESSAGE)
        return when (result) {
            is SourceResult.Resolved -> when (val resolution = result.resolution) {
                is SourceResolution.Torrent ->
                    SourceDownloadResolution.Torrent(asset, work, source, resolution)

                is SourceResolution.Download -> unavailable(UNEXPECTED_CODE, UNEXPECTED_MESSAGE)
            }

            else -> failureOf(result)
        }
    }

    // Resolution failures never echo adapter text: it can quote the page URL or its query.
    private fun failureOf(result: SourceResult): SourceDownloadResolution =
        when (result) {
            is SourceResult.Blocked -> unavailable(BLOCKED_CODE, BLOCKED_MESSAGE)
            is SourceResult.RateLimited -> unavailable(RATE_LIMITED_CODE, RATE_LIMITED_MESSAGE)
            is SourceResult.Refused -> unavailable(REFUSED_CODE, REFUSED_MESSAGE)
            is SourceResult.Error -> unavailable(ERROR_CODE, ERROR_MESSAGE)
            // A resolution answers with a link or a failure; a list result carries neither.
            is SourceResult.Success, SourceResult.Empty, is SourceResult.Resolved ->
                unavailable(UNEXPECTED_CODE, UNEXPECTED_MESSAGE)
        }

    private fun resolutionTarget(source: AssetSource): SourceResolutionTarget? {
        // A row with no page URL or no reference cannot name a fetchable document.
        val sourceUrl = source.sourceUrl?.takeIf { it.isNotBlank() } ?: return null
        if (source.sourceRef.isBlank()) return null
        return SourceResolutionTarget(source.sourceRef, sourceUrl)
    }

    private fun unavailable(code: String, message: String): SourceDownloadResolution =
        SourceDownloadResolution.Unavailable(code, message)

    internal companion object {
        const val RESOLVE_TIMEOUT_MILLIS = 45_000L

        const val TIMEOUT_CODE = "SOURCE_TIMEOUT"
        const val TIMEOUT_MESSAGE = "The source took too long to hand over the file."
        const val ASSET_MISSING_CODE = "SOURCE_ASSET_MISSING"
        const val ASSET_MISSING_MESSAGE = "This download no longer points at a library file."
        const val NO_PRIMARY_CODE = "SOURCE_NO_PRIMARY"
        const val NO_PRIMARY_MESSAGE = "This download has no source to resolve the file from."
        const val NO_PAGE_CODE = "SOURCE_NO_PAGE"
        const val NO_PAGE_MESSAGE = "This download has no source page to resolve from."
        const val SOURCE_UNAVAILABLE_CODE = "SOURCE_UNAVAILABLE"
        const val SOURCE_UNAVAILABLE_MESSAGE = "The source for this download is not available."
        const val NO_DOWNLOAD_CODE = "SOURCE_NO_DOWNLOAD"
        const val NO_DOWNLOAD_MESSAGE = "This source cannot provide a download link."
        const val UNEXPECTED_CODE = "SOURCE_UNEXPECTED"
        const val UNEXPECTED_MESSAGE = "The source answered with the wrong kind of link."
        const val BLOCKED_CODE = "SOURCE_BLOCKED"
        const val BLOCKED_MESSAGE =
            "The source asked for a human check before it hands over the file."
        const val RATE_LIMITED_CODE = "SOURCE_RATE_LIMITED"
        const val RATE_LIMITED_MESSAGE = "The source is rate limiting requests. Try again later."
        const val REFUSED_CODE = "SOURCE_REFUSED"
        const val REFUSED_MESSAGE = "The source refused to hand over this file."
        const val ERROR_CODE = "SOURCE_ERROR"
        const val ERROR_MESSAGE = "The source could not provide the file."
    }
}

/**
 * Turns an HTTP job into one device request by resolving the file link from the source page. The
 * link is a signed handle, so it is resolved per run and never persisted.
 *
 * The caller's `size` is ignored: the only size this path trusts is the exact byte count the source
 * page publishes, never a rounded display figure and never the asset row.
 */
class SourceDownloadRequestSource internal constructor(
    private val resolver: SourceDownloadResolver,
    private val database: LibroraDatabase,
    private val torbox: TorBoxJobManager,
    private val assets: AssetMergeRepository,
    private val now: () -> Long = { System.currentTimeMillis() },
) : DownloadRequestSource {
    private val jobs = database.downloadJobDao()

    override suspend fun request(job: DownloadJob, size: Long?): DownloadRequest? {
        if (job.kind != DownloadKind.HTTP) return null
        return when (val resolution = resolver.resolve(job)) {
            is SourceDownloadResolution.Resolved -> DownloadRequest(
                jobId = job.id,
                link = resolution.download.url,
                fileName = LibraryFilename.create(
                    author = resolution.work.author,
                    title = resolution.work.title,
                    year = resolution.work.year,
                    extension = resolution.asset.format.storageValue,
                    // A provisional asset is named by its source reference, not a job id.
                    hash = resolution.asset.canonicalHashValue ?: resolution.sourceRef,
                ),
                // Only an exact figure the page published is a promise the verifier can hold; a
                // display size such as "1.85 MB" would fail a good file as a size mismatch.
                expectedSize = resolution.download.sizeBytes,
                headers = resolution.download.headers,
            )

            // A torrent-only source queued as a direct link (added before its hash was
            // resolved) is handed to TorBox here, so retrying it works.
            is SourceDownloadResolution.Torrent -> convert(job, resolution)

            // A job nothing can serve would otherwise be retried for ever, so it is failed here.
            is SourceDownloadResolution.Unavailable ->
                failed(job, resolution.code, resolution.message)
        }
    }

    // Promotes the provisional asset to its BTIH key and starts the torrent job that replaces
    // this HTTP row. Null in every outcome: a started torrent is served by its own job row,
    // and a refused conversion fails this row so it stays retryable.
    private suspend fun convert(
        job: DownloadJob,
        resolution: SourceDownloadResolution.Torrent,
    ): DownloadRequest? {
        val assetId = promotedAssetId(resolution)
            ?: return failed(
                job,
                SourceDownloadResolver.ERROR_CODE,
                SourceDownloadResolver.ERROR_MESSAGE,
            )
        return when (
            torbox.startBtihDownload(
                assetId,
                resolution.torrent.infoHash,
                resolution.work.title,
                resolution.torrent.magnetUri,
                now = now(),
            )
        ) {
            is TorBoxStartOutcome.Started, is TorBoxStartOutcome.Queued,
            is TorBoxStartOutcome.Failed -> {
                jobs.deleteById(job.id)
                null
            }

            // No key yet: no TorBox job exists, so this row fails as before and a retry
            // after saving a key converts it for real.
            is TorBoxStartOutcome.MagnetOnly -> failed(
                job,
                SourceDownloadResolver.NO_DOWNLOAD_CODE,
                SourceDownloadResolver.NO_DOWNLOAD_MESSAGE,
            )
        }
    }

    private suspend fun promotedAssetId(resolution: SourceDownloadResolution.Torrent): String? {
        val key = try {
            ContentKey.btih(resolution.asset.mediaType, resolution.torrent.infoHash)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (resolution.asset.contentKey == key.value) return resolution.asset.id
        val source = resolution.source
        return when (
            val outcome = assets.insertOrMerge(
                incoming = IncomingAsset(
                    workId = resolution.asset.workId,
                    mediaType = resolution.asset.mediaType,
                    format = resolution.asset.format,
                    canonicalHashType = HashType.BTIH,
                    canonicalHashValue = key.infoHash,
                    contentKey = key,
                ),
                occurrence = SourceOccurrence(
                    sourceId = source.sourceId,
                    sourceRef = source.sourceRef,
                    hashType = source.hashType,
                    hashValue = source.hashValue,
                    sourceUrl = source.sourceUrl,
                ),
                provisionalAssetId = resolution.asset.id,
                now = now(),
            )
        ) {
            is MergeOutcome.Inserted -> outcome.assetId
            is MergeOutcome.Merged -> outcome.canonicalAssetId
            is MergeOutcome.Promoted -> outcome.assetId
            is MergeOutcome.Kept -> outcome.assetId
            is MergeOutcome.Refused -> null
        }
    }

    private suspend fun failed(job: DownloadJob, code: String, message: String): DownloadRequest? {
        jobs.upsert(
            job.copy(
                state = DownloadState.FAILED,
                errorCode = code,
                errorMessage = Redactor.redactText(message),
                nextAttemptAt = null,
                updatedAt = now(),
            ),
        )
        return null
    }
}
