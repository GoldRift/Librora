package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.SourceId
import javax.inject.Inject

/** Narrow seam so UI tests can fake manifest names without a store-backed registry. */
fun interface SourceLabelProvider {
    fun nameFor(sourceId: SourceId): String?
}

class RegistrySourceLabelProvider @Inject constructor(
    private val registry: SourceRegistry,
) : SourceLabelProvider {
    override fun nameFor(sourceId: SourceId): String? = registry.manifestFor(sourceId)?.name
}
