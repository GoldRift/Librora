package com.goldrift.librora.data.extensions

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.goldrift.librora.core.model.SourceId
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** Loads packaged seed-extension assets ("seed-extensions/index.json", "seed-extensions/<file>"). */
fun interface SeedAssetLoader {
    fun open(path: String): ByteArray?
}

sealed interface SeedInstallOutcome {
    data class Installed(val ids: List<SourceId>) : SeedInstallOutcome

    data object AlreadySeeded : SeedInstallOutcome {
        override fun toString(): String = "AlreadySeeded"
    }

    /** Generic, redaction-safe reason; the marker stays unset so the next launch retries. */
    data class Refused(val message: String) : SeedInstallOutcome
}

/**
 * One-time install of the embedded seed extensions on a fresh store.
 *
 * The DataStore marker is the only gate: once set, seeding never runs again, so a
 * source the user removed is never resurrected. The marker is written only after
 * every packaged source verified (size + SHA-256 against the packaged index) and
 * installed, so a refused run retries on the next launch. Integrity is checked for
 * all packages before any install, so a tampered zip installs nothing.
 */
class SeedExtensionInstaller(
    private val store: ExtensionStore,
    private val dataStore: DataStore<Preferences>,
    private val assets: SeedAssetLoader,
    private val stagingDir: File,
) {
    suspend fun installIfNeeded(): SeedInstallOutcome {
        try {
            if (dataStore.data.first()[SEED_VERSION_KEY] == CURRENT_SEED_VERSION) {
                return SeedInstallOutcome.AlreadySeeded
            }
            val entries = parseIndex(assets.open(INDEX_PATH) ?: return refused("seed index missing"))
                ?: return refused("seed index invalid")
            if (entries.isEmpty()) return refused("seed index empty")

            stagingDir.deleteRecursively()
            try {
                // Phase 1: verify and unpack everything before installing anything.
                val staged = mutableListOf<Pair<SeedIndexEntry, File>>()
                for (entry in entries) {
                    val bytes = assets.open(ASSET_DIR + "/" + entry.file)
                        ?: return refused("seed package missing")
                    if (bytes.size.toLong() != entry.size) return refused("seed package size mismatch")
                    if (sha256Hex(bytes) != entry.sha256.lowercase()) {
                        return refused("seed package integrity check failed")
                    }
                    val dir = File(stagingDir, entry.id.value)
                    when (ExtensionPackage.unpack(ByteArrayInputStream(bytes), dir)) {
                        is ExtensionPackageResult.Success -> Unit
                        is ExtensionPackageResult.Refused -> return refused("seed package invalid")
                    }
                    val manifestJson = try {
                        File(dir, ExtensionPackage.MANIFEST_ENTRY).readText()
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        return refused("seed package invalid")
                    }
                    val manifest = (ExtensionManifestParser.parse(manifestJson)
                        as? ExtensionManifestResult.Valid)?.manifest
                        ?: return refused("seed package invalid")
                    if (manifest.id != entry.id) return refused("seed package invalid")
                    staged += entry to dir
                }

                // Phase 2: install; the marker is set only when every source landed.
                val ids = mutableListOf<SourceId>()
                for ((_, dir) in staged) {
                    when (val result = store.install(dir, ExtensionOrigin.Seed, signerFingerprint = null)) {
                        is ExtensionInstallResult.Installed -> ids += result.installedPackage.entity.sourceId
                        is ExtensionInstallResult.Refused -> return refused("seed install refused")
                    }
                }
                dataStore.edit { it[SEED_VERSION_KEY] = CURRENT_SEED_VERSION }
                // Canonical registry order: the packaged index is alphabetical, not legacy order.
                return SeedInstallOutcome.Installed(SourceId.orderedIds(ids))
            } finally {
                stagingDir.deleteRecursively()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return refused("seed install failed")
        }
    }

    private data class SeedIndexEntry(val id: SourceId, val file: String, val sha256: String, val size: Long)

    private fun parseIndex(bytes: ByteArray): List<SeedIndexEntry>? {
        val root = try {
            JsonParser.parseString(bytes.decodeToString()).asJsonObject
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return null
        }
        val sources = root.getAsJsonArray("sources") ?: return null
        val entries = mutableListOf<SeedIndexEntry>()
        for (element in sources) {
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val id = obj.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                ?: return null
            val file = obj.get("file")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
            // The index is packaged/trusted, but never let it address outside the asset dir.
            if (file.isBlank() || '/' in file || '\\' in file || file == "." || file == "..") return null
            val sha256 = obj.get("sha256")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                ?: return null
            val size = obj.get("size")?.takeIf { it.isJsonPrimitive }?.asLong ?: return null
            if (size < 0) return null
            entries += SeedIndexEntry(SourceId(id), file, sha256, size)
        }
        return entries
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun refused(message: String): SeedInstallOutcome.Refused = SeedInstallOutcome.Refused(message)

    companion object {
        // Bump when the packaged seed set changes.
        const val CURRENT_SEED_VERSION = 1

        private const val ASSET_DIR = "seed-extensions"
        private const val INDEX_PATH = ASSET_DIR + "/index.json"
        private val SEED_VERSION_KEY = intPreferencesKey("seed.seedVersion")
    }
}
