package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionInstallRefusal
import com.goldrift.librora.data.extensions.ExtensionInstallResult
import com.goldrift.librora.data.extensions.ExtensionManifest
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionRollbackResult
import com.goldrift.librora.data.extensions.ExtensionSettingsRepository
import com.goldrift.librora.data.extensions.ExtensionSourceAdapter
import com.goldrift.librora.data.extensions.ExtensionStore
import com.goldrift.librora.data.extensions.InstalledPackage
import com.goldrift.librora.data.extensions.JsRuntime
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Merged view of the legacy Kotlin adapters and any installed JS extensions.
 *
 * An installed extension supersedes a legacy adapter with the same id (the S11.6/7
 * cutover path); duplicate ids among legacy adapters still fail fast. Remotely
 * disabled extensions are hidden from [all], [find], and [enabled].
 *
 * The secondary constructor is the no-extensions path for static-adapter tests: it
 * delegates with an empty store and no settings repository, so no extension
 * adapters can exist there and the no-op runtime is never exercised.
 */
@Singleton
class SourceRegistry private constructor(
    private val legacyAdapters: List<@JvmSuppressWildcards SourceAdapter>,
    private val store: ExtensionStore,
    private val sourceStateRepository: SourceStateRepository,
    private val runtime: JsRuntime?,
    private val settingsRepository: ExtensionSettingsRepository?,
    // Marker distinguishes the private primary from the @Inject secondary (same JVM erasure).
    marker: Unit,
) {
    @Inject
    constructor(
        legacyAdapters: List<@JvmSuppressWildcards SourceAdapter>,
        extensionStore: ExtensionStore,
        sourceStateRepository: SourceStateRepository,
        runtime: JsRuntime,
        extensionSettingsRepository: ExtensionSettingsRepository,
    ) : this(legacyAdapters, extensionStore, sourceStateRepository, runtime, extensionSettingsRepository, Unit)

    constructor(
        adapters: Collection<SourceAdapter>,
        sourceStateRepository: SourceStateRepository,
    ) : this(adapters.toList(), EmptyExtensionStore, sourceStateRepository, NoOpJsRuntime, null, Unit)

    private data class Snapshot(
        val adapters: Map<SourceId, SourceAdapter>,
        val manifests: Map<SourceId, ExtensionManifest>,
        val remotelyDisabled: Set<SourceId>,
    )

    @Volatile
    private var snapshot: Snapshot

    @Volatile
    private var snapshotPackages: List<InstalledPackage>

    init {
        val duplicates = legacyAdapters.groupBy { it.sourceId }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate source adapters: $duplicates" }
        snapshotPackages = store.cachedList()
        snapshot = buildSnapshot(snapshotPackages, emptyMap())
    }

    // Sync path cannot suspend for stored settings, so a mutation-triggered rebuild
    // uses default settings values; refresh() (via enabled()) upgrades to stored settings.
    private fun currentSnapshot(): Snapshot {
        if (store.cachedList() == snapshotPackages) return snapshot
        synchronized(this) {
            val latest = store.cachedList()
            if (latest == snapshotPackages) return snapshot
            val rebuilt = buildSnapshot(latest, emptyMap())
            snapshot = rebuilt
            snapshotPackages = latest
            return rebuilt
        }
    }

    fun all(): List<SourceAdapter> {
        val current = currentSnapshot()
        return SourceId.orderedIds(current.adapters.keys)
            .filter { it !in current.remotelyDisabled }
            .mapNotNull { current.adapters[it] }
    }

    fun find(sourceId: SourceId): SourceAdapter? {
        val current = currentSnapshot()
        if (sourceId in current.remotelyDisabled) return null
        return current.adapters[sourceId]
    }

    fun manifestFor(sourceId: SourceId): ExtensionManifest? = currentSnapshot().manifests[sourceId]

    suspend fun refresh() {
        val packages = store.refresh()
        val settingsById = if (settingsRepository != null) {
            packages.associate { pkg -> pkg.entity.sourceId to settingsRepository.values(pkg.entity.sourceId, pkg.manifest) }
        } else {
            emptyMap()
        }
        val rebuilt = buildSnapshot(packages, settingsById)
        synchronized(this) {
            snapshot = rebuilt
            snapshotPackages = packages
        }
    }

    suspend fun enabled(): List<SourceAdapter> {
        refresh()
        val states = sourceStateRepository.getAll().associateBy { it.sourceId }
        return all().filter { states[it.sourceId]?.enabled ?: true }
    }

    private fun buildSnapshot(packages: List<InstalledPackage>, settingsById: Map<SourceId, Map<String, Any?>>): Snapshot {
        val merged = legacyAdapters.associateBy { it.sourceId }.toMutableMap()
        val manifests = LinkedHashMap<SourceId, ExtensionManifest>()
        val disabled = mutableSetOf<SourceId>()
        for (pkg in packages) {
            manifests[pkg.entity.sourceId] = pkg.manifest
            if (pkg.entity.remotelyDisabled) disabled += pkg.entity.sourceId
            val scriptFile = File(pkg.directory, "main.js")
            val script = try {
                if (scriptFile.isFile) scriptFile.readText() else null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                null
            } ?: continue
            val settingsValues = settingsById[pkg.entity.sourceId]
                ?: ExtensionSourceAdapter.defaultSettingsValues(pkg.manifest)
            val adapter = ExtensionSourceAdapter(
                manifest = pkg.manifest,
                script = script,
                runtime = runtime ?: NoOpJsRuntime,
                settingsValues = settingsValues,
            )
            // Extension supersedes any legacy adapter with the same id.
            merged[pkg.entity.sourceId] = adapter
        }
        return Snapshot(merged, manifests, disabled)
    }
}

/** No-extensions store for the secondary registry constructor used by static-adapter tests. */
private object EmptyExtensionStore : ExtensionStore {
    override suspend fun install(
        packageDir: File,
        origin: ExtensionOrigin,
        signerFingerprint: String?,
    ): ExtensionInstallResult =
        ExtensionInstallResult.Refused(ExtensionInstallRefusal.PackageDirInvalid("no extension store"))

    override suspend fun installed(sourceId: SourceId): InstalledPackage? = null

    override suspend fun list(): List<InstalledPackage> = emptyList()

    override suspend fun remove(sourceId: SourceId): Boolean = false

    override suspend fun rollback(sourceId: SourceId): ExtensionRollbackResult =
        ExtensionRollbackResult.NotInstalled

    override fun cachedList(): List<InstalledPackage> = emptyList()

    override suspend fun refresh(): List<InstalledPackage> = emptyList()

    override suspend fun setRemotelyDisabled(sourceId: SourceId, disabled: Boolean) = Unit
}

private object NoOpJsRuntime : JsRuntime {
    override suspend fun call(
        context: com.goldrift.librora.data.extensions.JsExtensionContext,
        entry: String,
        request: Map<String, Any?>,
    ): Any? = null
}
