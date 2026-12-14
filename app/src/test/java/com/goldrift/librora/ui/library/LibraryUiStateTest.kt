package com.goldrift.librora.ui.library

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryUiStateTest {

    private fun work(
        id: String,
        title: String,
        sortTitle: String? = null,
        author: String? = null,
        narrator: String? = null,
        year: Int? = null,
        metadataSource: String? = null,
        createdAt: Long = 0L,
    ) = Work(
        id = id,
        title = title,
        createdAt = createdAt,
        updatedAt = createdAt,
        sortTitle = sortTitle,
        author = author,
        narrator = narrator,
        year = year,
        metadataSource = metadataSource,
    )

    private fun asset(
        id: String,
        workId: String,
        mediaType: MediaType = MediaType.EBOOK,
        format: AssetFormat = AssetFormat.EPUB,
        sizeBytes: Long? = null,
        localUri: String? = null,
        localState: LocalState = LocalState.REMOTE,
    ) = Asset(
        id = id,
        workId = workId,
        mediaType = mediaType,
        format = format,
        canonicalHashType = HashType.MD5,
        canonicalHashValue = "hash-$id",
        contentKey = "${mediaType.name}:MD5:hash-$id",
        createdAt = 0L,
        updatedAt = 0L,
        sizeBytes = sizeBytes,
        localUri = localUri,
        localState = localState,
    )

    private fun job(id: String, assetId: String, state: DownloadState) =
        DownloadJob(
            id = id,
            assetId = assetId,
            kind = DownloadKind.HTTP,
            createdAt = 0L,
            updatedAt = 0L,
            state = state,
        )

    @Test
    fun failedJobReconcilesQueuedAssetStateAndNormalizesAuthorTrailingComma() {
        val works = listOf(work("w1", "Project Hail Mary", author = "Andy Weir, "))
        val assets = listOf(asset("a1", "w1", localState = LocalState.QUEUED))
        val jobs = listOf(job("j1", "a1", DownloadState.FAILED))

        val state = buildLibraryUiState(works, assets, emptyList(), emptyList(), jobs)

        val row = state.rows.single()
        assertEquals("Andy Weir", row.author)
        assertEquals(LocalState.FAILED, row.assets.single().localState)
    }

    @Test
    fun joinOneRowPerWorkWithAssetSummariesImportedTagsAndOpenJobs() {
        val works = listOf(
            work("w-import", "Imported Book", metadataSource = "IMPORT"),
            work("w-search", "Found Book", author = "Some Author", metadataSource = "LIBGEN"),
        )
        val assets = listOf(
            asset(
                "a1", "w-import", format = AssetFormat.EPUB, sizeBytes = 123L,
                localUri = "content://docs/a1", localState = LocalState.READY,
            ),
            asset(
                "a2", "w-import", format = AssetFormat.PDF, sizeBytes = null,
                localUri = "  ", localState = LocalState.REMOTE,
            ),
            asset(
                "a3", "w-search", mediaType = MediaType.AUDIOBOOK, format = AssetFormat.M4B,
                sizeBytes = 999L, localUri = null, localState = LocalState.DOWNLOADING,
            ),
        )
        val tags = listOf(
            Tag("t1", "Sci-Fi"),
            Tag("t2", "favorite"),
            Tag("t3", "Unused"),
        )
        val workTags = listOf(
            WorkTag("w-import", "t2"),
            WorkTag("w-import", "t1"),
        )
        val jobs = listOf(
            job("j1", "a1", DownloadState.QUEUED),
            job("j2", "a3", DownloadState.COMPLETE),
        )

        val state = buildLibraryUiState(works, assets, tags, workTags, jobs)

        assertEquals(listOf("Found Book", "Imported Book"), state.rows.map { it.title })

        val imported = state.rows.single { it.workId == "w-import" }
        assertEquals("Imported Book", imported.title)
        assertTrue(imported.imported)
        assertEquals(listOf("favorite", "Sci-Fi"), imported.tagNames)
        assertEquals(
            listOf(
                LibraryAssetSummary("a1", AssetFormat.EPUB, LocalState.READY, 123L, hasUri = true, hasOpenJob = true),
                LibraryAssetSummary("a2", AssetFormat.PDF, LocalState.REMOTE, null, hasUri = false, hasOpenJob = false),
            ),
            imported.assets,
        )

        val found = state.rows.single { it.workId == "w-search" }
        assertFalse(found.imported)
        assertEquals("Some Author", found.author)
        assertEquals(emptyList<String>(), found.tagNames)
        assertEquals(
            listOf(
                LibraryAssetSummary("a3", AssetFormat.M4B, LocalState.DOWNLOADING, 999L, hasUri = false, hasOpenJob = false),
            ),
            found.assets,
        )

        assertEquals(listOf("favorite", "Sci-Fi"), state.availableTags.map { it.name })
        assertEquals(listOf(Tag("t2", "favorite"), Tag("t1", "Sci-Fi")), state.availableTags)
    }

    @Test
    fun sortsOrderByLiteralExpectations() {
        val works = listOf(
            work("w1", "banana", author = "Zed", year = 2010, createdAt = 100L),
            work("w2", "Apple", sortTitle = "Zoo", author = null, year = null, createdAt = 300L),
            work("w3", "cherry", author = "amy", year = 1999, createdAt = 200L),
            work("w4", "Delta", author = "Amy", year = 1999, createdAt = 200L),
        )
        val assets = works.map { asset("a-${it.id}", it.id) }

        fun titles(sort: LibrarySort) =
            buildLibraryUiState(works, assets, emptyList(), emptyList(), emptyList(), sort = sort)
                .rows.map { it.title }

        // TITLE uses sortTitle ("Zoo" for "Apple") and is case-insensitive.
        assertEquals(listOf("banana", "cherry", "Delta", "Apple"), titles(LibrarySort.TITLE))
        // AUTHOR: non-null authors first (amy/Amy tie broken by title), null author last.
        assertEquals(listOf("cherry", "Delta", "banana", "Apple"), titles(LibrarySort.AUTHOR))
        // YEAR: ascending, null year last, equal years broken by title.
        assertEquals(listOf("cherry", "Delta", "banana", "Apple"), titles(LibrarySort.YEAR))
        // RECENT: createdAt descending, equal createdAt broken by title.
        assertEquals(listOf("Apple", "cherry", "Delta", "banana"), titles(LibrarySort.RECENT))
    }

    @Test
    fun filtersMediaTagAndQueryAndClearingRestoresWorksWithAssets() {
        val works = listOf(
            work("w-dune", "Dune", author = "Frank Herbert"),
            work("w-left", "The Left Hand of Darkness", author = "Ursula Le Guin", narrator = "George Guidall"),
            work("w-neuro", "Neuromancer", author = "William Gibson"),
            work("w-orphan", "Orphan Dune Notes", author = "Frank Herbert"),
        )
        val assets = listOf(
            asset("a-dune", "w-dune", mediaType = MediaType.EBOOK),
            asset("a-left", "w-left", mediaType = MediaType.AUDIOBOOK, format = AssetFormat.M4B),
            asset("a-neuro", "w-neuro", mediaType = MediaType.EBOOK),
        )
        val tags = listOf(Tag("t-sci", "Sci-Fi"))
        val workTags = listOf(WorkTag("w-dune", "t-sci"), WorkTag("w-left", "t-sci"))

        fun titles(
            sort: LibrarySort = LibrarySort.TITLE,
            mediaType: MediaType? = null,
            tagId: String? = null,
            query: String = "",
        ) = buildLibraryUiState(works, assets, tags, workTags, emptyList(), sort, mediaType, tagId, query)
            .rows.map { it.title }

        val all = listOf("Dune", "Neuromancer", "The Left Hand of Darkness")
        assertEquals(all, titles())
        assertEquals(listOf("Dune", "Neuromancer"), titles(mediaType = MediaType.EBOOK))
        assertEquals(listOf("The Left Hand of Darkness"), titles(mediaType = MediaType.AUDIOBOOK))
        assertEquals(listOf("Dune", "The Left Hand of Darkness"), titles(tagId = "t-sci"))
        // Query matches title, author and narrator, case-insensitively.
        assertEquals(listOf("Neuromancer"), titles(query = "neurom"))
        assertEquals(listOf("Dune"), titles(query = "frank"))
        assertEquals(listOf("The Left Hand of Darkness"), titles(query = "GEORGE"))
        assertEquals(all, titles(mediaType = null, tagId = null, query = ""))
        assertEquals(all, titles(query = "   "))

        // A work with no assets never appears under any sort or filter combo.
        for (sort in LibrarySort.entries) {
            assertFalse("orphan leaked under $sort", titles(sort = sort).contains("Orphan Dune Notes"))
            assertFalse(titles(sort = sort, mediaType = MediaType.EBOOK).contains("Orphan Dune Notes"))
            assertFalse(titles(sort = sort, tagId = "t-sci").contains("Orphan Dune Notes"))
            assertFalse(titles(sort = sort, query = "frank").contains("Orphan Dune Notes"))
            assertFalse(titles(sort = sort, query = "Orphan").contains("Orphan Dune Notes"))
        }
    }

    @Test
    fun assetStatusTextPinsAllSixLabels() {
        assertEquals("Not downloaded", libraryAssetStatusText(LocalState.REMOTE))
        assertEquals("Queued", libraryAssetStatusText(LocalState.QUEUED))
        assertEquals("Downloading", libraryAssetStatusText(LocalState.DOWNLOADING))
        assertEquals("Downloaded", libraryAssetStatusText(LocalState.READY))
        assertEquals("Failed", libraryAssetStatusText(LocalState.FAILED))
        assertEquals("File not found", libraryAssetStatusText(LocalState.MISSING))
    }
}
