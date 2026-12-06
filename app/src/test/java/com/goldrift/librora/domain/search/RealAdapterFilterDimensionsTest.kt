package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.FilterDimension
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.abb.AbbSourceAdapter
import com.goldrift.librora.data.sources.abb.AbbTransport
import com.goldrift.librora.data.sources.abb.abbAdapter
import com.goldrift.librora.data.sources.libgen.LibGenMirrorSource
import com.goldrift.librora.data.sources.libgen.LibGenSourceAdapter
import com.goldrift.librora.data.sources.libgen.LibGenTransport
import com.goldrift.librora.data.sources.libgen.libGenHttpClientProvider
import com.goldrift.librora.data.sources.libgen.libGenMirror
import com.goldrift.librora.data.sources.zlibrary.InMemorySourceStateDao
import com.goldrift.librora.data.sources.zlibrary.ZLibraryMirrorSource
import com.goldrift.librora.data.sources.zlibrary.ZLibrarySourceAdapter
import com.goldrift.librora.data.sources.zlibrary.ZLibraryTransport
import com.goldrift.librora.data.sources.zlibrary.zLibraryHttpClientProvider
import com.goldrift.librora.data.sources.zlibrary.zLibraryMirror
import org.junit.Assert.assertEquals
import org.junit.Test

class RealAdapterFilterDimensionsTest {
    @Test
    fun theThreeRealAdaptersDeclareNoFilterDimensions() {
        val libGen = LibGenSourceAdapter(
            mirrorSource = LibGenMirrorSource { listOf(libGenMirror("https://libgen.li")) },
            httpClientProvider = libGenHttpClientProvider(LibGenTransport { error("No request is expected") }),
        )
        val zLibrary = ZLibrarySourceAdapter(
            mirrorSource = ZLibraryMirrorSource { listOf(zLibraryMirror("https://z-lib.gd")) },
            httpClientProvider = zLibraryHttpClientProvider(ZLibraryTransport { error("No request is expected") }),
            sourceStateRepository = SourceStateRepository(InMemorySourceStateDao()),
        )
        val abb = abbAdapter(AbbTransport { error("No request is expected") })

        val declared = listOf<SourceAdapter>(libGen, zLibrary, abb)
            .associate { adapter -> adapter.sourceId to adapter.searchFilterDimensions }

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
