package com.goldrift.librora.data.download

import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DownloadServiceTest {
    private val application: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun aStartAsksForTheServiceWithTheJob() {
        assertTrue(DownloadService.start(application, "job-1"))

        val started = shadowOf(application).nextStartedService
        assertEquals(DownloadService::class.java.name, started.component?.className)
        assertEquals("com.goldrift.librora.action.START_DOWNLOAD", started.action)
        assertEquals("job-1", started.getStringExtra(DownloadService.EXTRA_JOB_ID))
    }

    @Test
    fun aRefusedForegroundStartReportsFalseInsteadOfThrowing() {
        var asked = false
        val refusing = object : ContextWrapper(application) {
            override fun startForegroundService(service: Intent): ComponentName {
                asked = true
                throw ForegroundServiceStartNotAllowedException("The dataSync quota is spent.")
            }
        }

        assertFalse(DownloadService.start(refusing, "job-1"))

        assertTrue(asked)
        assertNull(shadowOf(application).nextStartedService)
    }

    @Test
    fun theOneArgumentTimeoutEndsTheService() {
        assertTheTimeoutEndsTheService { it.onTimeout(7) }
    }

    @Test
    fun theTwoArgumentTimeoutEndsTheService() {
        assertTheTimeoutEndsTheService {
            it.onTimeout(7, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }
    }

    /**
     * The service is not created, so the handler's timeout call has no runner to reach and is
     * caught; what the two overloads must both do is end the service, because the quota is gone.
     */
    private fun assertTheTimeoutEndsTheService(timeout: (DownloadService) -> Unit) {
        val service = Robolectric.buildService(DownloadService::class.java).get()

        timeout(service)

        val deadline = System.currentTimeMillis() + TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline && !shadowOf(service).isStoppedBySelf) {
            Thread.sleep(10)
        }
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
    }
}
