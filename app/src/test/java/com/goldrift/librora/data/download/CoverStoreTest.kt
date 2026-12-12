package com.goldrift.librora.data.download

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverStoreTest {
    private val fakeDocuments = FakeCoverDocumentStore()
    private var fetchCount = 0
    private var nextFetch: () -> CoverFetch? = {
        CoverFetch("image/jpeg", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
    }
    private val store = DefaultCoverStore(
        fetcher = CoverFetcher {
            fetchCount++
            nextFetch()
        },
        documents = fakeDocuments,
    )

    @Test
    fun fetchAndStoreStoresTheCoverUnderItsSha256JpgName() = runTest {
        val uri = store.fetchAndStore(JPG_URL)

        assertEquals("content://covers/$JPG_NAME", uri)
        assertEquals(listOf(JPG_NAME), fakeDocuments.createdNames)
        assertEquals(listOf(JPG_NAME), fakeDocuments.documents.keys.toList())
        assertTrue(fakeDocuments.documents[JPG_NAME]!!.contentEquals(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun fetchAndStoreShortCircuitsWhenTheCoverAlreadyExists() = runTest {
        val first = store.fetchAndStore(JPG_URL)

        val second = store.fetchAndStore(JPG_URL)

        assertEquals(first, second)
        assertEquals(1, fetchCount)
    }

    @Test
    fun fetchAndStoreRefusesANonHttpsUrlWithoutFetchingOrCreating() = runTest {
        assertNull(store.fetchAndStore("http://example.com/covers/dune.jpg"))
        assertNull(store.fetchAndStore(""))
        assertNull(store.fetchAndStore("not a url"))

        assertEquals(0, fetchCount)
        assertTrue(fakeDocuments.documents.isEmpty())
        assertTrue(fakeDocuments.createdNames.isEmpty())
    }

    @Test
    fun fetchAndStoreDeletesThePartialDocumentWhenTheBodyIsOversize() = runTest {
        nextFetch = {
            CoverFetch("image/jpeg", ByteArrayInputStream(ByteArray(5 * 1024 * 1024 + 1)))
        }

        assertNull(store.fetchAndStore(JPG_URL))

        assertEquals(listOf(JPG_NAME), fakeDocuments.createdNames)
        assertTrue(fakeDocuments.documents.isEmpty())
    }

    @Test
    fun fetchAndStoreDeletesThePartialDocumentOnAMidStreamFailure() = runTest {
        nextFetch = {
            CoverFetch("image/jpeg", FailingInputStream(byteArrayOf(1, 2, 3, 4, 5), failAfter = 3))
        }

        assertNull(store.fetchAndStore(JPG_URL))

        assertEquals(listOf(JPG_NAME), fakeDocuments.createdNames)
        assertTrue(fakeDocuments.documents.isEmpty())
    }

    @Test
    fun fetchAndStoreMapsAPngContentTypeToAPngName() = runTest {
        nextFetch = {
            CoverFetch("image/png", ByteArrayInputStream(byteArrayOf(9, 8)))
        }

        val uri = store.fetchAndStore(PNG_URL)

        assertEquals("content://covers/$PNG_NAME", uri)
        assertEquals(listOf(PNG_NAME), fakeDocuments.createdNames)
    }

    @Test
    fun fetchAndStoreReturnsNullAndCreatesNothingWhenTheFetchFails() = runTest {
        nextFetch = { null }

        assertNull(store.fetchAndStore(JPG_URL))

        assertTrue(fakeDocuments.documents.isEmpty())
        assertTrue(fakeDocuments.createdNames.isEmpty())
    }

    @Test
    fun uriForAndDeleteForMatchByName() = runTest {
        assertNull(store.uriFor(JPG_URL))

        val uri = store.fetchAndStore(JPG_URL)

        assertEquals(uri, store.uriFor(JPG_URL))
        assertNull(store.uriFor(PNG_URL))

        store.deleteFor(JPG_URL)

        assertNull(store.uriFor(JPG_URL))
        assertTrue(fakeDocuments.documents.isEmpty())
    }

    private companion object {
        const val JPG_URL = "https://example.com/covers/dune.jpg"
        const val JPG_NAME =
            "5a2454eef5d26934854b1c2f1e101a5c54f490b10e2e644548d58313a422e787.jpg"
        const val PNG_URL = "https://example.com/covers/dune.png"
        const val PNG_NAME =
            "d25a54adb3be43d2392e39f5e3d56f258dd9e9daede0f3d25919b23bf48dae02.png"
    }
}

private class FakeCoverDocumentStore : CoverDocumentStore {
    val documents = mutableMapOf<String, ByteArray>()
    val createdNames = mutableListOf<String>()
    private val uriToName = mutableMapOf<String, String>()

    override suspend fun listCovers(): List<CoverDocument> =
        documents.keys.map { CoverDocument(it, uriForName(it)) }

    override suspend fun createCover(name: String, mimeType: String): String? {
        createdNames += name
        documents[name] = ByteArray(0)
        val uri = uriForName(name)
        uriToName[uri] = name
        return uri
    }

    override suspend fun writeCover(uri: String, body: InputStream): Boolean {
        val name = uriToName.getValue(uri)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val read = body.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            // Keep the partial bytes visible, as a real document would, until CoverStore deletes it.
            documents[name] = out.toByteArray()
        }
        return true
    }

    override suspend fun deleteCover(uri: String): Boolean {
        val name = uriToName.remove(uri) ?: return false
        return documents.remove(name) != null
    }

    private fun uriForName(name: String): String = "content://covers/$name"
}

private class FailingInputStream(
    private val bytes: ByteArray,
    private val failAfter: Int,
) : InputStream() {
    private var position = 0

    override fun read(): Int {
        if (position >= failAfter) throw IOException("broken stream")
        if (position >= bytes.size) return -1
        return bytes[position++].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= failAfter) throw IOException("broken stream")
        if (position >= bytes.size) return -1
        val count = minOf(length, failAfter - position, bytes.size - position)
        bytes.copyInto(buffer, offset, position, position + count)
        position += count
        return count
    }
}
