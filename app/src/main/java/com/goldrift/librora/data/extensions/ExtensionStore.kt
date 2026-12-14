package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.database.InstalledExtension
import com.goldrift.librora.core.database.InstalledExtensionDao
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.security.Redactor
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where an installed package came from. Stored on the entity as [storageValue]. */
sealed interface ExtensionOrigin {
    val storageValue: String

    data object Seed : ExtensionOrigin {
        override val storageValue: String = "seed"
    }

    /** A package installed from the debug-only dev folder; never persisted in release builds. */
    data object Dev : ExtensionOrigin {
        override val storageValue: String = "dev"
    }

    data class Repository(val url: String) : ExtensionOrigin {
        override val storageValue: String get() = url
    }

    companion object {
        fun parse(value: String): ExtensionOrigin = when (value) {
            Seed.storageValue -> Seed
            Dev.storageValue -> Dev
            else -> Repository(value)
        }
    }
}

data class InstalledPackage(
    val entity: InstalledExtension,
    val manifest: ExtensionManifest,
    val directory: File,
)

fun interface ExtensionProbe {
    suspend fun probe(manifest: ExtensionManifest, script: String): Boolean
}

sealed interface ExtensionInstallRefusal {
    data class ManifestRefused(val result: ExtensionManifestResult) : ExtensionInstallRefusal

    data object ProbeFailed : ExtensionInstallRefusal {
        override fun toString(): String = "ProbeFailed"
    }

    data class PackageDirInvalid(val message: String) : ExtensionInstallRefusal

    data class WriteFailed(val message: String) : ExtensionInstallRefusal
}

sealed interface ExtensionInstallResult {
    data class Installed(val installedPackage: InstalledPackage) : ExtensionInstallResult

    data class Refused(val reason: ExtensionInstallRefusal) : ExtensionInstallResult
}

/**
 * Rollback is a pointer swap: rolling back twice toggles back to the newer version.
 * [NoPreviousVersion] covers a missing/invalid previous pointer or a missing previous
 * directory; [NotInstalled] covers an unknown source id.
 */
sealed interface ExtensionRollbackResult {
    data class RolledBack(val installedPackage: InstalledPackage) : ExtensionRollbackResult

    data object NoPreviousVersion : ExtensionRollbackResult

    data object NotInstalled : ExtensionRollbackResult

    data class Failed(val reason: String) : ExtensionRollbackResult
}

interface ExtensionStore {
    suspend fun install(
        packageDir: File,
        origin: ExtensionOrigin,
        signerFingerprint: String? = null,
    ): ExtensionInstallResult

    suspend fun installed(sourceId: SourceId): InstalledPackage?

    suspend fun list(): List<InstalledPackage>

    suspend fun remove(sourceId: SourceId): Boolean

    suspend fun rollback(sourceId: SourceId): ExtensionRollbackResult

    /** Synchronous snapshot for callers that cannot suspend (registry at construction). */
    fun cachedList(): List<InstalledPackage>

    /** Re-reads DAO rows and files into the cache; drops vanished entries, adopts changed rows. */
    suspend fun refresh(): List<InstalledPackage>

    /** No-op when [sourceId] is not installed; otherwise updates the DAO row and the cache. */
    suspend fun setRemotelyDisabled(sourceId: SourceId, disabled: Boolean)
}

/**
 * File-backed store: <root>/<sourceId>/<version>/ holds the package files, with
 * current.txt / previous.txt pointers beside the version dirs.
 *
 * The cache is built synchronously at construction from pointers and manifest files
 * because construction cannot suspend; those entities are synthesized (installedAt = 0,
 * origin = seed) until list()/refresh()/installed() replace them with DAO rows.
 * remotelyDisabled is seeded from a .remotely-disabled marker file beside the version
 * dirs so it stays hidden before any DAO read; the DAO remains source of truth after.
 *
 * Reinstalling a source preserves its prior remotelyDisabled flag; a fresh install
 * starts enabled. [onInstalled] runs after a successful swap and is best-effort: its
 * failure never fails the install (the migration hook it will carry is idempotent).
 * Removing a source deletes only its package files and its own row.
 */
class FileExtensionStore(
    private val rootDir: File,
    private val dao: InstalledExtensionDao,
    private val probe: ExtensionProbe,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onInstalled: suspend (ExtensionManifest) -> Unit = {},
) : ExtensionStore {

    private val cache = ConcurrentHashMap<SourceId, InstalledPackage>()
    private val mutex = Mutex()

    init {
        scanCache()
    }

    override fun cachedList(): List<InstalledPackage> =
        SourceId.orderedIds(cache.keys).mapNotNull { cache[it] }

    override suspend fun installed(sourceId: SourceId): InstalledPackage? = mutex.withLock {
        val row = dao.getById(sourceId) ?: run {
            cache.remove(sourceId)
            return@withLock null
        }
        packageForRow(row).also { pkg ->
            if (pkg == null) cache.remove(sourceId) else cache[sourceId] = pkg
        }
    }

    override suspend fun list(): List<InstalledPackage> = mutex.withLock { loadAll() }

    override suspend fun refresh(): List<InstalledPackage> = mutex.withLock { loadAll() }

    override suspend fun install(
        packageDir: File,
        origin: ExtensionOrigin,
        signerFingerprint: String?,
    ): ExtensionInstallResult {
        val manifestFile = File(packageDir, "manifest.json")
        val scriptFile = File(packageDir, "main.js")
        if (!packageDir.isDirectory || !manifestFile.isFile || !scriptFile.isFile) {
            return ExtensionInstallResult.Refused(
                ExtensionInstallRefusal.PackageDirInvalid(
                    "package directory must contain manifest.json and main.js",
                ),
            )
        }
        val manifestJson = try {
            manifestFile.readText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ExtensionInstallResult.Refused(
                ExtensionInstallRefusal.PackageDirInvalid("manifest.json could not be read"),
            )
        }
        val manifest = when (val parsed = ExtensionManifestParser.parse(manifestJson)) {
            is ExtensionManifestResult.Valid -> parsed.manifest
            is ExtensionManifestResult.Refused,
            is ExtensionManifestResult.UnsupportedApi,
            -> return ExtensionInstallResult.Refused(ExtensionInstallRefusal.ManifestRefused(parsed))
        }
        val script = try {
            scriptFile.readText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ExtensionInstallResult.Refused(
                ExtensionInstallRefusal.PackageDirInvalid("main.js could not be read"),
            )
        }
        val probed = try {
            probe.probe(manifest, script)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (!probed) {
            return ExtensionInstallResult.Refused(ExtensionInstallRefusal.ProbeFailed)
        }
        return mutex.withLock {
            installLocked(packageDir, origin, signerFingerprint, manifest, manifestJson)
        }
    }

    override suspend fun remove(sourceId: SourceId): Boolean = mutex.withLock {
        val sourceDir = sourceDir(sourceId)
        val existed = dao.getById(sourceId) != null || sourceDir.exists() || cache.containsKey(sourceId)
        if (sourceDir.exists()) sourceDir.deleteRecursively()
        dao.deleteById(sourceId)
        cache.remove(sourceId)
        existed
    }

    override suspend fun rollback(sourceId: SourceId): ExtensionRollbackResult = mutex.withLock {
        val row = dao.getById(sourceId) ?: return@withLock ExtensionRollbackResult.NotInstalled
        val sourceDir = sourceDir(sourceId)
        val previousVersion = readPointer(previousFile(sourceDir))
        val previousDir = previousVersion?.let { File(sourceDir, it) }
        val prevManifestFile = previousDir?.let { File(it, "manifest.json") }
        if (
            previousVersion == null || SemVer.parse(previousVersion) == null ||
            previousDir == null || !previousDir.isDirectory ||
            prevManifestFile == null || !prevManifestFile.isFile
        ) {
            return@withLock ExtensionRollbackResult.NoPreviousVersion
        }
        val oldCurrent = readPointer(currentFile(sourceDir))
        if (oldCurrent == previousVersion) {
            return@withLock ExtensionRollbackResult.NoPreviousVersion
        }
        val prevJson = try {
            prevManifestFile.readText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withLock ExtensionRollbackResult.NoPreviousVersion
        }
        val prevManifest = (ExtensionManifestParser.parse(prevJson) as? ExtensionManifestResult.Valid)?.manifest
            ?: return@withLock ExtensionRollbackResult.NoPreviousVersion
        if (prevManifest.id != sourceId) {
            return@withLock ExtensionRollbackResult.NoPreviousVersion
        }
        val newRow = InstalledExtension(
            sourceId = sourceId,
            name = Redactor.redactText(prevManifest.name),
            version = previousVersion,
            apiVersion = prevManifest.apiVersion,
            origin = Redactor.redactUrl(row.origin),
            signerFingerprint = row.signerFingerprint,
            manifestJson = Redactor.redactText(prevJson),
            installedAt = clock(),
            remotelyDisabled = row.remotelyDisabled,
        )
        try {
            if (oldCurrent != null) writePointer(previousFile(sourceDir), oldCurrent)
            writePointer(currentFile(sourceDir), previousVersion)
            dao.upsert(newRow)
            syncDisabledMarker(sourceDir(sourceId), newRow.remotelyDisabled)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            restorePointers(sourceDir, oldCurrent, previousVersion)
            return@withLock ExtensionRollbackResult.Failed("rollback failed")
        }
        val pkg = InstalledPackage(newRow, prevManifest, previousDir)
        cache[sourceId] = pkg
        ExtensionRollbackResult.RolledBack(pkg)
    }

    override suspend fun setRemotelyDisabled(sourceId: SourceId, disabled: Boolean) {
        mutex.withLock {
            val row = dao.getById(sourceId) ?: return@withLock
            dao.setRemotelyDisabled(sourceId, disabled)
            syncDisabledMarker(sourceDir(sourceId), disabled)
            val cached = cache[sourceId]
            if (cached != null) {
                cache[sourceId] = cached.copy(entity = cached.entity.copy(remotelyDisabled = disabled))
            } else {
                packageForRow(row.copy(remotelyDisabled = disabled))?.let { cache[sourceId] = it }
            }
        }
    }

    private suspend fun installLocked(
        packageDir: File,
        origin: ExtensionOrigin,
        signerFingerprint: String?,
        manifest: ExtensionManifest,
        manifestJson: String,
    ): ExtensionInstallResult {
        val sourceId = manifest.id
        val version = manifest.version.storage()
        val sourceDir = sourceDir(sourceId)
        val targetDir = File(sourceDir, version)
        val stagingDir = File(sourceDir, ".staging-$version-${UUID.randomUUID()}")
        var replacedDir: File? = null
        var swapped = false
        try {
            sourceDir.mkdirs()
            packageDir.copyRecursively(stagingDir)
            if (targetDir.exists()) {
                val aside = File(sourceDir, ".replaced-${UUID.randomUUID()}")
                moveDir(targetDir, aside)
                replacedDir = aside
            }
            if (!moveDir(stagingDir, targetDir)) throw IOException("could not move staged package into place")

            val oldCurrent = readPointer(currentFile(sourceDir))
            val oldPrevious = readPointer(previousFile(sourceDir))
            val existingRow = dao.getById(sourceId)
            val entity = InstalledExtension(
                sourceId = sourceId,
                name = Redactor.redactText(manifest.name),
                version = version,
                apiVersion = manifest.apiVersion,
                origin = Redactor.redactUrl(origin.storageValue),
                signerFingerprint = signerFingerprint,
                manifestJson = Redactor.redactText(manifestJson),
                installedAt = clock(),
                remotelyDisabled = existingRow?.remotelyDisabled ?: disabledMarkerFile(sourceDir(sourceId)).exists(),
            )
            try {
                when {
                    oldCurrent == null -> previousFile(sourceDir).delete()
                    oldCurrent != version -> writePointer(previousFile(sourceDir), oldCurrent)
                    else -> Unit
                }
                writePointer(currentFile(sourceDir), version)
                swapped = true
                dao.upsert(entity)
                syncDisabledMarker(sourceDir, entity.remotelyDisabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                restorePointers(sourceDir, oldCurrent, oldPrevious)
                throw e
            }
            val keepPrevious = when {
                oldCurrent != null && oldCurrent != version -> oldCurrent
                oldCurrent == version -> oldPrevious
                else -> null
            }
            pruneVersionDirs(sourceDir, keep = setOfNotNull(version, keepPrevious))
            replacedDir?.deleteRecursively()
            replacedDir = null
            val pkg = InstalledPackage(entity, manifest, targetDir)
            cache[sourceId] = pkg
            try {
                onInstalled(manifest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best-effort hook: the install already succeeded.
            }
            return ExtensionInstallResult.Installed(pkg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { stagingDir.deleteRecursively() }
            if (!swapped) {
                runCatching {
                    replacedDir?.let { aside ->
                        targetDir.deleteRecursively()
                        moveDir(aside, targetDir)
                    }
                }
            } else {
                // Post-swap failure: pointers were restored, so restore the previous
                // package bytes too (same-version reinstall must not diverge from the DAO row).
                runCatching {
                    if (replacedDir != null) {
                        targetDir.deleteRecursively()
                        moveDir(replacedDir, targetDir)
                    } else {
                        targetDir.deleteRecursively()
                    }
                }
            }
            return ExtensionInstallResult.Refused(
                ExtensionInstallRefusal.WriteFailed(e.message ?: "install write failed"),
            )
        }
    }

    private suspend fun loadAll(): List<InstalledPackage> {
        val packages = dao.getAll().mapNotNull { packageForRow(it) }
        cache.clear()
        packages.forEach { cache[it.entity.sourceId] = it }
        return SourceId.orderedIds(packages.map { it.entity.sourceId }).mapNotNull { id ->
            packages.firstOrNull { it.entity.sourceId == id }
        }
    }

    private fun packageForRow(row: InstalledExtension): InstalledPackage? {
        val sourceDir = sourceDir(row.sourceId)
        val pointerVersion = readPointer(currentFile(sourceDir))
        val dirVersion = pointerVersion ?: row.version
        val dir = File(sourceDir, dirVersion)
        val manifestFile = File(dir, "manifest.json")
        if (!dir.isDirectory || !manifestFile.isFile) return null
        // Fail-closed: marker or row disabled wins; returned copy carries the effective flag
        // (persistence reconciles on the next setRemotelyDisabled/refresh write, never here).
        val effectiveDisabled = row.remotelyDisabled || disabledMarkerFile(sourceDir).exists()
        // Crash-recovery divergence: pointer was swapped but the DAO row was not.
        // Prefer the on-disk manifest in the pointed directory; keep row origin/fingerprint/installedAt/disabled.
        if (pointerVersion != null && pointerVersion != row.version) {
            val diskJson = try { manifestFile.readText() } catch (e: Exception) { if (e is CancellationException) throw e; return null }
            val disk = (ExtensionManifestParser.parse(diskJson) as? ExtensionManifestResult.Valid)?.manifest ?: return null
            if (disk.id != row.sourceId) return null
            val entity = row.copy(name = disk.name, version = disk.version.storage(), apiVersion = disk.apiVersion, manifestJson = diskJson, remotelyDisabled = effectiveDisabled)
            return InstalledPackage(entity, disk, dir)
        }
        val manifest = when (val parsed = ExtensionManifestParser.parse(row.manifestJson)) {
            is ExtensionManifestResult.Valid -> parsed.manifest
            else -> {
                val fromFile = try {
                    ExtensionManifestParser.parse(manifestFile.readText())
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    return null
                }
                (fromFile as? ExtensionManifestResult.Valid)?.manifest ?: return null
            }
        }
        if (manifest.id != row.sourceId) return null
        return InstalledPackage(row.copy(remotelyDisabled = effectiveDisabled), manifest, dir)
    }

    private fun scanCache() {
        val dirs = rootDir.listFiles()?.filter { it.isDirectory } ?: return
        for (sourceDir in dirs) {
            val version = readPointer(currentFile(sourceDir)) ?: continue
            val versionDir = File(sourceDir, version)
            val manifestFile = File(versionDir, "manifest.json")
            if (!versionDir.isDirectory || !manifestFile.isFile) continue
            val manifestJson = try {
                manifestFile.readText()
            } catch (e: Exception) {
                continue
            }
            val manifest = (ExtensionManifestParser.parse(manifestJson) as? ExtensionManifestResult.Valid)?.manifest
                ?: continue
            if (manifest.id.value != sourceDir.name) continue
            if (manifest.version.storage() != version) continue
            val entity = InstalledExtension(
                sourceId = manifest.id,
                name = manifest.name,
                version = version,
                apiVersion = manifest.apiVersion,
                origin = ExtensionOrigin.Seed.storageValue,
                signerFingerprint = null,
                manifestJson = manifestJson,
                installedAt = 0L,
                remotelyDisabled = disabledMarkerFile(sourceDir).exists(),
            )
            cache[manifest.id] = InstalledPackage(entity, manifest, versionDir)
        }
    }

    private fun pruneVersionDirs(sourceDir: File, keep: Set<String>) {
        sourceDir.listFiles()?.forEach { child ->
            if (!child.isDirectory) return@forEach
            if (child.name.startsWith(".staging-") || child.name.startsWith(".replaced-")) {
                child.deleteRecursively()
            } else if (child.name !in keep) {
                child.deleteRecursively()
            }
        }
    }

    private fun restorePointers(sourceDir: File, oldCurrent: String?, oldPrevious: String?) {
        runCatching {
            if (oldCurrent == null) currentFile(sourceDir).delete() else writePointer(currentFile(sourceDir), oldCurrent)
        }
        runCatching {
            if (oldPrevious == null) previousFile(sourceDir).delete() else writePointer(previousFile(sourceDir), oldPrevious)
        }
    }

    private fun sourceDir(sourceId: SourceId): File = File(rootDir, sourceId.value)

    private fun currentFile(sourceDir: File): File = File(sourceDir, "current.txt")

    private fun previousFile(sourceDir: File): File = File(sourceDir, "previous.txt")

    private fun disabledMarkerFile(sourceDir: File): File = File(sourceDir, ".remotely-disabled")

    private fun syncDisabledMarker(sourceDir: File, disabled: Boolean) {
        val marker = disabledMarkerFile(sourceDir)
        if (disabled) {
            sourceDir.mkdirs()
            if (!marker.exists()) marker.writeText("")
        } else if (marker.exists()) {
            marker.delete()
        }
    }

    private fun readPointer(file: File): String? {
        if (!file.isFile) return null
        val text = try {
            file.readText().trim()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return null
        }
        return text.takeIf { it.isNotBlank() && SemVer.parse(it) != null }
    }

    private fun writePointer(file: File, value: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp-${UUID.randomUUID()}")
        try {
            tmp.writeText(value)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun moveDir(from: File, to: File): Boolean {
        if (from.renameTo(to)) return true
        return try {
            Files.move(from.toPath(), to.toPath())
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            false
        }
    }

    private fun SemVer.storage(): String = "$major.$minor.$patch"
}