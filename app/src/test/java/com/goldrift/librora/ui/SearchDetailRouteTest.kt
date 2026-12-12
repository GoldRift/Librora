package com.goldrift.librora.ui

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SearchDetailRouteTest {

    private val contentKey = "EBOOK:MD5:0123456789abcdef0123456789abcdef"

    @Test
    fun searchDetailRouteEncodesContentKeyAsOneSegment() {
        assertEquals(
            "search/detail/EBOOK%3AMD5%3A0123456789abcdef0123456789abcdef",
            searchDetailRoute(contentKey),
        )
    }

    @Test
    fun searchDetailRouteSegmentDecodesBackToOriginalKey() {
        val segment = searchDetailRoute(contentKey).removePrefix("search/detail/")
        assertEquals(contentKey, Uri.decode(segment))
    }

    @Test
    fun searchDetailRoutePatternAndBottomBarVisibility() {
        assertEquals("search/detail/{contentKey}", LibroraRoutes.SearchDetail)
        assertFalse(showBottomBar(LibroraRoutes.SearchDetail))
        assertFalse(showBottomBar(searchDetailRoute(contentKey)))
    }
}
