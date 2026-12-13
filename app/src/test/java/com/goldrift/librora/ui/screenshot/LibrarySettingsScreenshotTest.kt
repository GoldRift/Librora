package com.goldrift.librora.ui.screenshot

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.ui.library.LibraryAssetSummary
import com.goldrift.librora.ui.library.LibraryRow
import com.goldrift.librora.ui.library.LibraryScreen
import com.goldrift.librora.ui.library.LibraryViewModelState
import org.junit.Test

class LibrarySettingsScreenshotTest : ScreenshotCaptureTestBase() {

    @Test
    fun libraryNormal() = captureScreenshot("library_normal", eink = false) {
        LibraryScreen(
            state = libraryState(),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }

    @Test
    fun libraryDark() = captureScreenshot("library_dark", eink = false, darkTheme = true) {
        LibraryScreen(
            state = libraryState(),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }

    @Test
    fun libraryEink() = captureScreenshot("library_eink", eink = true) {
        LibraryScreen(
            state = libraryState(),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }


    @Test
    fun libraryEmptyNormal() = captureScreenshot("library_empty_normal", eink = false) {
        LibraryScreen(
            state = LibraryViewModelState(rows = emptyList(), hasAnyWorks = false, folderAccessible = true),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }

    @Test
    fun libraryEmptyEink() = captureScreenshot("library_empty_eink", eink = true) {
        LibraryScreen(
            state = LibraryViewModelState(rows = emptyList(), hasAnyWorks = false, folderAccessible = true),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }

    @Test
    fun libraryFilterEmptyNormal() = captureScreenshot("library_filter_empty_normal", eink = false) {
        LibraryScreen(
            state = LibraryViewModelState(
                rows = emptyList(),
                hasAnyWorks = true,
                query = "Screenshot No Match",
                folderAccessible = true,
            ),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }

    @Test
    fun libraryFilterEmptyEink() = captureScreenshot("library_filter_empty_eink", eink = true) {
        LibraryScreen(
            state = LibraryViewModelState(
                rows = emptyList(),
                hasAnyWorks = true,
                query = "Screenshot No Match",
                folderAccessible = true,
            ),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }

    @Test
    fun libraryImportedNormal() = captureScreenshot("library_imported_normal", eink = false) {
        LibraryScreen(
            state = libraryImportedState(),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }

    @Test
    fun libraryImportedEink() = captureScreenshot("library_imported_eink", eink = true) {
        LibraryScreen(
            state = libraryImportedState(),
            onQueryChange = {},
            onMediaTypeChange = {},
            onTagChange = {},
            onSortChange = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
            onDismissMessage = {},
            onImportFiles = {},
            onImportFromFolder = {},
            onDismissImportReport = {},
            onWorkClick = {},
        )
    }

    private fun libraryState() = LibraryViewModelState(
        rows = listOf(
            LibraryRow(
                workId = "screenshot-work",
                title = "The Screenshot Library Title",
                author = "Screenshot Author",
                narrator = null,
                year = 2026,
                tagNames = emptyList(),
                imported = false,
                assets = listOf(
                    LibraryAssetSummary(
                        assetId = "screenshot-asset",
                        format = AssetFormat.EPUB,
                        localState = LocalState.READY,
                        sizeBytes = 1_234_567L,
                        hasUri = true,
                        hasOpenJob = false,
                    ),
                ),
            ),
        ),
        hasAnyWorks = true,
        folderAccessible = true,
    )

    private fun libraryImportedState() = LibraryViewModelState(
        rows = listOf(
            LibraryRow(
                workId = "screenshot-imported-work",
                title = "The Screenshot Imported Title",
                author = "Screenshot Imported Author",
                narrator = null,
                year = 2026,
                tagNames = emptyList(),
                imported = true,
                assets = listOf(
                    LibraryAssetSummary(
                        assetId = "screenshot-imported-asset",
                        format = AssetFormat.EPUB,
                        localState = LocalState.READY,
                        sizeBytes = 1_234_567L,
                        hasUri = true,
                        hasOpenJob = false,
                    ),
                ),
            ),
        ),
        hasAnyWorks = true,
        folderAccessible = true,
    )
}
