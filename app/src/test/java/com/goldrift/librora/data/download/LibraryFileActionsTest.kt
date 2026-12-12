package com.goldrift.librora.data.download

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.model.AssetFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LibraryFileActionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val actions = AndroidLibraryFileActions(context)
    private val mimeType = DownloadMimeTypes.of(AssetFormat.EPUB)

    @Test
    fun openReturnsFalseAndStartsNothingWhenNoAppHandlesIt() {
        assertFalse(actions.open(URI, mimeType))
        assertNull(shadowApplication().peekNextStartedActivity())
    }

    @Test
    fun shareReturnsFalseAndStartsNothingWhenNoAppHandlesIt() {
        assertFalse(actions.share(URI, mimeType, TITLE))
        assertNull(shadowApplication().peekNextStartedActivity())
    }

    @Test
    fun openFiresAChooserHoldingTheViewIntentWhenAnAppHandlesIt() {
        registerHandler(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(URI), mimeType),
            HANDLER,
        )

        assertTrue(actions.open(URI, mimeType))

        val started = shadowApplication().nextStartedActivity
        assertNotNull(started)
        val startedIntent = started!!
        assertEquals(Intent.ACTION_CHOOSER, startedIntent.action)
        val target = startedIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(target)
        val targetIntent = target!!
        assertEquals(Intent.ACTION_VIEW, targetIntent.action)
        assertEquals("application/epub+zip", targetIntent.type)
        assertEquals(Uri.parse(URI), targetIntent.data)
        assertTrue((targetIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((startedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun shareFiresSendWithStreamAndClipDataLabelWhenAnAppHandlesIt() {
        registerHandler(
            Intent(Intent.ACTION_SEND).setDataAndType(Uri.parse(URI), mimeType),
            HANDLER,
        )

        assertTrue(actions.share(URI, mimeType, TITLE))

        val started = shadowApplication().nextStartedActivity
        assertNotNull(started)
        val startedIntent = started!!
        assertEquals(Intent.ACTION_SEND, startedIntent.action)
        assertEquals("application/epub+zip", startedIntent.type)
        assertEquals(Uri.parse(URI), startedIntent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertNotNull(startedIntent.clipData)
        assertEquals(TITLE, startedIntent.clipData?.description?.label?.toString())
        assertTrue((startedIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((startedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    private fun shadowApplication() = shadowOf(context.applicationContext as Application)

    private fun registerHandler(intent: Intent, component: ComponentName) {
        val shadowPackageManager = shadowOf(context.packageManager)
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = component.packageName
                name = component.className
                applicationInfo = ApplicationInfo().apply { packageName = component.packageName }
            }
        }
        shadowPackageManager.addResolveInfoForIntent(intent, resolveInfo)
        shadowPackageManager.addActivityIfNotPresent(component)
        val filter = IntentFilter(intent.action).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            intent.type?.let { addDataType(it) }
            intent.data?.scheme?.let { addDataScheme(it) }
        }
        shadowPackageManager.addIntentFilterForActivity(component, filter)
    }

    private companion object {
        const val URI = "content://com.example.files/document/Dune.epub"
        const val TITLE = "Dune"
        val HANDLER = ComponentName("com.example.reader", "com.example.reader.ReaderActivity")
    }
}
