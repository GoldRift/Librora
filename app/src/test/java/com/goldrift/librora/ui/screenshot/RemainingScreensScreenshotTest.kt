package com.goldrift.librora.ui.screenshot

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.ChallengeSignal
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.domain.search.SearchOccurrence
import com.goldrift.librora.domain.search.SourceFailureReason
import com.goldrift.librora.domain.search.SourceSearchStatus
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.ui.downloads.DownloadedRow
import com.goldrift.librora.ui.downloads.DownloadRow
import com.goldrift.librora.ui.downloads.DownloadsCancelDialog
import com.goldrift.librora.ui.downloads.DownloadsScreen
import com.goldrift.librora.ui.downloads.DownloadsUiState
import com.goldrift.librora.ui.downloads.TorBoxFilePicker
import com.goldrift.librora.ui.downloads.TorBoxPickerCandidateUi
import com.goldrift.librora.ui.downloads.TorBoxPickerUiState
import com.goldrift.librora.ui.library.LibraryAssetDetail
import com.goldrift.librora.ui.library.LibraryDetailUiState
import com.goldrift.librora.ui.library.LibraryDeleteAssetDialog
import com.goldrift.librora.ui.library.LibraryDeleteWorkDialog
import com.goldrift.librora.ui.library.LibraryWorkDetail
import com.goldrift.librora.ui.library.LibraryWorkDetailScreen
import com.goldrift.librora.ui.search.SearchDetailScreen
import com.goldrift.librora.ui.search.SearchDetailUiState
import com.goldrift.librora.ui.search.SearchScreen
import com.goldrift.librora.ui.search.SearchUiState
import java.time.Duration
import org.junit.Test
import org.robolectric.annotation.Config

class RemainingScreensScreenshotTest : ScreenshotCaptureTestBase() {

    @Test
    fun searchEmptyNormal() = captureScreenshot("search_empty_normal", eink = false) {
        SearchScreen(
            state = SearchUiState(),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun searchEmptyDark() = captureScreenshot("search_empty_dark", eink = false, darkTheme = true) {
        SearchScreen(
            state = SearchUiState(),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun searchEmptyEink() = captureScreenshot("search_empty_eink", eink = true) {
        SearchScreen(
            state = SearchUiState(),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }


    @Test
    @Config(sdk = [36], qualifiers = "w600dp-h800dp")
    fun searchSourceFailuresNormal() = captureScreenshot("search_source_failures_normal", eink = false, widthDp = 600) {
        SearchScreen(
            state = searchSourceFailuresState(),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w600dp-h800dp")
    fun searchSourceFailuresEink() = captureScreenshot("search_source_failures_eink", eink = true, widthDp = 600) {
        SearchScreen(
            state = searchSourceFailuresState(),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun downloadsFailedNormal() = captureScreenshot("downloads_failed_normal", eink = false) {
        DownloadsScreen(
            state = downloadsFailedState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun downloadsFailedEink() = captureScreenshot("downloads_failed_eink", eink = true) {
        DownloadsScreen(
            state = downloadsFailedState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun downloadsEmptyNormal() = captureScreenshot("downloads_empty_normal", eink = false) {
        DownloadsScreen(
            state = downloadsEmptyState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun downloadsEmptyEink() = captureScreenshot("downloads_empty_eink", eink = true) {
        DownloadsScreen(
            state = downloadsEmptyState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun downloadsDownloadedNormal() = captureScreenshot("downloads_downloaded_normal", eink = false) {
        DownloadsScreen(
            state = downloadsDownloadedState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun downloadsDownloadedEink() = captureScreenshot("downloads_downloaded_eink", eink = true) {
        DownloadsScreen(
            state = downloadsDownloadedState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun libraryWorkDetailUnavailableNormal() = captureScreenshot("library_work_detail_unavailable_normal", eink = false) {
        LibraryWorkDetailScreen(
            workId = SCREENSHOT_WORK_ID,
            detailState = LibraryDetailUiState.Unavailable(SCREENSHOT_WORK_ID),
            message = null,
            einkGrayscaleCovers = false,
            onDismissMessage = {},
            onBack = {},
            onOpenAsset = {},
            onShareAsset = {},
            onViewInDownloads = {},
            onDeleteAssetRequest = {},
            onDeleteWorkRequest = {},
        )
    }

    @Test
    fun libraryWorkDetailUnavailableEink() = captureScreenshot("library_work_detail_unavailable_eink", eink = true) {
        LibraryWorkDetailScreen(
            workId = SCREENSHOT_WORK_ID,
            detailState = LibraryDetailUiState.Unavailable(SCREENSHOT_WORK_ID),
            message = null,
            einkGrayscaleCovers = true,
            onDismissMessage = {},
            onBack = {},
            onOpenAsset = {},
            onShareAsset = {},
            onViewInDownloads = {},
            onDeleteAssetRequest = {},
            onDeleteWorkRequest = {},
        )
    }

    @Test
    fun searchResultNormal() = captureScreenshot("search_result_normal", eink = false) {
        SearchScreen(
            state = searchResultState(),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun searchResultDark() = captureScreenshot("search_result_dark", eink = false, darkTheme = true) {
        SearchScreen(
            state = searchResultState(),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun searchResultEink() = captureScreenshot("search_result_eink", eink = true) {
        SearchScreen(
            state = searchResultState(),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun searchBadgeNormal() = captureScreenshot("search_badge_normal", eink = false) {
        SearchScreen(
            state = SearchUiState(updateBadgeVisible = true),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun searchBadgeDark() = captureScreenshot("search_badge_dark", eink = false, darkTheme = true) {
        SearchScreen(
            state = SearchUiState(updateBadgeVisible = true),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun searchBadgeEink() = captureScreenshot("search_badge_eink", eink = true) {
        SearchScreen(
            state = SearchUiState(updateBadgeVisible = true),
            onQueryChange = {},
            onSubmit = {},
            onRefresh = {},
            onLoadMore = {},
            onToggleSource = {},
            onSetMediaTypes = {},
            onRetrySource = {},
            onAddResult = {},
            onDismissNotice = {},
            onOpenSettings = {},
            onResultClick = {},
        )
    }

    @Test
    fun searchDetailNormal() = captureScreenshot("search_detail_normal", eink = false) {
        SearchDetailScreen(
            detail = searchDetail(),
            notice = null,
            einkGrayscaleCovers = false,
            onBack = {},
            onAdd = {},
            onDismissNotice = {},
            onOpenSource = {},
        )
    }

    @Test
    fun searchDetailDark() = captureScreenshot("search_detail_dark", eink = false, darkTheme = true) {
        SearchDetailScreen(
            detail = searchDetail(),
            notice = null,
            einkGrayscaleCovers = false,
            onBack = {},
            onAdd = {},
            onDismissNotice = {},
            onOpenSource = {},
        )
    }

    @Test
    fun searchDetailEink() = captureScreenshot("search_detail_eink", eink = true) {
        SearchDetailScreen(
            detail = searchDetail(),
            notice = null,
            einkGrayscaleCovers = true,
            onBack = {},
            onAdd = {},
            onDismissNotice = {},
            onOpenSource = {},
        )
    }

    @Test
    fun downloadsNormal() = captureScreenshot("downloads_normal", eink = false) {
        DownloadsScreen(
            state = downloadsState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun downloadsDark() = captureScreenshot("downloads_dark", eink = false, darkTheme = true) {
        DownloadsScreen(
            state = downloadsState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun downloadsEink() = captureScreenshot("downloads_eink", eink = true) {
        DownloadsScreen(
            state = downloadsState(),
            onPause = {},
            onResume = {},
            onRetry = {},
            onCancelRequest = {},
            onChooseFile = {},
            onPickFolder = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun torboxPickerNormal() = captureScreenshot("torbox_picker_normal", eink = false) {
        TorBoxFilePicker(picker = torboxPickerState(), onPick = {}, onDismiss = {})
    }

    @Test
    fun torboxPickerDark() = captureScreenshot("torbox_picker_dark", eink = false, darkTheme = true) {
        TorBoxFilePicker(picker = torboxPickerState(), onPick = {}, onDismiss = {})
    }

    @Test
    fun torboxPickerEink() = captureScreenshot("torbox_picker_eink", eink = true) {
        TorBoxFilePicker(picker = torboxPickerState(), onPick = {}, onDismiss = {})
    }

    @Test
    fun libraryWorkDetailNormal() = captureScreenshot("library_work_detail_normal", eink = false) {
        LibraryWorkDetailScreen(
            workId = SCREENSHOT_WORK_ID,
            detailState = libraryDetailState(),
            message = null,
            einkGrayscaleCovers = false,
            onDismissMessage = {},
            onBack = {},
            onOpenAsset = {},
            onShareAsset = {},
            onViewInDownloads = {},
            onDeleteAssetRequest = {},
            onDeleteWorkRequest = {},
        )
    }

    @Test
    fun libraryWorkDetailDark() = captureScreenshot("library_work_detail_dark", eink = false, darkTheme = true) {
        LibraryWorkDetailScreen(
            workId = SCREENSHOT_WORK_ID,
            detailState = libraryDetailState(),
            message = null,
            einkGrayscaleCovers = false,
            onDismissMessage = {},
            onBack = {},
            onOpenAsset = {},
            onShareAsset = {},
            onViewInDownloads = {},
            onDeleteAssetRequest = {},
            onDeleteWorkRequest = {},
        )
    }

    @Test
    fun libraryWorkDetailEink() = captureScreenshot("library_work_detail_eink", eink = true) {
        LibraryWorkDetailScreen(
            workId = SCREENSHOT_WORK_ID,
            detailState = libraryDetailState(),
            message = null,
            einkGrayscaleCovers = true,
            onDismissMessage = {},
            onBack = {},
            onOpenAsset = {},
            onShareAsset = {},
            onViewInDownloads = {},
            onDeleteAssetRequest = {},
            onDeleteWorkRequest = {},
        )
    }

    @Test
    fun downloadsCancelDialogEink() = captureScreenshot("downloads_cancel_dialog_eink", eink = true) {
        DownloadsCancelDialog(
            row = downloadsState().active.single(),
            onConfirm = {},
            onDismiss = {},
        )
    }

    @Test
    fun libraryDeleteAssetDialogEink() = captureScreenshot("library_delete_asset_dialog_eink", eink = true) {
        LibraryDeleteAssetDialog(onConfirm = {}, onDismiss = {})
    }

    @Test
    fun libraryDeleteWorkDialogEink() = captureScreenshot("library_delete_work_dialog_eink", eink = true) {
        LibraryDeleteWorkDialog(onConfirm = {}, onDismiss = {})
    }


    private fun searchSourceFailuresState() = SearchUiState(
        query = "Screenshot",
        availableSources = listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
        selectedSources = setOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
        sourceLabels = mapOf(
            SourceId.LIBGEN to "L",
            SourceId.ZLIBRARY to "Z",
            SourceId.ABB to "A",
        ),
        statuses = mapOf(
            SourceId.LIBGEN to SourceSearchStatus.Failed(
                SourceFailureReason.Blocked(
                    ChallengeSignal(ChallengeProvider.CLOUDFLARE, "cf-mitigated"),
                ),
            ),
            SourceId.ABB to SourceSearchStatus.Failed(SourceFailureReason.Timeout),
            SourceId.ZLIBRARY to SourceSearchStatus.Failed(
                SourceFailureReason.RateLimited(Duration.ofMinutes(5)),
            ),
        ),
        results = emptyList(),
        page = 1,
        searching = false,
    )

    private fun downloadsFailedState() = downloadsState().copy(
        active = emptyList(),
        failed = listOf(
            DownloadRow(
                jobId = "screenshot-failed-job",
                assetId = "screenshot-failed-asset",
                workId = "screenshot-failed-work",
                title = "The Screenshot Failed Download",
                kind = DownloadKind.HTTP,
                state = DownloadState.FAILED,
                phaseText = "Failed",
                isSelectionRequired = false,
                progress = null,
                bytesDownloaded = null,
                bytesTotal = null,
                speedBytesPerSecond = null,
                errorMessage = "Screenshot download error",
                torboxActiveDownloads = null,
                torboxActiveLimit = null,
                createdAt = 1L,
                updatedAt = 2L,
                noFolderSet = false,
                format = AssetFormat.EPUB,
                assetSizeBytes = 12_582_912L,
            ),
        ),
    )

    private fun downloadsDownloadedState() = DownloadsUiState(
        active = emptyList(),
        failed = emptyList(),
        downloaded = listOf(
            DownloadedRow(
                assetId = "screenshot-downloaded-asset",
                workId = "screenshot-downloaded-work",
                title = "The Screenshot Downloaded Book",
                format = AssetFormat.EPUB,
                localState = LocalState.READY,
                statusText = "Downloaded",
                sizeBytes = 1_234_567L,
            ),
        ),
        folderAccessible = true,
    )

    private fun downloadsEmptyState() = DownloadsUiState(
        active = emptyList(),
        failed = emptyList(),
        downloaded = emptyList(),
        folderAccessible = true,
    )

    private fun screenshotItem() = SourceItem(
        sourceId = SourceId.LIBGEN,
        sourceRef = "screenshot-ref",
        sourceUrl = "https://example.invalid/screenshot-ref",
        title = "The Screenshot Search Result",
        author = "Screenshot Search Author",
        coverUrl = null,
        year = 2026,
        mediaType = MediaType.EBOOK,
        format = AssetFormat.EPUB,
        sizeBytes = 1_234_567L,
        hashType = HashType.MD5,
        hashValue = "0123456789abcdef0123456789abcdef",
    )

    private fun screenshotResult(): SearchResult {
        val item = screenshotItem()
        return SearchResult(
            contentKey = item.contentKey,
            occurrences = listOf(SearchOccurrence(item, isPrimary = true)),
        )
    }

    private fun searchResultState() = SearchUiState(
        query = "Screenshot",
        availableSources = listOf(SourceId.LIBGEN),
        selectedSources = setOf(SourceId.LIBGEN),
        results = listOf(screenshotResult()),
        page = 1,
    )

    private fun searchDetail(): SearchDetailUiState.Ready {
        val item = screenshotItem().copy(
            title = "The Screenshot Search Detail",
            description = "A distinctive screenshot search detail description.",
            coverUrl = null,
        )
        return SearchDetailUiState.Ready(
            result = screenshotResult(),
            displayedItem = item,
            detailsUnavailable = false,
            magnetUri = null,
        )
    }

    private fun downloadsState() = DownloadsUiState(
        active = listOf(
            DownloadRow(
                jobId = "screenshot-job",
                assetId = "screenshot-asset",
                workId = "screenshot-work",
                title = "The Screenshot Download Title",
                kind = DownloadKind.HTTP,
                state = DownloadState.DEVICE_DOWNLOADING,
                phaseText = "Downloading",
                isSelectionRequired = false,
                progress = 0.42f,
                bytesDownloaded = 5_242_880L,
                bytesTotal = 12_582_912L,
                speedBytesPerSecond = 1_048_576L,
                errorMessage = null,
                torboxActiveDownloads = null,
                torboxActiveLimit = null,
                createdAt = 1L,
                updatedAt = 2L,
                noFolderSet = false,
                format = AssetFormat.EPUB,
                assetSizeBytes = 12_582_912L,
            ),
        ),
        folderAccessible = true,
    )

    private fun torboxPickerState() = TorBoxPickerUiState(
        jobId = "screenshot-job",
        title = "The Screenshot TorBox Title",
        candidates = listOf(
            TorBoxPickerCandidateUi(
                id = 1L,
                name = "The Screenshot Audio Part One.mp3",
                sizeText = "12 MB",
            ),
            TorBoxPickerCandidateUi(
                id = 2L,
                name = "The Screenshot Audio Part Two.mp3",
                sizeText = "9 MB",
            ),
        ),
        isLoading = false,
    )

    private fun libraryDetailState(): LibraryDetailUiState.Ready = LibraryDetailUiState.Ready(
        detail = LibraryWorkDetail(
            workId = SCREENSHOT_WORK_ID,
            title = "The Screenshot Library Work Detail",
            author = "Screenshot Detail Author",
            narrator = null,
            description = "A distinctive screenshot library detail description.",
            language = "English",
            publisher = null,
            year = 2026,
            assets = listOf(
                LibraryAssetDetail(
                    assetId = "screenshot-asset-detail",
                    format = AssetFormat.EPUB,
                    mediaType = MediaType.EBOOK,
                    localState = LocalState.READY,
                    statusText = "Downloaded",
                    sizeBytes = 1_234_567L,
                    sourceLabels = listOf("LibGen"),
                    canOpenShare = true,
                    magnetUri = null,
                    showInDownloads = false,
                ),
            ),
            coverUrl = null,
            embeddedCover = null,
        ),
    )

    private companion object {
        const val SCREENSHOT_WORK_ID = "screenshot-work-detail"
    }
}
