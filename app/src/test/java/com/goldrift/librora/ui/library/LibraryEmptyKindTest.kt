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
    fun emptyLibraryWithTypedQueryIsStillEmptyLibraryNotNoMatches() {
        assertEquals(
            LibraryEmptyKind.EMPTY,
            libraryEmptyKind(LibraryViewModelState(query = "dune", hasAnyWorks = false)),
        )
        assertEquals(
            LibraryEmptyKind.EMPTY,
            libraryEmptyKind(
                LibraryViewModelState(mediaType = MediaType.AUDIOBOOK, hasAnyWorks = false),
            ),
        )
    }

    @Test
    fun emptyRowsWithQueryOrMediaFilterIsNoMatchesWhenLibraryHasWorks() {
        assertEquals(
            LibraryEmptyKind.NO_MATCHES,
            libraryEmptyKind(LibraryViewModelState(query = "dune", hasAnyWorks = true)),
        )
        assertEquals(
            LibraryEmptyKind.NO_MATCHES,
            libraryEmptyKind(
                LibraryViewModelState(mediaType = MediaType.AUDIOBOOK, hasAnyWorks = true),
            ),
        )
    }

    @Test
    fun usedTagFilterIsNoMatchesButUnusedTagIdLeavesEmptyLibrary() {
        assertEquals(
            LibraryEmptyKind.NO_MATCHES,
            libraryEmptyKind(
                LibraryViewModelState(
                    tagId = "t-sci",
                    availableTags = listOf(sciFi),
                    hasAnyWorks = true,
                ),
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
