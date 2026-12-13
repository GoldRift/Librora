package com.goldrift.librora.data.extensions

import android.app.Application
import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class QuickJsSpikeTest {
    @Test
    fun evaluateTrivialScript() {
        runBlocking {
            val quickJs = QuickJs.create(Dispatchers.Default)
            try {
                val result = quickJs.evaluate<Int>("1 + 2")
                assertEquals(3, result)
            } finally {
                quickJs.close()
            }
        }
    }
}
