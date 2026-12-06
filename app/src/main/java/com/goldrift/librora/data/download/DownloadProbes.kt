package com.goldrift.librora.data.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import java.io.File

/**
 * The document a URI points at, so the same file compares equal whether it was named by
 * `createDocument` or by a child query of its tree. A URI the provider does not read as a
 * document has no such identity and is compared as it stands.
 */
internal fun documentIdentity(uri: String): String =
    runCatching { DocumentsContract.getDocumentId(Uri.parse(uri)) }.getOrNull() ?: uri

/** Free bytes where the `.part` files live, because that volume is what the download fills. */
class FileSystemFreeSpaceProbe(private val directory: File) : FreeSpaceProbe {
    override fun availableBytes(): Long = runCatching {
        if (!directory.exists()) directory.mkdirs()
        StatFs(directory.absolutePath).availableBytes
    }.getOrDefault(0L)
}

/** Wi-Fi-only means a Wi-Fi transport: cellular, VPN and Ethernet do not count as Wi-Fi. */
class AndroidNetworkPolicy(private val context: Context) : NetworkPolicy {
    override fun isWifi(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(active) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}
