package com.goldrift.librora.ui.downloads

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadsUiStateTest {

    @Test
    fun rowCarriesAssetFormatAndSizeAndNullWhenAssetMissing() {
        val asset = Asset(
            id = "asset-1", workId = "work-1", mediaType = MediaType.EBOOK,
            format = AssetFormat.PDF, canonicalHashType = HashType.MD5,
            canonicalHashValue = "8982350c2a76a8a617d745b98200a544",
            contentKey = "EBOOK:MD5:8982350c2a76a8a617d745b98200a544",
            createdAt = 0L, updatedAt = 0L, sizeBytes = 2_097_152L,
        )
        val job = DownloadJob(
            id = "job-1", assetId = "asset-1", kind = DownloadKind.HTTP,
            createdAt = 0L, updatedAt = 0L,
        )
        val orphanJob = job.copy(id = "job-2", assetId = "asset-missing")
        val state = buildDownloadsUiState(
            jobs = listOf(job, orphanJob),
            assets = listOf(asset),
            works = listOf(Work(id = "work-1", title = "T", createdAt = 0L, updatedAt = 0L)),
            folderAccessible = true,
            speedFor = { null },
        )
        val row = state.active.single { it.jobId == "job-1" }
        assertEquals(AssetFormat.PDF, row.format)
        assertEquals(2_097_152L, row.assetSizeBytes)

        val orphan = state.active.single { it.jobId == "job-2" }
        assertNull(orphan.format)
        assertNull(orphan.assetSizeBytes)
    }

    @Test
    fun controlsForEveryStateAndSelectionRequired() {
        assertEquals(
            setOf(DownloadControl.CHOOSE_FILE, DownloadControl.CANCEL),
            downloadControls(row(state = DownloadState.PAUSED, selection = true)),
        )
        assertEquals(
            setOf(DownloadControl.RESUME, DownloadControl.CANCEL),
            downloadControls(row(state = DownloadState.PAUSED)),
        )
        assertEquals(
            setOf(DownloadControl.RETRY, DownloadControl.CANCEL),
            downloadControls(row(state = DownloadState.FAILED)),
        )
        assertEquals(emptySet<DownloadControl>(), downloadControls(row(state = DownloadState.COMPLETE)))
        assertEquals(emptySet<DownloadControl>(), downloadControls(row(state = DownloadState.CANCELLED)))
        for (state in listOf(
            DownloadState.QUEUED, DownloadState.RESOLVING, DownloadState.TORBOX_CREATING,
            DownloadState.TORBOX_DOWNLOADING, DownloadState.READY,
            DownloadState.DEVICE_DOWNLOADING, DownloadState.VERIFYING,
        )) {
            assertEquals(state.name, setOf(DownloadControl.PAUSE, DownloadControl.CANCEL), downloadControls(row(state = state)))
        }
    }

    @Test
    fun formatDownloadSizePinsUnits() {
        assertEquals("0 B", formatDownloadSize(0L))
        assertEquals("512 B", formatDownloadSize(512L))
        assertEquals("1 KB", formatDownloadSize(1_024L))
        assertEquals("1 KB", formatDownloadSize(1_536L))
        assertEquals("2 MB", formatDownloadSize(2_097_152L))
        assertEquals("1 GB", formatDownloadSize(1_073_741_824L))
    }

    @Test
    fun downloadSizeTextKnownUnknownAndAssetFallback() {
        assertEquals(
            "2 MB of 4 MB",
            downloadSizeText(row(bytesDownloaded = 2_097_152L, bytesTotal = 4_194_304L)),
        )
        assertEquals(
            "1 MB of 2 MB",
            downloadSizeText(row(bytesDownloaded = 1_048_576L, assetSizeBytes = 2_097_152L)),
        )
        assertEquals("0 B of 4 MB", downloadSizeText(row(bytesTotal = 4_194_304L)))
        assertEquals("2 MB", downloadSizeText(row(bytesDownloaded = 2_097_152L)))
        assertEquals("", downloadSizeText(row()))
    }

    @Test
    fun downloadPercentFromProgressAndFromBytes() {
        assertEquals(42, downloadPercent(row(progress = 0.421f)))
        assertEquals(0, downloadPercent(row(progress = -0.5f)))
        assertEquals(100, downloadPercent(row(progress = 1.4f)))
        assertEquals(42, downloadPercent(row(bytesDownloaded = 42L, bytesTotal = 100L)))
        assertEquals(0, downloadPercent(row(bytesDownloaded = 0L, bytesTotal = 100L)))
        assertEquals(100, downloadPercent(row(bytesDownloaded = 200L, bytesTotal = 100L)))
        assertNull(downloadPercent(row(bytesDownloaded = 42L)))
        assertNull(downloadPercent(row(bytesDownloaded = 42L, bytesTotal = 0L)))
        assertNull(downloadPercent(row()))
    }

    @Test
    fun failedDownloadHidesPercentAndFormatsOversizedExpectedSize() {
        val failed = row(
            state = DownloadState.FAILED,
            progress = 1f,
            bytesDownloaded = 9L * 1_048_576L,
            bytesTotal = 2L * 1_048_576L,
        )
        assertNull(downloadPercent(failed))
        assertNull(einkPercent(failed))
        assertEquals("9 MB (expected 2 MB)", downloadSizeText(failed))
    }

    @Test
    fun einkPercentDedupsWithinSameWholePercent() {
        assertEquals(42, einkPercent(row(progress = 0.421f)))
        assertEquals(42, einkPercent(row(progress = 0.429f)))
        assertEquals(42, einkPercent(row(bytesDownloaded = 421L, bytesTotal = 1_000L)))
        assertEquals(42, einkPercent(row(bytesDownloaded = 429L, bytesTotal = 1_000L)))
    }

    @Test
    fun downloadProgressTextPrefersPercentThenDownloadedThenEmpty() {
        assertEquals("42%", downloadProgressText(row(bytesDownloaded = 42L, bytesTotal = 100L)))
        assertEquals("42%", downloadProgressText(row(progress = 0.429f)))
        assertEquals("5 MB", downloadProgressText(row(bytesDownloaded = 5_242_880L)))
        assertEquals("", downloadProgressText(row()))
    }

    @Test
    fun downloadSpeedTextNullUnlessPositive() {
        assertNull(downloadSpeedText(row()))
        assertNull(downloadSpeedText(row(speed = 0L)))
        assertNull(downloadSpeedText(row(speed = -1L)))
        assertEquals("2 KB / sec", downloadSpeedText(row(speed = 2_048L)))
        assertEquals("2 MB / sec", downloadSpeedText(row(speed = 2_097_152L)))
    }

    @Test
    fun cancelCopyPinsTitleAndBodyAndBlankFallback() {
        assertEquals("Cancel download?", DOWNLOADS_CANCEL_TITLE)
        assertEquals(
            "Cancel Dune? The downloaded part will be deleted.",
            downloadsCancelBody("Dune"),
        )
        assertEquals(
            "Cancel this download? The downloaded part will be deleted.",
            downloadsCancelBody(""),
        )
        assertEquals(
            "Cancel this download? The downloaded part will be deleted.",
            downloadsCancelBody("  "),
        )
    }

    @Test
    fun folderBannerShowsWhenInaccessibleEvenWithJobs() {
        val withJob = DownloadsUiState(active = listOf(row()), folderAccessible = false)
        assertEquals(true, showFolderBanner(withJob))
        assertEquals(true, showFolderBanner(DownloadsUiState(folderAccessible = false)))
        assertEquals(false, showFolderBanner(DownloadsUiState(folderAccessible = true)))
        assertEquals(false, showFolderBanner(withJob.copy(folderAccessible = true)))
    }

    private fun row(
        state: DownloadState = DownloadState.DEVICE_DOWNLOADING,
        selection: Boolean = false,
        progress: Float? = null,
        bytesDownloaded: Long? = null,
        bytesTotal: Long? = null,
        assetSizeBytes: Long? = null,
        speed: Long? = null,
    ): DownloadRow = DownloadRow(
        jobId = "job-1",
        assetId = "asset-1",
        workId = "work-1",
        title = "Dune",
        kind = DownloadKind.HTTP,
        state = state,
        phaseText = "Downloading",
        isSelectionRequired = selection,
        progress = progress,
        bytesDownloaded = bytesDownloaded,
        bytesTotal = bytesTotal,
        speedBytesPerSecond = speed,
        errorMessage = null,
        torboxActiveDownloads = null,
        torboxActiveLimit = null,
        createdAt = 0L,
        updatedAt = 0L,
        noFolderSet = false,
        format = AssetFormat.EPUB,
        assetSizeBytes = assetSizeBytes,
    )
}
