package com.goldrift.librora.core.updater

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

class ApkInstallerTest {

    @Test
    fun matchingStreamCommitsOnceWithManifestPackageAndSize() = runTest {
        val f = Fixture()
        val bytes = fixtureBytes()
        f.transport.bytes = bytes
        f.transport.contentLength = bytes.size.toLong()

        val outcome = f.installer.install(f.manifest(bytes)) { _, _ -> }

        assertEquals(InstallOutcome.Committed, outcome)
        assertEquals(1, f.port.createCount)
        assertEquals("com.goldrift.librora", f.port.lastPackageName)
        assertEquals(bytes.size.toLong(), f.port.lastSizeBytes)
        assertEquals(1, f.port.commitCount)
        assertEquals(true, f.port.commitMutable)
        assertEquals(0, f.port.abandonCount)
        assertArrayEquals(bytes, f.port.written.toByteArray())
    }

    @Test
    fun progressReportsLiteralCumulativeCountsPerChunk() = runTest {
        val f = Fixture()
        val bytes = fixtureBytes()
        f.transport.bytes = bytes
        f.transport.contentLength = bytes.size.toLong()
        val progress = mutableListOf<Pair<Long, Long>>()

        f.installer.install(f.manifest(bytes)) { written, total -> progress.add(written to total) }

        assertEquals(
            listOf(8192L to 20000L, 16384L to 20000L, 20000L to 20000L),
            progress,
        )
    }

    @Test
    fun streamedBytesShorterThanApkSizeAbandonsAndNeverCommits() = runTest {
        val f = Fixture()
        val bytes = fixtureBytes().copyOf(19999)
        f.transport.bytes = bytes
        f.transport.contentLength = 20000L

        val outcome = f.installer.install(f.manifest(fixtureBytes())) { _, _ -> }

        assertTrue(outcome is InstallOutcome.Failed)
        assertEquals(1, f.port.abandonCount)
        assertEquals(0, f.port.commitCount)
    }

    @Test
    fun streamedBytesLongerThanApkSizeAbandonsAndNeverCommits() = runTest {
        val f = Fixture()
        val bytes = fixtureBytes().copyOf(20001)
        f.transport.bytes = bytes
        f.transport.contentLength = 20000L

        val outcome = f.installer.install(f.manifest(fixtureBytes())) { _, _ -> }

        assertTrue(outcome is InstallOutcome.Failed)
        assertEquals(1, f.port.abandonCount)
        assertEquals(0, f.port.commitCount)
    }

    @Test
    fun contentLengthMismatchNeverCommits() = runTest {
        val f = Fixture()
        val bytes = fixtureBytes()
        f.transport.bytes = bytes
        f.transport.contentLength = 19999L

        val outcome = f.installer.install(f.manifest(bytes)) { _, _ -> }

        assertTrue(outcome is InstallOutcome.Failed)
        assertEquals(0, f.port.createCount)
        assertEquals(0, f.port.commitCount)
    }

    @Test
    fun sha256MismatchAbandonsAndNeverCommits() = runTest {
        val f = Fixture()
        val bytes = fixtureBytes()
        f.transport.bytes = bytes
        f.transport.contentLength = bytes.size.toLong()
        val wrongSha = sha256(ByteArray(20000) { 7 })

        val outcome = f.installer.install(f.manifest(bytes, sha = wrongSha)) { _, _ -> }

        assertTrue(outcome is InstallOutcome.Failed)
        assertEquals(1, f.port.abandonCount)
        assertEquals(0, f.port.commitCount)
    }

    @Test
    fun needsPermissionCreatesNoSessionAndDoesNotFetch() = runTest {
        val f = Fixture(canInstall = false)
        val bytes = fixtureBytes()
        f.transport.bytes = bytes
        f.transport.contentLength = bytes.size.toLong()

        val outcome = f.installer.install(f.manifest(bytes)) { _, _ -> }

        assertEquals(InstallOutcome.NeedsPermission, outcome)
        assertEquals(0, f.port.createCount)
        assertEquals(0, f.port.commitCount)
        assertEquals(0, f.transport.fetchCount)
    }

    @Test
    fun writeFailureAbandonsWithRedactedMessageAndNeverCommits() = runTest {
        val f = Fixture()
        val bytes = fixtureBytes()
        f.transport.bytes = bytes
        f.transport.contentLength = bytes.size.toLong()
        f.port.failOnWrite = IOException("write boom https://x.example/app.apk?token=SECRET")

        val outcome = f.installer.install(f.manifest(bytes)) { _, _ -> }

        assertEquals(
            InstallOutcome.Failed("write boom https://x.example/app.apk?token=[redacted]"),
            outcome,
        )
        assertEquals(1, f.port.abandonCount)
        assertEquals(0, f.port.commitCount)
    }

    private fun fixtureBytes(): ByteArray = ByteArray(20000) { (it % 251).toByte() }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private inner class Fixture(canInstall: Boolean = true) {
        val transport = FakeTransport()
        val port = FakePort()
        val installer = ApkInstaller(
            transport = transport,
            port = port,
            permissionProvider = object : InstallPermissionProvider {
                override fun canRequestPackageInstalls(): Boolean = canInstall
            },
            mutableCommitIntent = true,
        )

        fun manifest(bytes: ByteArray, sha: String = sha256(bytes)): UpdateManifest =
            UpdateManifest(
                version = "1.2.4",
                versionCode = 10204,
                notes = "Bug fixes",
                apkUrl = "https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk",
                apkSize = 20000L,
                apkSha256 = sha,
            )
    }

    private class FakeTransport : UpdaterTransport {
        var bytes: ByteArray = ByteArray(0)
        var contentLength: Long = 0
        var fetchCount = 0

        override suspend fun fetch(url: String): UpdaterFetch {
            fetchCount++
            return UpdaterFetch(bytes, contentLength)
        }
    }

    private class FakePort : PackageInstallSessionPort {
        var createCount = 0
        var lastPackageName: String? = null
        var lastSizeBytes: Long? = null
        var commitCount = 0
        var commitMutable: Boolean? = null
        var abandonCount = 0
        var failOnWrite: Throwable? = null
        val written = ByteArrayOutputStream()

        override fun createSession(packageName: String, sizeBytes: Long): Int {
            createCount++
            lastPackageName = packageName
            lastSizeBytes = sizeBytes
            return 42
        }

        override fun openWrite(sessionId: Int): OutputStream {
            val failure = failOnWrite
            return if (failure != null) {
                object : OutputStream() {
                    override fun write(b: Int) { throw failure }
                    override fun write(b: ByteArray, off: Int, len: Int) { throw failure }
                }
            } else {
                written
            }
        }

        override fun fsync(stream: OutputStream) = Unit

        override fun commit(sessionId: Int, mutable: Boolean) {
            commitCount++
            commitMutable = mutable
        }

        override fun abandon(sessionId: Int) {
            abandonCount++
        }
    }
}
