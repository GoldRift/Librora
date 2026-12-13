package com.goldrift.librora.core.updater

import com.goldrift.librora.core.security.Redactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.OutputStream
import java.security.MessageDigest

interface PackageInstallSessionPort {
    fun createSession(packageName: String, sizeBytes: Long): Int
    fun openWrite(sessionId: Int): OutputStream
    fun fsync(stream: OutputStream)
    fun commit(sessionId: Int, mutable: Boolean)
    fun abandon(sessionId: Int)
}

interface InstallPermissionProvider {
    fun canRequestPackageInstalls(): Boolean
}

sealed interface InstallOutcome {
    data object Committed : InstallOutcome
    data object NeedsPermission : InstallOutcome
    data class Failed(val message: String) : InstallOutcome
}

class ApkInstaller(
    private val transport: UpdaterTransport,
    private val port: PackageInstallSessionPort,
    private val permissionProvider: InstallPermissionProvider,
    private val mutableCommitIntent: Boolean,
) {

    suspend fun install(
        manifest: UpdateManifest,
        onProgress: (bytesWritten: Long, totalBytes: Long) -> Unit,
    ): InstallOutcome {
        if (!permissionProvider.canRequestPackageInstalls()) {
            return InstallOutcome.NeedsPermission
        }
        var sessionId: Int? = null
        var stream: OutputStream? = null
        try {
            val fetch = transport.fetch(manifest.apkUrl)
            if (fetch.contentLength != manifest.apkSize) {
                return InstallOutcome.Failed("Downloaded APK size does not match manifest")
            }
            val id = port.createSession(PACKAGE_NAME, manifest.apkSize)
            sessionId = id
            val out = port.openWrite(id)
            stream = out
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var offset = 0
            while (offset < fetch.bytes.size) {
                currentCoroutineContext().ensureActive()
                val length = minOf(CHUNK_SIZE, fetch.bytes.size - offset)
                out.write(fetch.bytes, offset, length)
                digest.update(fetch.bytes, offset, length)
                offset += length
                total += length
                onProgress(total, manifest.apkSize)
            }
            if (total != manifest.apkSize) {
                abandonQuietly(id)
                sessionId = null
                return InstallOutcome.Failed("Downloaded APK size does not match manifest")
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            if (sha256 != manifest.apkSha256.lowercase()) {
                abandonQuietly(id)
                sessionId = null
                return InstallOutcome.Failed("Downloaded APK checksum does not match manifest")
            }
            port.fsync(out)
            out.close()
            stream = null
            port.commit(id, mutableCommitIntent)
            sessionId = null
            return InstallOutcome.Committed
        } catch (e: CancellationException) {
            sessionId?.let { abandonQuietly(it) }
            runCatching { stream?.close() }
            throw e
        } catch (e: Exception) {
            sessionId?.let { abandonQuietly(it) }
            runCatching { stream?.close() }
            return InstallOutcome.Failed(Redactor.redactText(e.message ?: "Installation failed"))
        }
    }

    private fun abandonQuietly(sessionId: Int) {
        runCatching { port.abandon(sessionId) }
    }

    private companion object {
        const val PACKAGE_NAME = "com.goldrift.librora"
        const val CHUNK_SIZE = 8192
    }
}
