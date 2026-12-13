package com.goldrift.librora.domain.library

import androidx.room.withTransaction
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.security.Redactor
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The canonical hash persisted on the Asset is always derived from [contentKey];
 * caller hash fields are not trusted.
 */
data class IncomingAsset(
    val workId: String,
    val mediaType: MediaType,
    val format: AssetFormat,
    val canonicalHashType: HashType,
    val canonicalHashValue: String?,
    val contentKey: ContentKey,
)

data class SourceOccurrence(
    val sourceId: SourceId,
    val sourceRef: String,
    val hashType: HashType,
    val hashValue: String?,
    val sourceUrl: String? = null,
)

sealed interface MergeOutcome {
    data class Inserted(val assetId: String) : MergeOutcome

    data class Merged(
        val canonicalAssetId: String,
        val removedAssetId: String? = null,
        val keptJobId: String? = null,
    ) : MergeOutcome

    data class Promoted(val assetId: String, val contentKey: String) : MergeOutcome

    data class Kept(
        val assetId: String,
        val contentKey: String,
        val jobId: String? = null,
    ) : MergeOutcome

    data class Refused(val reason: MergeRefusal) : MergeOutcome
}

enum class MergeRefusal {
    MEDIA_TYPE_MISMATCH,
    ASSET_NOT_FOUND,
    NOT_PROVISIONAL,
    NOT_AUDIOBOOK,
    NOT_BTIH,
    INVALID_HASH,
    SELECTION_LOCKED,
}

/**
 * The single seam for insert-or-merge, Z-Library reconciliation and BTIH file promotion.
 * Each operation runs in one Room transaction; a refusal returns before any write.
 */
@Singleton
class AssetMergeRepository @Inject constructor(
    private val database: LibroraDatabase,
) {
    private val assetDao = database.assetDao()
    private val assetSourceDao = database.assetSourceDao()
    private val downloadJobDao = database.downloadJobDao()
    private val tagDao = database.tagDao()

    suspend fun insertOrMerge(
        incoming: IncomingAsset,
        occurrence: SourceOccurrence,
        provisionalAssetId: String? = null,
        now: Long = System.currentTimeMillis(),
    ): MergeOutcome {
        if (incoming.mediaType != incoming.contentKey.mediaType) {
            return MergeOutcome.Refused(MergeRefusal.MEDIA_TYPE_MISMATCH)
        }

        return database.withTransaction {
            val canonical = assetDao.getByContentKey(incoming.contentKey.value)
            if (canonical == null) {
                val provisional = provisionalAssetId?.let { assetDao.getById(it) }
                if (provisionalAssetId != null) {
                    if (provisional == null) {
                        return@withTransaction MergeOutcome.Refused(MergeRefusal.ASSET_NOT_FOUND)
                    }
                    if (parseContentKey(provisional.contentKey) !is ContentKey.Provisional) {
                        return@withTransaction MergeOutcome.Refused(MergeRefusal.NOT_PROVISIONAL)
                    }
                    if (provisional.mediaType != incoming.mediaType) {
                        return@withTransaction MergeOutcome.Refused(MergeRefusal.MEDIA_TYPE_MISMATCH)
                    }
                    val (hashType, hashValue) = canonicalHash(incoming.contentKey)
                    assetDao.update(
                        provisional.copy(
                            contentKey = incoming.contentKey.value,
                            canonicalHashType = hashType,
                            canonicalHashValue = hashValue,
                            updatedAt = now,
                        ),
                    )
                    moveTags(incoming.workId, provisional.workId)
                    attachOccurrence(provisional.id, occurrence, now)
                    ensurePrimary(provisional.id)
                    return@withTransaction MergeOutcome.Promoted(provisional.id, incoming.contentKey.value)
                }

                val assetId = UUID.randomUUID().toString()
                val (hashType, hashValue) = canonicalHash(incoming.contentKey)
                assetDao.insert(
                    Asset(
                        id = assetId,
                        workId = incoming.workId,
                        mediaType = incoming.mediaType,
                        format = incoming.format,
                        canonicalHashType = hashType,
                        canonicalHashValue = hashValue,
                        contentKey = incoming.contentKey.value,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                insertOccurrence(assetId, occurrence, now, isPrimary = true)
                return@withTransaction MergeOutcome.Inserted(assetId)
            }

            if (canonical.mediaType != incoming.mediaType) {
                return@withTransaction MergeOutcome.Refused(MergeRefusal.MEDIA_TYPE_MISMATCH)
            }

            val provisional = provisionalAssetId?.let { assetDao.getById(it) }
            if (provisionalAssetId != null && provisional == null) {
                return@withTransaction MergeOutcome.Refused(MergeRefusal.ASSET_NOT_FOUND)
            }
            if (provisional != null &&
                parseContentKey(provisional.contentKey) !is ContentKey.Provisional
            ) {
                return@withTransaction MergeOutcome.Refused(MergeRefusal.NOT_PROVISIONAL)
            }
            if (provisional != null && provisional.id != canonical.id &&
                provisional.mediaType != canonical.mediaType
            ) {
                return@withTransaction MergeOutcome.Refused(MergeRefusal.MEDIA_TYPE_MISMATCH)
            }

            attachOccurrence(canonical.id, occurrence, now)
            moveTags(incoming.workId, canonical.workId)

            if (provisional != null && provisional.id != canonical.id) {
                val keptJobId = foldInto(canonical.id, provisional, now)
                MergeOutcome.Merged(canonical.id, provisional.id, keptJobId)
            } else {
                ensurePrimary(canonical.id)
                MergeOutcome.Merged(canonical.id)
            }
        }
    }

    suspend fun reconcileZLibrary(
        provisionalAssetId: String,
        md5: String,
        now: Long = System.currentTimeMillis(),
    ): MergeOutcome = database.withTransaction {
        val provisional = assetDao.getById(provisionalAssetId)
            ?: return@withTransaction MergeOutcome.Refused(MergeRefusal.ASSET_NOT_FOUND)

        val parsed = parseContentKey(provisional.contentKey)
        if (parsed !is ContentKey.Provisional || parsed.source != SourceId.ZLIBRARY) {
            return@withTransaction MergeOutcome.Refused(MergeRefusal.NOT_PROVISIONAL)
        }
        if (provisional.mediaType != parsed.mediaType) {
            return@withTransaction MergeOutcome.Refused(MergeRefusal.MEDIA_TYPE_MISMATCH)
        }

        val target = try {
            ContentKey.md5(parsed.mediaType, md5)
        } catch (exception: IllegalArgumentException) {
            return@withTransaction MergeOutcome.Refused(MergeRefusal.INVALID_HASH)
        }
        val canonical = assetDao.getByContentKey(target.value)
        if (canonical != null && canonical.id != provisional.id) {
            if (canonical.mediaType != provisional.mediaType) {
                return@withTransaction MergeOutcome.Refused(MergeRefusal.MEDIA_TYPE_MISMATCH)
            }
            val updatedCanonical = canonical.copy(
                canonicalHashType = HashType.MD5,
                canonicalHashValue = target.md5,
                fileMd5 = target.md5,
                updatedAt = now,
            )
            assetDao.update(updatedCanonical)
            val keptJobId = foldInto(updatedCanonical.id, provisional, now)
            return@withTransaction MergeOutcome.Merged(canonical.id, provisional.id, keptJobId)
        }

        assetDao.update(
            provisional.copy(
                contentKey = target.value,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = target.md5,
                fileMd5 = target.md5,
                updatedAt = now,
            ),
        )
        MergeOutcome.Promoted(provisional.id, target.value)
    }

    suspend fun promoteBtihSelection(
        assetId: String,
        fileId: Long,
        multiFileTorrent: Boolean,
        now: Long = System.currentTimeMillis(),
    ): MergeOutcome = database.withTransaction {
        val asset = assetDao.getById(assetId)
            ?: return@withTransaction MergeOutcome.Refused(MergeRefusal.ASSET_NOT_FOUND)
        if (asset.mediaType != MediaType.AUDIOBOOK) {
            return@withTransaction MergeOutcome.Refused(MergeRefusal.NOT_AUDIOBOOK)
        }

        val parsed = parseContentKey(asset.contentKey)
        if (parsed !is ContentKey.Btih) {
            return@withTransaction MergeOutcome.Refused(MergeRefusal.NOT_BTIH)
        }

        if (!multiFileTorrent) {
            val keptJobId = recordTorboxFileId(asset.id, fileId, now)
            return@withTransaction MergeOutcome.Kept(asset.id, asset.contentKey, keptJobId)
        }

        val target = ContentKey.btih(parsed.mediaType, parsed.infoHash, fileId.toString())
        if (target.value == asset.contentKey) {
            val keptJobId = recordTorboxFileId(asset.id, fileId, now)
            return@withTransaction MergeOutcome.Kept(asset.id, asset.contentKey, keptJobId)
        }

        val canonical = assetDao.getByContentKey(target.value)
        if (canonical != null && canonical.id != asset.id) {
            if (canonical.mediaType != asset.mediaType) {
                return@withTransaction MergeOutcome.Refused(MergeRefusal.MEDIA_TYPE_MISMATCH)
            }
            val keptJobId = foldInto(canonical.id, asset, now)
            recordTorboxFileId(canonical.id, fileId, now)
            return@withTransaction MergeOutcome.Merged(canonical.id, asset.id, keptJobId)
        }

        if (asset.localState == LocalState.READY || hasSelectionLockingJob(asset.id)) {
            return@withTransaction MergeOutcome.Refused(MergeRefusal.SELECTION_LOCKED)
        }

        assetDao.update(
            asset.copy(
                contentKey = target.value,
                canonicalHashType = HashType.BTIH,
                canonicalHashValue = parsed.infoHash,
                updatedAt = now,
            ),
        )
        val keptJobId = recordTorboxFileId(asset.id, fileId, now)
        MergeOutcome.Promoted(asset.id, target.value)
    }

    private suspend fun foldInto(canonicalAssetId: String, provisional: Asset, now: Long): String? {
        val canonical = checkNotNull(assetDao.getById(canonicalAssetId)) {
            "Canonical asset $canonicalAssetId is missing inside the merge transaction"
        }
        assetDao.update(mergeLocalState(canonical, provisional, now))

        for (source in assetSourceDao.getByAssetId(provisional.id)) {
            val existing = assetSourceDao.find(canonical.id, source.sourceId, source.sourceRef)
            if (existing == null) {
                assetSourceDao.insert(
                    source.copy(
                        id = UUID.randomUUID().toString(),
                        assetId = canonical.id,
                        isPrimary = false,
                        lastSeenAt = source.lastSeenAt,
                    ),
                )
            } else {
                assetSourceDao.update(
                    existing.copy(lastSeenAt = maxOf(existing.lastSeenAt, source.lastSeenAt)),
                )
            }
        }

        moveTags(provisional.workId, canonical.workId)
        val keptJobId = resolveJobs(canonical.id, provisional.id, now)
        assetDao.deleteById(provisional.id)
        ensurePrimary(canonical.id)
        return keptJobId
    }

    private fun mergeLocalState(canonical: Asset, provisional: Asset, now: Long): Asset {
        val provisionalWins = provisional.localState.rank() > canonical.localState.rank()
        return canonical.copy(
            localUri = if (provisionalWins) {
                provisional.localUri
            } else {
                // Same content, so the provisional URI is safe to borrow when the winning canonical has none.
                canonical.localUri ?: provisional.localUri
            },
            localState = if (provisionalWins) provisional.localState else canonical.localState,
            fileMd5 = canonical.fileMd5 ?: provisional.fileMd5,
            fileSha256 = canonical.fileSha256 ?: provisional.fileSha256,
            sizeBytes = canonical.sizeBytes ?: provisional.sizeBytes,
            durationSeconds = canonical.durationSeconds ?: provisional.durationSeconds,
            bitrate = canonical.bitrate ?: provisional.bitrate,
            updatedAt = now,
        )
    }

    private suspend fun attachOccurrence(assetId: String, occurrence: SourceOccurrence, now: Long) {
        val existing = assetSourceDao.find(
            assetId,
            occurrence.sourceId,
            Redactor.redactText(occurrence.sourceRef),
        )
        if (existing != null) {
            assetSourceDao.update(existing.copy(lastSeenAt = maxOf(existing.lastSeenAt, now)))
            return
        }
        insertOccurrence(assetId, occurrence, now, isPrimary = false)
    }

    private suspend fun insertOccurrence(
        assetId: String,
        occurrence: SourceOccurrence,
        now: Long,
        isPrimary: Boolean,
    ) {
        assetSourceDao.insert(
            AssetSource(
                id = UUID.randomUUID().toString(),
                assetId = assetId,
                sourceId = occurrence.sourceId,
                sourceRef = Redactor.redactText(occurrence.sourceRef),
                hashType = occurrence.hashType,
                firstSeenAt = now,
                lastSeenAt = now,
                sourceUrl = occurrence.sourceUrl?.let(Redactor::redactUrl),
                hashValue = occurrence.hashValue,
                isPrimary = isPrimary,
            ),
        )
    }

    private suspend fun ensurePrimary(assetId: String) {
        val sources = assetSourceDao.getByAssetId(assetId)
        if (sources.isEmpty() || sources.any { it.isPrimary }) return
        val primary = sources.minWith(compareBy({ it.firstSeenAt }, { it.id }))
        assetSourceDao.update(primary.copy(isPrimary = true))
    }

    private suspend fun moveTags(fromWorkId: String, toWorkId: String) {
        if (fromWorkId == toWorkId) return
        for (tag in tagDao.getTagsForWork(fromWorkId)) {
            tagDao.addToWork(WorkTag(workId = toWorkId, tagId = tag.id))
            tagDao.removeFromWork(fromWorkId, tag.id)
        }
    }

    private suspend fun resolveJobs(
        canonicalAssetId: String,
        provisionalAssetId: String,
        now: Long,
    ): String? {
        val canonicalJobs = downloadJobDao.getByAssetId(canonicalAssetId)
        val provisionalJobs = downloadJobDao.getByAssetId(provisionalAssetId)
        if (provisionalJobs.isEmpty()) {
            return canonicalJobs.maxWithOrNull(JOB_ORDER)?.id
        }

        val movedJobs = provisionalJobs.map { job ->
            val moved = job.copy(assetId = canonicalAssetId)
            downloadJobDao.update(moved)
            moved
        }
        val candidates = canonicalJobs + movedJobs
        val winner = candidates.maxWithOrNull(JOB_ORDER) ?: return null
        for (job in candidates) {
            if (job.id != winner.id && job.state != DownloadState.CANCELLED) {
                downloadJobDao.update(job.copy(state = DownloadState.CANCELLED, updatedAt = now))
            }
        }
        return winner.id
    }

    private suspend fun hasSelectionLockingJob(assetId: String): Boolean =
        downloadJobDao.getByAssetId(assetId).any {
            it.state == DownloadState.COMPLETE ||
                it.state == DownloadState.DEVICE_DOWNLOADING ||
                it.state == DownloadState.VERIFYING
        }

    private suspend fun recordTorboxFileId(assetId: String, fileId: Long, now: Long): String? {
        val jobs = downloadJobDao.getByAssetId(assetId)
        for (job in jobs) {
            if (job.state != DownloadState.COMPLETE &&
                job.state != DownloadState.CANCELLED &&
                job.torboxFileId != fileId
            ) {
                downloadJobDao.update(job.copy(torboxFileId = fileId, updatedAt = now))
            }
        }
        return jobs.firstOrNull { it.state != DownloadState.CANCELLED }?.id ?: jobs.firstOrNull()?.id
    }

    private fun canonicalHash(contentKey: ContentKey): Pair<HashType, String?> = when (contentKey) {
        is ContentKey.Md5 -> HashType.MD5 to contentKey.md5
        is ContentKey.Btih -> HashType.BTIH to contentKey.infoHash
        is ContentKey.Provisional -> HashType.NONE to null
    }

    private fun LocalState.rank(): Int = when (this) {
        LocalState.REMOTE -> 0
        LocalState.QUEUED -> 1
        LocalState.DOWNLOADING -> 2
        LocalState.READY -> 3
        LocalState.FAILED, LocalState.MISSING -> -1
    }

    private fun parseContentKey(value: String): ContentKey? =
        try {
            ContentKey.parse(value)
        } catch (exception: IllegalArgumentException) {
            null
        }

    private companion object {
        // READY and COMPLETE are the advanced states; otherwise the newer job wins.
        val JOB_ORDER = compareBy<DownloadJob>(
            { if (it.state == DownloadState.READY || it.state == DownloadState.COMPLETE) 1 else 0 },
            { it.updatedAt },
            { it.id },
        )
    }
}
