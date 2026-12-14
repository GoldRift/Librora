package com.goldrift.librora.ui

import com.goldrift.librora.core.design.LibroraIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibroraNavHostTest {

    @Test
    fun bottomBarShowsOnEachTopLevelRoute() {
        assertTrue(showBottomBar(LibroraRoutes.Home))
        assertTrue(showBottomBar(LibroraRoutes.Downloads))
        assertTrue(showBottomBar(LibroraRoutes.Library))
    }

    @Test
    fun bottomBarHidesOnSettingsAndUnknownRoutes() {
        assertFalse(showBottomBar(LibroraRoutes.Settings))
        assertFalse(showBottomBar(null))
        assertFalse(showBottomBar("unknown"))
    }

    @Test
    fun topLevelDestinationsAreSearchDownloadsLibraryInOrder() {
        assertEquals(
            listOf(LibroraRoutes.Home, LibroraRoutes.Downloads, LibroraRoutes.Library),
            TOP_LEVEL_DESTINATIONS.map { it.route },
        )
    }

    @Test
    fun libraryWorkRouteBuildsDestinationWithWorkIdArg() {
        assertEquals("library/work/{workId}", LibroraRoutes.LibraryWork)
        assertEquals("library/work/w-1", libraryWorkRoute("w-1"))
    }

    @Test
    fun bottomBarHidesOnLibraryWorkRoute() {
        assertFalse(showBottomBar(LibroraRoutes.LibraryWork))
        assertFalse(showBottomBar(libraryWorkRoute("w-1")))
    }

    @Test
    fun topLevelRoutesAreDistinctAndStartWithHome() {
        assertEquals(3, TOP_LEVEL_ROUTES.size)
        assertEquals(TOP_LEVEL_ROUTES.distinct(), TOP_LEVEL_ROUTES)
        assertEquals(LibroraRoutes.Home, TOP_LEVEL_ROUTES.first())
    }

    @Test
    fun downloadsDestinationUsesDownloadIcon() {
        val downloads = TOP_LEVEL_DESTINATIONS.first { it.route == LibroraRoutes.Downloads }
        assertEquals(LibroraIcons.Download, downloads.icon)
    }
}
