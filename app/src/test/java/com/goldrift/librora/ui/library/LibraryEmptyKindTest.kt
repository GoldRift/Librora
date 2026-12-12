package com.goldrift.librora.ui.library

import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryEmptyKindTest {

    private val sciFi = Tag(id = "t-sci", name = "Sci-Fi")

    @Test
    fun emptyRowsWithNoActiveFilterIsEmptyLibrary() {
        assertEquals(LibraryEmptyKind.EMPTY, libraryEmptyKind(LibraryViewModelState()))
        assertEquals(
            LibraryEmptyKind.EMPTY,
            libraryEmptyKind(LibraryViewModelState(query = "   ")),
        )
    }

    @Test
    fun emptyRowsWithQueryOrMediaFilterIsNoMatches() {
        assertEquals(
            LibraryEmptyKind.NO_MATCHES,
            libraryEmptyKind(LibraryViewModelState(query = "dune")),
        )
        assertEquals(
            LibraryEmptyKind.NO_MATCHES,
            libraryEmptyKind(LibraryViewModelState(mediaType = MediaType.AUDIOBOOK)),
        )
    }

    @Test
    fun usedTagFilterIsNoMatchesButUnusedTagIdLeavesEmptyLibrary() {
        assertEquals(
            LibraryEmptyKind.NO_MATCHES,
            libraryEmptyKind(
                LibraryViewModelState(tagId = "t-sci", availableTags = listOf(sciFi)),
            ),
        )
        assertEquals(
            LibraryEmptyKind.EMPTY,
            libraryEmptyKind(LibraryViewModelState(tagId = "t-gone")),
        )
        assertEquals(
            LibraryEmptyKind.EMPTY,
            libraryEmptyKind(
                LibraryViewModelState(tagId = "t-gone", availableTags = listOf(sciFi)),
            ),
        )
    }
}
