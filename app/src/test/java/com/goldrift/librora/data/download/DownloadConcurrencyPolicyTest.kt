package com.goldrift.librora.data.download

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.settings.SettingsDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadConcurrencyPolicyTest {
    @Test
    fun theDefaultSettingAllowsTwoDeviceDownloads() {
        val oneRunning = listOf(slot(jobId = "a", contentKey = "EBOOK:MD5:1", host = "libgen.is"))
        val twoRunning = oneRunning + slot(jobId = "b", contentKey = "EBOOK:MD5:2", host = "annas-archive.org")

        assertNull(
            DownloadConcurrencyPolicy.refusalFor(
                slot(jobId = "c", contentKey = "EBOOK:MD5:3", host = "welib.example.test"),
                oneRunning,
                SettingsDefaults.DOWNLOAD_CONCURRENCY,
            ),
        )
        assertEquals(
            DownloadRefusal.NO_SLOT,
            DownloadConcurrencyPolicy.refusalFor(
                slot(jobId = "c", contentKey = "EBOOK:MD5:3", host = "welib.example.test"),
                twoRunning,
                SettingsDefaults.DOWNLOAD_CONCURRENCY,
            ),
        )
    }

    @Test
    fun oneSlotRefusesTheSecondHostAndThreeSlotsAllowThree() {
        val first = slot(jobId = "a", contentKey = "EBOOK:MD5:1", host = "libgen.is")
        val second = slot(jobId = "b", contentKey = "EBOOK:MD5:2", host = "annas-archive.org")
        val third = slot(jobId = "c", contentKey = "EBOOK:MD5:3", host = "welib.example.test")

        assertEquals(
            DownloadRefusal.NO_SLOT,
            DownloadConcurrencyPolicy.refusalFor(second, listOf(first), limit = 1),
        )
        assertNull(DownloadConcurrencyPolicy.refusalFor(second, listOf(first), limit = 2))
        assertNull(DownloadConcurrencyPolicy.refusalFor(third, listOf(first, second), limit = 3))
        assertEquals(
            DownloadRefusal.NO_SLOT,
            DownloadConcurrencyPolicy.refusalFor(
                slot(jobId = "d", contentKey = "EBOOK:MD5:4", host = "z-lib.example.test"),
                listOf(first, second, third),
                limit = 3,
            ),
        )
    }

    @Test
    fun twoJobsForOneContentKeyAreRefusedEvenFromDifferentHosts() {
        val running = slot(jobId = "a", contentKey = "EBOOK:MD5:8982350c2a76a8a617d745b98200a544", host = "libgen.is")

        assertEquals(
            DownloadRefusal.DUPLICATE_CONTENT_KEY,
            DownloadConcurrencyPolicy.refusalFor(
                slot(
                    jobId = "b",
                    contentKey = "EBOOK:MD5:8982350c2a76a8a617d745b98200a544",
                    host = "annas-archive.org",
                ),
                listOf(running),
                limit = 3,
            ),
        )
    }

    @Test
    fun oneHostRunsOneDownloadAndTwoHostsRunTwo() {
        val running = slot(jobId = "a", contentKey = "EBOOK:MD5:1", host = "libgen.is")

        assertEquals(
            DownloadRefusal.HOST_BUSY,
            DownloadConcurrencyPolicy.refusalFor(
                slot(jobId = "b", contentKey = "EBOOK:MD5:2", host = "libgen.is"),
                listOf(running),
                limit = 3,
            ),
        )
        assertNull(
            DownloadConcurrencyPolicy.refusalFor(
                slot(jobId = "c", contentKey = "EBOOK:MD5:3", host = "libgen.rs"),
                listOf(running),
                limit = 3,
            ),
        )
    }

    @Test
    fun oneSourceRunsOneDownloadEvenAcrossMirrorHosts() {
        val running = slot(jobId = "a", contentKey = "EBOOK:MD5:1", host = "libgen.is", sourceId = SourceId.LIBGEN)

        assertEquals(
            DownloadRefusal.SOURCE_BUSY,
            DownloadConcurrencyPolicy.refusalFor(
                slot(jobId = "b", contentKey = "EBOOK:MD5:2", host = "libgen.bz", sourceId = SourceId.LIBGEN),
                listOf(running),
                limit = 3,
            ),
        )
        assertNull(
            DownloadConcurrencyPolicy.refusalFor(
                slot(jobId = "b", contentKey = "EBOOK:MD5:2", host = "z-lib.sk", sourceId = SourceId.ZLIBRARY),
                listOf(running),
                limit = 3,
            ),
        )
    }
    @Test
    fun aJobThatAlreadyHoldsASlotIsNotCountedAgainstItself() {
        val running = slot(jobId = "a", contentKey = "EBOOK:MD5:1", host = "libgen.is")

        assertNull(DownloadConcurrencyPolicy.refusalFor(running, listOf(running), limit = 1))
    }

    @Test
    fun theHostComesFromTheLinkWithoutKeepingTheLink() {
        assertEquals(
            "store-4f2.torbox.app",
            DownloadConcurrencyPolicy.hostOf("https://store-4f2.torbox.app/9b1c/requestdl?token=SECRET"),
        )
        assertNull(DownloadConcurrencyPolicy.hostOf("not a url"))
    }

    private fun slot(jobId: String, contentKey: String, host: String?, sourceId: SourceId? = null) =
        DownloadSlot(jobId = jobId, contentKey = contentKey, host = host, sourceId = sourceId)
}
