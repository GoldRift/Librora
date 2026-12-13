package com.goldrift.librora.core.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.app.PendingIntent
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.OutputStream

class AndroidPackageInstallSessionPort(
    @ApplicationContext private val context: Context,
) : PackageInstallSessionPort {

    private val sessions = mutableMapOf<Int, PackageInstaller.Session>()
    private val sizes = mutableMapOf<Int, Long>()
    private val streams = mutableMapOf<OutputStream, PackageInstaller.Session>()

    override fun createSession(packageName: String, sizeBytes: Long): Int {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(sizeBytes)
        }
        val sessionId = context.packageManager.packageInstaller.createSession(params)
        sessions[sessionId] = context.packageManager.packageInstaller.openSession(sessionId)
        sizes[sessionId] = sizeBytes
        return sessionId
    }

    override fun openWrite(sessionId: Int): OutputStream {
        val session = checkNotNull(sessions[sessionId])
        val stream = session.openWrite("base.apk", 0, checkNotNull(sizes[sessionId]))
        streams[stream] = session
        return stream
    }

    override fun fsync(stream: OutputStream) {
        val session = checkNotNull(streams[stream])
        session.fsync(stream)
    }

    override fun commit(sessionId: Int, mutable: Boolean) {
        val session = checkNotNull(sessions.remove(sessionId))
        sizes.remove(sessionId)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (mutable) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(context, UpdaterInstallReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, flags)
        try {
            session.commit(pendingIntent.intentSender)
        } finally {
            session.close()
        }
    }

    override fun abandon(sessionId: Int) {
        val session = sessions.remove(sessionId) ?: return
        sizes.remove(sessionId)
        try {
            session.abandon()
        } finally {
            session.close()
        }
    }
}

class AndroidInstallPermissionProvider(
    @ApplicationContext private val context: Context,
) : InstallPermissionProvider {
    override fun canRequestPackageInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()
}
