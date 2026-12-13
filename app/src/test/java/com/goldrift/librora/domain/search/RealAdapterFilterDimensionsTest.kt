package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionSourceAdapter
import com.goldrift.librora.data.extensions.JsExtensionContext
import com.goldrift.librora.data.extensions.JsRuntime
import com.goldrift.librora.data.extensions.seedManifestAndScript
import com.goldrift.librora.data.sources.FilterDimension
import com.goldrift.librora.data.sources.SourceAdapter
import org.junit.Assert.assertEquals
import org.junit.Test

class RealAdapterFilterDimensionsTest {
    private object NoOpRuntime : JsRuntime {
        override suspend fun call(context: JsExtensionContext, entry: String, request: Map<String, Any?>): Any? = null
    }

    private fun seedAdapter(sourceId: SourceId): SourceAdapter {
        val (manifest, script) = seedManifestAndScript(sourceId)
        return ExtensionSourceAdapter(manifest, script, NoOpRuntime)
    }

    @Test
    fun theThreeSeedExtensionAdaptersDeclareNoFilterDimensions() {
        val declared = listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB)
            .associateWith { seedAdapter(it).searchFilterDimensions }

        assertEquals(
            mapOf(
                SourceId.LIBGEN to emptySet<FilterDimension>(),
                SourceId.ZLIBRARY to emptySet<FilterDimension>(),
                SourceId.ABB to emptySet<FilterDimension>(),
            ),
            declared,
        )
    }
}
