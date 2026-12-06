package com.goldrift.librora.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadServiceActionTest {
    @Test
    fun pauseAndCancelUseTheNotificationActionIds() {
        assertEquals(
            DownloadServiceAction.Pause("job-1"),
            DownloadServiceAction.from("com.goldrift.librora.action.PAUSE_DOWNLOAD", "job-1"),
        )
        assertEquals(
            DownloadServiceAction.Cancel("job-1"),
            DownloadServiceAction.from("com.goldrift.librora.action.CANCEL_DOWNLOAD", "job-1"),
        )
    }

    @Test
    fun startAndRetryCarryTheirOwnActions() {
        assertEquals(
            DownloadServiceAction.Start("job-1"),
            DownloadServiceAction.from("com.goldrift.librora.action.START_DOWNLOAD", "job-1"),
        )
        assertEquals(
            DownloadServiceAction.Start(null),
            DownloadServiceAction.from("com.goldrift.librora.action.START_DOWNLOAD", null),
        )
        assertEquals(
            DownloadServiceAction.Retry("job-1"),
            DownloadServiceAction.from("com.goldrift.librora.action.RETRY_DOWNLOAD", "job-1"),
        )
    }

    @Test
    fun anUnknownActionOrAMissingJobIdIsRefused() {
        assertNull(DownloadServiceAction.from(null, null))
        assertNull(DownloadServiceAction.from("com.goldrift.librora.action.NOPE", "job-1"))
        assertNull(DownloadServiceAction.from("com.goldrift.librora.action.PAUSE_DOWNLOAD", null))
        assertNull(DownloadServiceAction.from("com.goldrift.librora.action.CANCEL_DOWNLOAD", "  "))
        assertNull(DownloadServiceAction.from("com.goldrift.librora.action.RETRY_DOWNLOAD", null))
    }
}
