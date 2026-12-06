package com.goldrift.librora.data.torbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorBoxFileSelectionTest {
    @Test
    fun aSingleAudioFileIsSelectedForTheCaller() {
        val selection = TorBoxFileSelection.of(listOf(file(1, "Dune/Dune.m4b", 500L)))

        assertEquals(listOf(TorBoxFileCandidate(1L, "Dune/Dune.m4b", 500L)), selection.candidates)
        assertEquals(1L, selection.suggestedFileId)
        assertFalse(selection.multiFileTorrent)
    }

    @Test
    fun everyAudioExtensionIsACandidateWhateverItsCase() {
        val files = listOf(
            file(1, "book.M4B", 1L),
            file(2, "book.mp3", 2L),
            file(3, "book.m4a", 3L),
            file(4, "book.flac", 4L),
            file(5, "book.opus", 5L),
            file(6, "book.ogg", 6L),
            file(7, "book.wav", 7L),
            file(8, "book.aac", 8L),
        )

        val selection = TorBoxFileSelection.of(files)

        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L), selection.candidates.map { it.id })
        assertNull(selection.suggestedFileId)
        assertTrue(selection.multiFileTorrent)
    }

    @Test
    fun severalAudioFilesLeaveThePickToTheCaller() {
        val selection = TorBoxFileSelection.of(
            listOf(file(1, "part 01.mp3", 10L), file(2, "part 02.mp3", 20L)),
        )

        assertEquals(listOf(1L, 2L), selection.candidates.map { it.id })
        assertEquals(listOf(10L, 20L), selection.candidates.map { it.size })
        assertNull(selection.suggestedFileId)
        assertTrue(selection.multiFileTorrent)
    }

    @Test
    fun coversSamplesTextAndEbooksAreNotCandidates() {
        val selection = TorBoxFileSelection.of(
            listOf(
                file(1, "cover.jpg", 1L),
                file(2, "sample.mp3", 2L),
                file(3, "info.txt", 3L),
                file(4, "Dune.epub", 4L),
                file(5, "Dune/Dune.m4b", 500L),
            ),
        )

        assertEquals(listOf(5L), selection.candidates.map { it.id })
        assertEquals(5L, selection.suggestedFileId)
        assertTrue(selection.multiFileTorrent)
    }

    @Test
    fun aSampledReleaseSuggestsNothingInsteadOfTheSample() {
        val selection = TorBoxFileSelection.of(
            listOf(file(1, "Sample.mp3", 1L), file(2, "cover.png", 2L)),
        )

        assertTrue(selection.candidates.isEmpty())
        assertNull(selection.suggestedFileId)
        assertTrue(selection.multiFileTorrent)
    }

    @Test
    fun aPickedFileHasToBeACandidate() {
        val selection = TorBoxFileSelection.of(
            listOf(file(1, "Dune.m4b", 500L), file(2, "cover.jpg", 1L)),
        )

        assertEquals(TorBoxFileCandidate(1L, "Dune.m4b", 500L), selection.candidate(1L))
        assertNull(selection.candidate(2L))
    }

    private fun file(id: Long, name: String, size: Long) = TorBoxFile(id = id, name = name, size = size)
}
