package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionCapability
import com.goldrift.librora.data.extensions.ExtensionManifest
import com.goldrift.librora.data.extensions.ExtensionPagination
import com.goldrift.librora.data.extensions.ExtensionSourceAdapter
import com.goldrift.librora.data.extensions.JsExtensionContext
import com.goldrift.librora.data.extensions.JsRuntime
import com.goldrift.librora.data.sources.SourceResult
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceIdHostResolverTest {
    private val noOpRuntime = object : JsRuntime {
        override suspend fun call(context: JsExtensionContext, entry: String, request: Map<String, Any?>): Any? = null
    }

    @Test
    fun extensionAdapterResolvesToFirstManifestHost() {
        val manifest = ExtensionManifest(
            id = SourceId("com.example.books"),
            name = "Example Books",
            version = com.goldrift.librora.data.extensions.SemVer(1, 0, 0),
            apiVersion = 1,
            mediaTypes = listOf(MediaType.EBOOK),
            hosts = listOf("cdn.example.org", "example.com"),
            capabilities = setOf(ExtensionCapability.SEARCH),
            pagination = ExtensionPagination.PAGE,
            filters = emptySet(),
            settings = emptyList(),
        )
        val adapter = ExtensionSourceAdapter(manifest, "function search() { return []; }", noOpRuntime)

        assertEquals("cdn.example.org", SourceIdHostResolver().hostOf(adapter))
    }

    @Test
    fun legacyKotlinAdaptersKeepTheirFamilyBuckets() {
        val resolver = SourceIdHostResolver()

        assertEquals("libgen", resolver.hostOf(FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }))
        assertEquals("z-library", resolver.hostOf(FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Empty }))
        assertEquals("audiobookbay", resolver.hostOf(FakeSearchAdapter(SourceId.ABB) { SourceResult.Empty }))
    }

    @Test
    fun unknownIdsResolveToTheirOwnValue() {
        val resolver = SourceIdHostResolver()

        assertEquals(
            "com.example.books",
            resolver.hostOf(FakeSearchAdapter(SourceId("com.example.books")) { SourceResult.Empty }),
        )
        assertEquals("ANNAS", resolver.hostOf(FakeSearchAdapter(SourceId.ANNAS) { SourceResult.Empty }))
    }
}
