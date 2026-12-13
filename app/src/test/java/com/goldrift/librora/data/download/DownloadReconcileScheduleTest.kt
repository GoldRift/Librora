package com.goldrift.librora.data.download

import androidx.work.ExistingPeriodicWorkPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class DownloadReconcileScheduleTest {
    @Test
    fun theSchedulePinsTheLiteralNameIntervalAndKeepPolicy() {
        assertEquals("download-reconcile", DownloadReconcileSchedule.UNIQUE_WORK_NAME)
        assertEquals(15L, DownloadReconcileSchedule.INTERVAL_MINUTES)
        assertEquals(ExistingPeriodicWorkPolicy.KEEP, DownloadReconcileSchedule.POLICY)
        assertEquals(
            TimeUnit.MINUTES.toMillis(15),
            DownloadReconcileSchedule.periodicRequest().workSpec.intervalDuration,
        )
    }

    @Test
    fun theApplicationEnqueueSiteReadsTheSameConstants() {
        val source = sourceFile("LibroraApplication.kt").readText()

        assertTrue(source.contains("DownloadReconcileSchedule.UNIQUE_WORK_NAME"))
        assertTrue(source.contains("DownloadReconcileSchedule.POLICY"))
        assertTrue(source.contains("enqueueUniquePeriodicWork"))
    }

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File("app/src/main/java/com/goldrift/librora/$relative"),
            File("src/main/java/com/goldrift/librora/$relative"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("source not found; tried " + candidates.map { it.absolutePath })
    }
}
