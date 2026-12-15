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
    }

    @Test
    fun bottomBarHidesOnSettingsAndUnknownRoutes() {
        assertFalse(showBottomBar(LibroraRoutes.Settings))
        assertFalse(showBottomBar(null))
        assertFalse(showBottomBar("unknown"))
    }

    @Test
    fun topLevelDestinationsAreSearchAndDownloadsInOrder() {
        assertEquals(
            listOf(LibroraRoutes.Home, LibroraRoutes.Downloads),
            TOP_LEVEL_DESTINATIONS.map { it.route },
        )
    }

    @Test
    fun workDetailRouteBuildsDestinationWithWorkIdArg() {
        assertEquals("work/{workId}", LibroraRoutes.WorkDetail)
        assertEquals("work/w-1", workDetailRoute("w-1"))
    }

    @Test
    fun bottomBarHidesOnWorkDetailRoute() {
        assertFalse(showBottomBar(LibroraRoutes.WorkDetail))
        assertFalse(showBottomBar(workDetailRoute("w-1")))
    }

    @Test
    fun topLevelRoutesAreDistinctAndStartWithHome() {
        assertEquals(2, TOP_LEVEL_ROUTES.size)
        assertEquals(TOP_LEVEL_ROUTES.distinct(), TOP_LEVEL_ROUTES)
        assertEquals(LibroraRoutes.Home, TOP_LEVEL_ROUTES.first())
    }

    @Test
    fun downloadsDestinationUsesDownloadIcon() {
        val downloads = TOP_LEVEL_DESTINATIONS.first { it.route == LibroraRoutes.Downloads }
        assertEquals(LibroraIcons.Download, downloads.icon)
    }
}
