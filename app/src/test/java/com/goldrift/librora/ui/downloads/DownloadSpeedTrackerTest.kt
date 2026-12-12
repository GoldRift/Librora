package com.goldrift.librora.ui.downloads

import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadSpeedTrackerTest {

    @Test
    fun firstSampleReportsNoSpeedThenComputesBytesPerSecond() {
        val tracker = DownloadSpeedTracker()

        assertNull(tracker.speedFor(job(bytes = 1_000L), nowMs = 0L))
        assertEquals(2_000L, tracker.speedFor(job(bytes = 7_000L), nowMs = 3_000L))
    }

    @Test
    fun elapsedUnderOneSecondReportsNoSpeedAndKeepsTheOldSample() {
        val tracker = DownloadSpeedTracker()

        assertNull(tracker.speedFor(job(bytes = 1_000L), nowMs = 0L))
        assertNull(tracker.speedFor(job(bytes = 4_000L), nowMs = 500L))
        // The 500ms sample was not stored, so the window is still from t=0.
        assertEquals(3_000L, tracker.speedFor(job(bytes = 7_000L), nowMs = 2_000L))
    }

    @Test
    fun unchangedBytesReportNoSpeed() {
        val tracker = DownloadSpeedTracker()

        assertNull(tracker.speedFor(job(bytes = 1_000L), nowMs = 0L))
        assertNull(tracker.speedFor(job(bytes = 1_000L), nowMs = 2_000L))
    }

    @Test
    fun decreasingBytesReportNoSpeedNeverNegative() {
        val tracker = DownloadSpeedTracker()

        assertNull(tracker.speedFor(job(bytes = 7_000L), nowMs = 0L))
        assertNull(tracker.speedFor(job(bytes = 1_000L), nowMs = 3_000L))
        // The decreased sample restarts the window.
        assertEquals(2_000L, tracker.speedFor(job(bytes = 7_000L), nowMs = 6_000L))
    }

    @Test
    fun pausedJobReportsNullAndNextDeviceSampleStartsFresh() {
        val tracker = DownloadSpeedTracker()

        assertNull(tracker.speedFor(job(bytes = 1_000L), nowMs = 0L))
        assertEquals(
            2_000L,
            tracker.speedFor(job(bytes = 7_000L), nowMs = 3_000L),
        )
        assertNull(
            tracker.speedFor(job(bytes = 7_000L, state = DownloadState.PAUSED), nowMs = 4_000L),
        )
        assertNull(tracker.speedFor(job(bytes = 9_000L), nowMs = 10_000L))
    }

    @Test
    fun shortWindowAfterComputedSpeedStillReportsLastSpeed() {
        val tracker = DownloadSpeedTracker()

        assertNull(tracker.speedFor(job(bytes = 1_000L), nowMs = 0L))
        assertEquals(2_000L, tracker.speedFor(job(bytes = 7_000L), nowMs = 3_000L))
        // 400ms later with more bytes: keep showing the last computed speed, do not flicker to null.
        assertEquals(2_000L, tracker.speedFor(job(bytes = 7_800L), nowMs = 3_500L))
    }

    @Test
    fun unchangedBytesAfterComputedSpeedReportLastSpeed() {
        val tracker = DownloadSpeedTracker()

        assertNull(tracker.speedFor(job(bytes = 1_000L), nowMs = 0L))
        assertEquals(2_000L, tracker.speedFor(job(bytes = 7_000L), nowMs = 3_000L))
        // Unchanged bytes on a >=1s window: keep the last speed instead of flickering to null.
        assertEquals(2_000L, tracker.speedFor(job(bytes = 7_000L), nowMs = 5_000L))
    }

    @Test
    fun torboxDownloadingNeverReportsSpeed() {
        val tracker = DownloadSpeedTracker()

        assertNull(
            tracker.speedFor(job(bytes = 1_000L, state = DownloadState.TORBOX_DOWNLOADING), nowMs = 0L),
        )
        assertNull(
            tracker.speedFor(job(bytes = 7_000L, state = DownloadState.TORBOX_DOWNLOADING), nowMs = 3_000L),
        )
    }

    @Test
    fun retainDropsSamplesForGoneJobs() {
        val tracker = DownloadSpeedTracker()

        assertNull(tracker.speedFor(job(bytes = 1_000L, id = "gone"), nowMs = 0L))
        tracker.retain(setOf("kept"))
        assertNull(tracker.speedFor(job(bytes = 7_000L, id = "gone"), nowMs = 3_000L))
    }

    private fun job(
        bytes: Long,
        id: String = "job-1",
        state: DownloadState = DownloadState.DEVICE_DOWNLOADING,
    ): DownloadJob = DownloadJob(
        id = id,
        assetId = "asset-1",
        kind = DownloadKind.HTTP,
        createdAt = 0L,
        updatedAt = 0L,
        state = state,
        bytesDownloaded = bytes,
    )
}
