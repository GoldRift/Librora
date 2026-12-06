package com.goldrift.librora.data.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import java.io.File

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
