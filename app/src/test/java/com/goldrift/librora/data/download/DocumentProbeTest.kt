package com.goldrift.librora.data.download

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentProbeTest {
    @Test
    fun aProbeWithoutCandidateSupportListsNone() = runTest {
        val probe = FakeDocuments(mutableSetOf("content://example/document/1"))

        assertEquals(emptyList<FolderCandidate>(), probe.listCandidates())
    }
}
