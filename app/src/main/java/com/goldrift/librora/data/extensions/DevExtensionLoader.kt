package com.goldrift.librora.data.extensions

import java.io.File
import kotlinx.coroutines.CancellationException

/**
 * Installs every package folder found directly under [root] through the normal store, so a
 * dev folder gets the same manifest validation and probe as a signed release. One broken
 * folder never blocks the others. Debug builds only: the caller gates on BuildConfig.DEBUG.
 */
class DevExtensionLoader(private val store: ExtensionStore) {
    suspend fun loadFrom(root: File): Int {
        if (!root.isDirectory) return 0
        var installed = 0
        val folders = root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
        for (folder in folders) {
            if (!File(folder, "manifest.json").isFile || !File(folder, "main.js").isFile) continue
            val result = try {
                store.install(folder, ExtensionOrigin.Dev)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            if (result is ExtensionInstallResult.Installed) installed++
        }
        return installed
    }
}
