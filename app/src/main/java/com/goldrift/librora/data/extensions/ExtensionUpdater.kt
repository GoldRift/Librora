package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceStateRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

sealed interface RepoCheckOutcome {
    val repoUrl: String

    /** [disabledIds] are the ids this check newly set to remotely disabled. */
    data class Checked(
        override val repoUrl: String,
        val installedIds: List<SourceId>,
        val disabledIds: List<SourceId>,
    ) : RepoCheckOutcome

    class NeedsConfirmation(
        override val repoUrl: String,
        val keyId: String,
        val fingerprint: String,
        val publicKeyDer: ByteArray,
    ) : RepoCheckOutcome {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is NeedsConfirmation) return false
            return repoUrl == other.repoUrl && keyId == other.keyId &&
                fingerprint == other.fingerprint && publicKeyDer.contentEquals(other.publicKeyDer)
        }

        override fun hashCode(): Int {
            var result = repoUrl.hashCode()
            result = 31 * result + keyId.hashCode()
            result = 31 * result + fingerprint.hashCode()
            result = 31 * result + publicKeyDer.contentHashCode()
            return result
        }
    }

    data class SkippedThrottled(override val repoUrl: String) : RepoCheckOutcome

    data class Failed(
        override val repoUrl: String,
        val message: String,
    ) : RepoCheckOutcome
}

/**
 * Automatic/manual checks of signed extension repositories.
 *
 * Throttle and recording decisions: an automatic check inside the 6-hour window
 * after the last recorded check is skipped without fetching. [RepoTrustStore.recordCheckAt]
 * runs only after a verified index has been fully processed, so NeedsConfirmation,
 * refused, and failed checks never advance the throttle: confirming a key (or fixing
 * a broken repo) and re-checking right away always fetches.
 *
 * Per-source failures (size/SHA mismatch, unpack refusal, manifest mismatch, probe
 * failure) do not fail the whole repo outcome: the source is skipped, a fixed
 * redacted health error is recorded, and the outcome is still [RepoCheckOutcome.Checked]
 * with the other sources applied.
 *
 * Outcome messages are fixed literals passed through [Redactor.redactText]; they never
 * carry URLs, query strings, signatures, fingerprints, or key material.
 */
/** Narrow seam so UI tests can fake repo checks without mocking the updater. */
interface RepoChecker {
    suspend fun checkRepo(repoUrl: String, manual: Boolean): RepoCheckOutcome
    suspend fun confirmKey(keyId: String, publicKeyDer: ByteArray): PinnedRepoKey
    suspend fun checkAll(manual: Boolean): List<RepoCheckOutcome>
}

class ExtensionUpdater(
    private val store: ExtensionStore,
    private val trustStore: RepoTrustStore,
    private val verifier: SignedRepoIndexVerifier,
    private val transport: RepoTransport,
    private val sourceStates: SourceStateRepository,
    private val tempDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) : RepoChecker {

    override suspend fun checkAll(manual: Boolean): List<RepoCheckOutcome> {
        val outcomes = mutableListOf<RepoCheckOutcome>()
        for (repoUrl in trustStore.repos()) {
            outcomes += try {
                checkRepo(repoUrl, manual)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                RepoCheckOutcome.Failed(repoUrl, genericFailure())
            }
        }
        return outcomes
    }

    override suspend fun checkRepo(repoUrl: String, manual: Boolean): RepoCheckOutcome {
        val now = clock()
        if (!manual) {
            val lastCheck = trustStore.lastCheckAt(repoUrl)
            if (lastCheck != null && now - lastCheck < THROTTLE_MILLIS) {
                return RepoCheckOutcome.SkippedThrottled(repoUrl)
            }
        }

        val envelopeBytes = try {
            fetchIndexBytes(repoUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return RepoCheckOutcome.Failed(repoUrl, genericFailure())
        } ?: return RepoCheckOutcome.Failed(repoUrl, genericFailure())

        val verification = try {
            verifier.verify(envelopeBytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return RepoCheckOutcome.Failed(repoUrl, genericFailure())
        }
        val verified = when (verification) {
            is RepoIndexVerification.NeedsConfirmation -> return RepoCheckOutcome.NeedsConfirmation(
                repoUrl = repoUrl,
                keyId = verification.keyId,
                fingerprint = verification.fingerprint,
                publicKeyDer = verification.publicKeyDer.copyOf(),
            )
            is RepoIndexVerification.Refused -> return RepoCheckOutcome.Failed(
                repoUrl = repoUrl,
                message = genericFailure(),
            )
            is RepoIndexVerification.Verified -> verification
        }

        val installedIds = mutableListOf<SourceId>()
        for (source in verified.index.sources) {
            if (processSource(repoUrl, verified, source)) {
                installedIds += source.id
            }
        }

        val disabledIds = applyKillSwitch(verified.index.disabled.toSet())

        trustStore.recordCheckAt(repoUrl, now)
        return RepoCheckOutcome.Checked(
            repoUrl = repoUrl,
            installedIds = installedIds,
            disabledIds = disabledIds,
        )
    }

    /** Pins [publicKeyDer] under [keyId]; the S11.7 confirmation dialog calls this. */
    override suspend fun confirmKey(keyId: String, publicKeyDer: ByteArray): PinnedRepoKey =
        trustStore.pinKey(keyId, publicKeyDer)

    private suspend fun fetchIndexBytes(repoUrl: String): ByteArray? = withContext(Dispatchers.IO) {
        transport.open(repoUrl).use { response ->
            val buffer = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = response.stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_INDEX_BYTES) return@withContext null
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }

    /** Returns true when [source] was installed this check. */
    private suspend fun processSource(
        repoUrl: String,
        verified: RepoIndexVerification.Verified,
        source: RepoIndexSource,
    ): Boolean {
        if (isLegacyReserved(source.id) && !isOfficialRepo(verified.fingerprint)) {
            recordHealth(source.id, HEALTH_RESERVED_ID)
            return false
        }

        val installed = store.installed(source.id)
        if (installed != null) {
            val installedVersion = SemVer.parse(installed.entity.version)
            if (installedVersion != null && source.version <= installedVersion) {
                return false
            }
        }

        tempDir.mkdirs()
        val tempZip = File(tempDir, "pkg-" + UUID.randomUUID() + ".zip")
        val unpackDir = File(tempDir, "unpack-" + UUID.randomUUID())
        try {
            val downloaded = download(source, tempZip)
            if (!downloaded) {
                recordHealth(source.id, HEALTH_DOWNLOAD_MISMATCH)
                return false
            }

            val unpacked = withContext(Dispatchers.IO) {
                FileInputStream(tempZip).use { input -> ExtensionPackage.unpack(input, unpackDir) }
            }
            if (unpacked is ExtensionPackageResult.Refused) {
                recordHealth(source.id, HEALTH_PACKAGE_REFUSED)
                return false
            }

            val manifestJson = withContext(Dispatchers.IO) {
                File(unpackDir, ExtensionPackage.MANIFEST_ENTRY).readText()
            }
            val manifest = when (val parsed = ExtensionManifestParser.parse(manifestJson)) {
                is ExtensionManifestResult.Valid -> parsed.manifest
                else -> {
                    recordHealth(source.id, HEALTH_MANIFEST_REFUSED)
                    return false
                }
            }
            if (manifest.id != source.id || manifest.version != source.version) {
                recordHealth(source.id, HEALTH_MANIFEST_MISMATCH)
                return false
            }

            val result = try {
                store.install(
                    unpackDir,
                    ExtensionOrigin.Repository(repoUrl),
                    signerFingerprint = verified.fingerprint,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                recordHealth(source.id, HEALTH_INSTALL_FAILED)
                return false
            }
            return when (result) {
                is ExtensionInstallResult.Installed -> true
                is ExtensionInstallResult.Refused -> {
                    recordHealth(source.id, healthForRefusal(result.reason))
                    false
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            recordHealth(source.id, HEALTH_INSTALL_FAILED)
            return false
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                tempZip.deleteRecursively()
                unpackDir.deleteRecursively()
            }
        }
    }

    /** Streams the file to [tempZip] while counting bytes and hashing in the same pass. */
    private suspend fun download(source: RepoIndexSource, tempZip: File): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
        var oversize = false
        withContext(Dispatchers.IO) {
            transport.open(source.fileUrl).use { response ->
                FileOutputStream(tempZip).use { out ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = response.stream.read(buffer)
                        if (read < 0) break
                        count += read
                        if (count > source.size) {
                            oversize = true
                            break
                        }
                        digest.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
        if (oversize || count != source.size) return false
        val actualSha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        return actualSha.equals(source.sha256, ignoreCase = true)
    }

    private suspend fun applyKillSwitch(disabledSet: Set<SourceId>): List<SourceId> {
        val newlyDisabled = mutableListOf<SourceId>()
        for (pkg in store.list()) {
            val id = pkg.entity.sourceId
            val shouldBeDisabled = id in disabledSet
            if (pkg.entity.remotelyDisabled != shouldBeDisabled) {
                store.setRemotelyDisabled(id, shouldBeDisabled)
                if (shouldBeDisabled) newlyDisabled += id
            }
        }
        return newlyDisabled
    }

    private fun isLegacyReserved(id: SourceId): Boolean =
        id == SourceId.LIBGEN || id == SourceId.ZLIBRARY || id == SourceId.ABB

    private fun isOfficialRepo(fingerprint: String): Boolean {
        val official = RepoTrustStore.OFFICIAL_REPO_FINGERPRINT
        return official.isEmpty() || fingerprint == official
    }

    private fun healthForRefusal(reason: ExtensionInstallRefusal): String = when (reason) {
        is ExtensionInstallRefusal.ProbeFailed -> HEALTH_PROBE_FAILED
        is ExtensionInstallRefusal.ManifestRefused -> HEALTH_MANIFEST_REFUSED
        is ExtensionInstallRefusal.PackageDirInvalid -> HEALTH_PACKAGE_REFUSED
        is ExtensionInstallRefusal.WriteFailed -> HEALTH_INSTALL_FAILED
    }

    private suspend fun recordHealth(sourceId: SourceId, message: String) {
        try {
            sourceStates.recordError(sourceId, Redactor.redactText(message), SourceHealth.DEGRADED)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Health recording is best-effort; the source skip above already applied.
        }
    }

    private fun genericFailure(): String = Redactor.redactText(HEALTH_REPO_FAILED)

    private companion object {
        const val THROTTLE_MILLIS = 6L * 3600L * 1000L
        const val MAX_INDEX_BYTES = 1024L * 1024L

        const val HEALTH_REPO_FAILED = "repository check failed"
        const val HEALTH_RESERVED_ID = "extension update refused: reserved source id from untrusted repo"
        const val HEALTH_DOWNLOAD_MISMATCH = "extension update failed: size or hash mismatch"
        const val HEALTH_PACKAGE_REFUSED = "extension update failed: package refused"
        const val HEALTH_MANIFEST_REFUSED = "extension update failed: manifest refused"
        const val HEALTH_MANIFEST_MISMATCH = "extension update failed: manifest mismatch"
        const val HEALTH_PROBE_FAILED = "extension update failed probe"
        const val HEALTH_INSTALL_FAILED = "extension update failed"
    }
}
