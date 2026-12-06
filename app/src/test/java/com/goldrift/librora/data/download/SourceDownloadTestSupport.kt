package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.libgen.LibGenMirrorSource
import com.goldrift.librora.data.sources.libgen.LibGenSourceAdapter
import com.goldrift.librora.data.sources.libgen.libGenHttpClientProvider
import com.goldrift.librora.data.sources.libgen.libGenMirror

internal const val LIBGEN_MD5 = "e0d1e178d828288622b7ee6b8dc4dfbe"
internal const val LIBGEN_EDITION_URL = "https://libgen.li/edition.php?id=317043"

internal class SeededSourceJob(
    val work: Work,
    val asset: Asset,
    val job: DownloadJob,
)

/**
 * One library row set behind an HTTP job: the Work, its Asset, the source occurrence the resolver
 * reads and the job itself. Defaults describe the libgen.li edition fixture.
 */
internal suspend fun seedSourceJob(
    database: LibroraDatabase,
    workId: String = "work-source-1",
    assetId: String = "asset-source-1",
    jobId: String = "job-source-1",
    title: String = "Dune",
    author: String? = "Frank Herbert",
    year: Int? = 1965,
    format: AssetFormat = AssetFormat.EPUB,
    hashType: HashType = HashType.MD5,
    hashValue: String? = LIBGEN_MD5,
    assetSizeBytes: Long? = null,
    sourceId: SourceId = SourceId.LIBGEN,
    sourceRef: String = LIBGEN_MD5,
    sourceUrl: String? = LIBGEN_EDITION_URL,
    isPrimary: Boolean = true,
    kind: DownloadKind = DownloadKind.HTTP,
): SeededSourceJob {
    val mediaType = MediaType.EBOOK
    val contentKey = if (hashValue == null) {
        "${mediaType.storageValue}:SOURCE:${sourceId.storageValue}:$sourceRef"
    } else {
        "${mediaType.storageValue}:${hashType.storageValue}:$hashValue"
    }
    val work = Work(
        id = workId,
        title = title,
        createdAt = NOW,
        updatedAt = NOW,
        author = author,
        year = year,
    )
    val asset = Asset(
        id = assetId,
        workId = workId,
        mediaType = mediaType,
        format = format,
        canonicalHashType = hashType,
        canonicalHashValue = hashValue,
        contentKey = contentKey,
        createdAt = NOW,
        updatedAt = NOW,
        sizeBytes = assetSizeBytes,
    )
    database.workDao().insert(work)
    database.assetDao().insert(asset)
    database.assetSourceDao().insert(
        AssetSource(
            id = "source-$assetId",
            assetId = assetId,
            sourceId = sourceId,
            sourceRef = sourceRef,
            hashType = hashType,
            firstSeenAt = NOW,
            lastSeenAt = NOW,
            sourceUrl = sourceUrl,
            hashValue = hashValue,
            isPrimary = isPrimary,
        ),
    )
    val job = DownloadJob(
        id = jobId,
        assetId = assetId,
        kind = kind,
        createdAt = NOW,
        updatedAt = NOW,
    ).also { database.downloadJobDao().insert(it) }
    return SeededSourceJob(work = work, asset = asset, job = job)
}

internal fun libGenDownloadAdapter(transport: HttpTransport): LibGenSourceAdapter =
    LibGenSourceAdapter(
        mirrorSource = LibGenMirrorSource { listOf(libGenMirror("https://libgen.li")) },
        httpClientProvider = libGenHttpClientProvider(transport),
    )

internal fun sourceRegistry(
    database: LibroraDatabase,
    vararg adapters: SourceAdapter,
): SourceRegistry =
    SourceRegistry(adapters.toSet(), SourceStateRepository(database.sourceStateDao()))

/** A source with the real adapter contract and a scripted answer, so no page is fetched. */
internal class FakeDownloadSource(
    override val sourceId: SourceId,
    override val capabilities: Set<SourceCapability>,
    private val answer: suspend (SourceResolutionTarget) -> SourceResult,
) : SourceAdapter {
    val targets: MutableList<SourceResolutionTarget> = mutableListOf()

    override suspend fun search(request: SourceSearchRequest): SourceResult =
        SourceResult.Refused("search is not part of this test")

    override suspend fun detail(item: SourceItem): SourceResult =
        SourceResult.Refused("detail is not part of this test")

    override suspend fun resolveDownload(target: SourceResolutionTarget): SourceResult {
        targets += target
        return answer(target)
    }
}
