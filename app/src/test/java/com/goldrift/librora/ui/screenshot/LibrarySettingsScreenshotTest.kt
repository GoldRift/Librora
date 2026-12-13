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
}
