package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionSourceAdapter
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceRegistry
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Maps a source to its host family, the key the fan-out gate limits concurrency by.
 *
 * An adapter chooses its mirror when it makes a call, so the exact host is not known before the
 * call runs. The source host family is the coarsest stable key the gate can use, and the gate
 * compares the keys as opaque strings: two adapters share a limit exactly when they resolve to the
 * same family.
 *
 * Extension adapters resolve to their manifest's first declared host. The legacy buckets below
 * cover only the three Kotlin adapters and remain until the S11.7 cutover.
 */
@Singleton
class SourceIdHostResolver private constructor(
    private val registry: SourceRegistry?,
    // Marker distinguishes the private primary from the @Inject secondary (same JVM erasure).
    marker: Unit,
) : SearchHostResolver {

    @Inject
    constructor(registry: SourceRegistry) : this(registry, Unit)

    constructor() : this(null, Unit)

    override fun hostOf(adapter: SourceAdapter): String {
        if (adapter is ExtensionSourceAdapter) return adapter.manifest.hosts.first()
        val manifestHost = registry?.manifestFor(adapter.sourceId)?.hosts?.firstOrNull()
        if (manifestHost != null) return manifestHost
        return when (adapter.sourceId) {
            SourceId.LIBGEN -> "libgen"
            SourceId.ZLIBRARY -> "z-library"
            SourceId.ABB -> "audiobookbay"
            else -> adapter.sourceId.value
        }
    }
}
