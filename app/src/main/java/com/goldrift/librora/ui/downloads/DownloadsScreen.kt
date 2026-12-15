package com.goldrift.librora.ui.downloads

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraAlertDialog
import com.goldrift.librora.core.design.LibroraDialogTextButton
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.core.design.LibroraTopBarIconButton
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.ui.eink.LibroraProgress
import com.goldrift.librora.ui.library.LibraryMessage
import com.goldrift.librora.ui.library.libraryMessageRes

@Composable
fun DownloadsRoute(
    viewModel: DownloadsViewModel,
    onOpenSettings: (() -> Unit)? = null,
    onWorkClick: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var pendingCancel by remember { mutableStateOf<DownloadRow?>(null) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.onFolderPicked(it.toString()) }
    }
    val pickFolder = { folderPicker.launch(null) }
    val requestNotification = rememberNotificationPermissionRequest()

    DownloadsScreen(
        state = state,
        onPause = viewModel::pause,
        onResume = { jobId ->
            if (!state.folderAccessible) pickFolder()
            else {
                requestNotification()
                viewModel.resume(jobId)
            }
        },
        onRetry = { jobId ->
            if (!state.folderAccessible) pickFolder()
            else {
                requestNotification()
                viewModel.retry(jobId)
            }
        },
        onCancelRequest = { pendingCancel = it },
        onChooseFile = { row -> viewModel.openPicker(row.jobId, row.title) },
        onPickFolder = pickFolder,
        onDismissFolderMessage = viewModel::dismissFolderMessage,
        onOpenSettings = onOpenSettings,
        onOpenWork = onWorkClick,
        onClearDownloaded = viewModel::clearDownloaded,
        onOpenAsset = viewModel::openAsset,
        onShareAsset = viewModel::shareAsset,
        onDismissMessage = viewModel::dismissMessage,
        modifier = modifier,
    )

    state.picker?.let { picker ->
        TorBoxFilePicker(
            picker = picker,
            onPick = { fileId ->
                if (!state.folderAccessible) pickFolder()
                else {
                    requestNotification()
                    viewModel.pickCandidate(fileId)
                }
            },
            onDismiss = { viewModel.closePicker() },
        )
    }

    pendingCancel?.let { row ->
        DownloadsCancelDialog(
            row = row,
            onConfirm = {
                viewModel.cancel(row.jobId)
                pendingCancel = null
            },
            onDismiss = { pendingCancel = null },
        )
    }
}

@Composable
internal fun DownloadsCancelDialog(
    row: DownloadRow,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    LibroraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = DOWNLOADS_CANCEL_TITLE) },
        text = { Text(text = downloadsCancelBody(row.title)) },
        confirmButton = {
            LibroraDialogTextButton(onClick = onConfirm) {
                Text(text = stringResource(R.string.downloads_cancel_confirm))
            }
        },
        dismissButton = {
            LibroraDialogTextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.downloads_keep_download))
            }
        },
    )
}

@Composable
internal fun rememberNotificationPermissionRequest(): () -> Unit {
    val context = LocalContext.current
    var requested by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        if (Build.VERSION.SDK_INT >= 33 &&
            !requested &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requested = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DownloadsScreen(
    state: DownloadsUiState,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancelRequest: (DownloadRow) -> Unit,
    onChooseFile: (DownloadRow) -> Unit,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    onOpenWork: (String) -> Unit = {},
    onOpenAsset: (String) -> Unit = {},
    onShareAsset: (String) -> Unit = {},
    onDismissMessage: () -> Unit = {},
    onClearDownloaded: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val eink = LocalEinkEnabled.current
    if (eink) {
        EinkDownloadsLayout(
            state = state,
            onPause = onPause,
            onResume = onResume,
            onRetry = onRetry,
            onCancelRequest = onCancelRequest,
            onChooseFile = onChooseFile,
            onPickFolder = onPickFolder,
            onDismissFolderMessage = onDismissFolderMessage,
            onOpenSettings = onOpenSettings,
            onOpenWork = onOpenWork,
            onOpenAsset = onOpenAsset,
            onShareAsset = onShareAsset,
            onDismissMessage = onDismissMessage,
            onClearDownloaded = onClearDownloaded,
            modifier = modifier,
        )
        return
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.downloads_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (onOpenSettings != null) {
                        LibroraTopBarIconButton(
                            icon = LibroraIcons.Settings,
                            contentDescription = stringResource(R.string.search_open_settings),
                            onClick = onOpenSettings,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        DownloadsLazyContent(
            state = state,
            eink = false,
            onPause = onPause,
            onResume = onResume,
            onRetry = onRetry,
            onCancelRequest = onCancelRequest,
            onChooseFile = onChooseFile,
            onPickFolder = onPickFolder,
            onDismissFolderMessage = onDismissFolderMessage,
            onOpenWork = onOpenWork,
            onOpenAsset = onOpenAsset,
            onShareAsset = onShareAsset,
            onDismissMessage = onDismissMessage,
            onClearDownloaded = onClearDownloaded,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                horizontal = LibroraDimens.ScreenHorizontalPadding,
                vertical = 12.dp,
            ),
        )
    }
}

@Composable
private fun EinkDownloadsLayout(
    state: DownloadsUiState,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancelRequest: (DownloadRow) -> Unit,
    onChooseFile: (DownloadRow) -> Unit,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    onOpenWork: (String) -> Unit = {},
    onOpenAsset: (String) -> Unit = {},
    onShareAsset: (String) -> Unit = {},
    onDismissMessage: () -> Unit = {},
    onClearDownloaded: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.downloads_title),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                )
                if (onOpenSettings != null) {
                    LibroraTopBarIconButton(
                        icon = LibroraIcons.Settings,
                        contentDescription = stringResource(R.string.search_open_settings),
                        onClick = onOpenSettings,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
            DownloadsLazyContent(
                state = state,
                eink = true,
                onPause = onPause,
                onResume = onResume,
                onRetry = onRetry,
                onCancelRequest = onCancelRequest,
                onChooseFile = onChooseFile,
                onPickFolder = onPickFolder,
                onDismissFolderMessage = onDismissFolderMessage,
                onOpenWork = onOpenWork,
                onOpenAsset = onOpenAsset,
                onShareAsset = onShareAsset,
                onDismissMessage = onDismissMessage,
                onClearDownloaded = onClearDownloaded,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun DownloadsLazyContent(
    state: DownloadsUiState,
    eink: Boolean,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancelRequest: (DownloadRow) -> Unit,
    onChooseFile: (DownloadRow) -> Unit,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    onOpenWork: (String) -> Unit,
    onOpenAsset: (String) -> Unit,
    onShareAsset: (String) -> Unit,
    onDismissMessage: () -> Unit,
    onClearDownloaded: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showFolderBanner(state) || state.folderMessage == DownloadsFolderMessage.REFUSED) {
            item(key = "folder_banner") {
                FolderBanner(
                    state = state,
                    eink = eink,
                    onPickFolder = onPickFolder,
                    onDismissFolderMessage = onDismissFolderMessage,
                )
            }
        }

        state.message?.let { message ->
            item(key = "message") {
                RowMessageBanner(
                    message = message,
                    eink = eink,
                    onDismiss = onDismissMessage,
                )
            }
        }

        val allEmpty = state.active.isEmpty() && state.failed.isEmpty() && state.downloaded.isEmpty()
        if (allEmpty) {
            item(key = "empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.downloads_empty_title),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.downloads_empty_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        if (state.active.isNotEmpty()) {
            item(key = "header_active") {
                LibroraSectionHeader(title = stringResource(R.string.downloads_active))
            }
            items(items = state.active, key = { "active-${it.jobId}" }) { row ->
                DownloadRowItem(
                    row = row,
                    eink = eink,
                    onPause = onPause,
                    onResume = onResume,
                    onRetry = onRetry,
                    onCancelRequest = onCancelRequest,
                    onChooseFile = onChooseFile,
                )
            }
        }

        if (state.failed.isNotEmpty()) {
            item(key = "header_failed") {
                LibroraSectionHeader(title = stringResource(R.string.downloads_failed))
            }
            items(items = state.failed, key = { "failed-${it.jobId}" }) { row ->
                DownloadRowItem(
                    row = row,
                    eink = eink,
                    onPause = onPause,
                    onResume = onResume,
                    onRetry = onRetry,
                    onCancelRequest = onCancelRequest,
                    onChooseFile = onChooseFile,
                )
            }
        }

        if (state.downloaded.isNotEmpty()) {
            item(key = "header_downloaded") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LibroraSectionHeader(title = stringResource(R.string.downloads_downloaded))
                    // LibroraSectionHeader pads 10dp under its text; match it so the two centres line up.
                    Box(modifier = Modifier.padding(bottom = 10.dp)) {
                        DownloadTextButton(
                            text = stringResource(R.string.downloads_clear_downloaded),
                            onClick = onClearDownloaded,
                            eink = eink,
                        )
                    }
                }
            }
            items(items = state.downloaded, key = { "downloaded-${it.assetId}" }) { row ->
                DownloadedRowItem(
                    row = row,
                    eink = eink,
                    onOpenWork = { onOpenWork(row.workId) },
                    onOpen = { onOpenAsset(row.assetId) },
                    onShare = { onShareAsset(row.assetId) },
                )
            }
        }
    }
}

@Composable
private fun DownloadedRowItem(
    row: DownloadedRow,
    eink: Boolean,
    onOpenWork: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
) {
    val formatSize = listOfNotNull(
        row.format.name,
        row.sizeBytes?.let { formatDownloadSize(it) },
    ).joinToString(separator = " · ")
    Surface(
        onClick = onOpenWork,
        modifier = Modifier.fillMaxWidth(),
        shape = if (eink) MaterialTheme.shapes.small else MaterialTheme.shapes.large,
        color = if (eink) {
            MaterialTheme.colorScheme.background
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (row.title.isNotBlank()) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (formatSize.isNotEmpty()) {
                Text(
                    text = formatSize,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (row.localState != LocalState.READY) {
                Text(
                    text = row.statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (row.localState == LocalState.READY) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DownloadTextButton(
                        text = stringResource(R.string.library_action_open),
                        onClick = onOpen,
                        eink = eink,
                    )
                    DownloadTextButton(
                        text = stringResource(R.string.library_action_share),
                        onClick = onShare,
                        eink = eink,
                    )
                }
            }
        }
    }
}

@Composable
private fun RowMessageBanner(
    message: LibraryMessage,
    eink: Boolean,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (eink) {
            MaterialTheme.colorScheme.background
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        contentColor = if (eink) {
            MaterialTheme.colorScheme.onBackground
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        },
        border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = stringResource(libraryMessageRes(message)), style = MaterialTheme.typography.bodyMedium)
            DownloadTextButton(
                text = stringResource(R.string.downloads_dismiss),
                onClick = onDismiss,
                eink = eink,
            )
        }
    }
}

@Composable
private fun FolderBanner(
    state: DownloadsUiState,
    eink: Boolean,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
) {
    val refused = state.folderMessage == DownloadsFolderMessage.REFUSED
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (eink) {
            MaterialTheme.colorScheme.background
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        contentColor = if (eink) {
            MaterialTheme.colorScheme.onBackground
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        },
        border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(
                    if (refused) R.string.downloads_folder_refused else R.string.downloads_folder_banner_body,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            LibroraOutlinedButton(
                text = stringResource(R.string.downloads_choose_folder),
                onClick = onPickFolder,
            )
            if (refused) {
                DownloadTextButton(
                    text = stringResource(R.string.downloads_dismiss),
                    onClick = onDismissFolderMessage,
                    eink = eink,
                )
            }
        }
    }
}

@Composable
private fun DownloadRowItem(
    row: DownloadRow,
    eink: Boolean,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancelRequest: (DownloadRow) -> Unit,
    onChooseFile: (DownloadRow) -> Unit,
) {
    val formatSize = listOfNotNull(
        row.format?.name,
        downloadSizeText(row).takeIf { it.isNotEmpty() },
    ).joinToString(separator = " · ")
    val controls = downloadControls(row)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = if (eink) MaterialTheme.shapes.small else MaterialTheme.shapes.large,
        color = if (eink) {
            MaterialTheme.colorScheme.background
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (row.title.isNotBlank()) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (formatSize.isNotEmpty()) {
                Text(
                    text = formatSize,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = row.phaseText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (eink) {
                // Whole-percent Int: chunk updates within the same bucket do not change this parameter.
                val percent = einkPercent(row)
                if (percent != null) {
                    EinkPercentText(percent = percent)
                } else {
                    val progressText = downloadProgressText(row)
                    if (progressText.isNotEmpty()) {
                        Text(text = progressText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                val percent = downloadPercent(row)
                if (percent != null) {
                    LibroraProgress(progress = row.progress ?: (percent / 100f))
                    val progressText = downloadProgressText(row)
                    if (progressText.isNotEmpty()) {
                        Text(text = progressText, style = MaterialTheme.typography.bodySmall)
                    }
                } else if (row.bytesDownloaded != null) {
                    val progressText = downloadProgressText(row)
                    if (progressText.isNotEmpty()) {
                        Text(text = progressText, style = MaterialTheme.typography.bodySmall)
                    }
                }
                downloadSpeedText(row)?.let { speed ->
                    Text(
                        text = speed,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (row.errorMessage != null && row.state == DownloadState.FAILED) {
                Text(
                    text = row.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eink) {
                        MaterialTheme.colorScheme.onBackground
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }

            if (controls.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (DownloadControl.PAUSE in controls) {
                        DownloadTextButton(
                            text = stringResource(R.string.downloads_pause),
                            onClick = { onPause(row.jobId) },
                            eink = eink,
                        )
                    }
                    if (DownloadControl.RESUME in controls) {
                        DownloadTextButton(
                            text = stringResource(R.string.downloads_resume),
                            onClick = { onResume(row.jobId) },
                            eink = eink,
                        )
                    }
                    if (DownloadControl.RETRY in controls) {
                        DownloadTextButton(
                            text = stringResource(R.string.downloads_retry),
                            onClick = { onRetry(row.jobId) },
                            eink = eink,
                        )
                    }
                    if (DownloadControl.CHOOSE_FILE in controls) {
                        DownloadTextButton(
                            text = stringResource(R.string.downloads_choose_file),
                            onClick = { onChooseFile(row) },
                            eink = eink,
                        )
                    }
                    if (DownloadControl.CANCEL in controls) {
                        DownloadTextButton(
                            text = stringResource(R.string.downloads_cancel),
                            onClick = { onCancelRequest(row) },
                            eink = eink,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EinkPercentText(percent: Int) {
    Text(
        text = stringResource(R.string.progress_percent, percent),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun DownloadTextButton(
    text: String,
    onClick: () -> Unit,
    eink: Boolean,
) {
    if (eink) {
        Surface(
            onClick = onClick,
            modifier = Modifier.heightIn(min = LibroraDimens.MinTapTarget),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = text, style = MaterialTheme.typography.labelLarge)
            }
        }
    } else {
        TextButton(onClick = onClick) {
            Text(text = text)
        }
    }
}
