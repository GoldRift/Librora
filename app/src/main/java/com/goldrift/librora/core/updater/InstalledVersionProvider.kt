package com.goldrift.librora.core.updater

import android.content.Context
import android.content.pm.ApplicationInfo
import com.goldrift.librora.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext

data class InstalledVersion(
    val versionName: String,
    val versionCode: Int,
    val canSelfUpdate: Boolean,
)

interface InstalledVersionProvider {
    fun get(): InstalledVersion
}

class AndroidInstalledVersionProvider(
    @ApplicationContext private val context: Context,
) : InstalledVersionProvider {

    override fun get(): InstalledVersion {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val canSelfUpdate = context.packageName == "com.goldrift.librora" &&
            !BuildConfig.DEBUG &&
            ((packageInfo.applicationInfo?.flags ?: ApplicationInfo.FLAG_DEBUGGABLE) and
                ApplicationInfo.FLAG_DEBUGGABLE) == 0
        return InstalledVersion(
            versionName = packageInfo.versionName ?: BuildConfig.VERSION_NAME,
            versionCode = packageInfo.longVersionCode.toInt(),
            canSelfUpdate = canSelfUpdate,
        )
    }
}
