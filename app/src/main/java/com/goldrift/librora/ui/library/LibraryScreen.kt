package com.goldrift.librora.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraShapes
import com.goldrift.librora.core.design.LibroraTopBarIconButton
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.ui.cover.LibroraCoverImage

internal val SUPPORTED_IMPORT_MIME_TYPES = arrayOf(
    "application/epub+zip",
    "application/pdf",
    "audio/mp4",
    "audio/mpeg",
    "audio/flac",
    "audio/ogg",
    "audio/wav",
    "audio/aac",
)

internal enum class LibraryEmptyKind { EMPTY, NO_MATCHES }

// No works at all wins over any filter (an unused tag id is also ignored by the VM,
// so it cannot explain empty rows either).
internal fun libraryEmptyKind(state: LibraryViewModelState): LibraryEmptyKind {
    if (!state.hasAnyWorks) return LibraryEmptyKind.EMPTY
    val tagActive = state.tagId != null && state.availableTags.any { it.id == state.tagId }
    return if (state.query.isNotBlank() || state.mediaType != null || tagActive) {
        LibraryEmptyKind.NO_MATCHES
    } else {
        LibraryEmptyKind.EMPTY
    }
}

@Composable
fun LibraryRoute(
    viewModel: LibraryViewModel,
    onWorkClick: (String) -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.onFolderPicked(it.toString()) }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.importUris(uris)
    }
    LibraryScreen(
        state = state,
        onQueryChange = viewModel::onQueryChange,
        onMediaTypeChange = viewModel::onMediaTypeChange,
        onTagChange = viewModel::onTagChange,
        onSortChange = viewModel::onSortChange,
        onPickFolder = { folderPicker.launch(null) },
        onDismissFolderMessage = viewModel::dismissFolderMessage,
        onDismissMessage = viewModel::dismissMessage,
        onImportFiles = { importPicker.launch(SUPPORTED_IMPORT_MIME_TYPES) },
        onImportFromFolder = viewModel::importFromFolder,
        onDismissImportReport = viewModel::dismissImportReport,
        onWorkClick = onWorkClick,
        onOpenSettings = onOpenSettings,
        onCoverVisible = viewModel::ensureCover,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibraryScreen(
    state: LibraryViewModelState,
    onQueryChange: (String) -> Unit,
    onMediaTypeChange: (MediaType?) -> Unit,
    onTagChange: (String?) -> Unit,
    onSortChange: (LibrarySort) -> Unit,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    onDismissMessage: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFromFolder: () -> Unit,
    onDismissImportReport: () -> Unit,
    onWorkClick: (String) -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    onCoverVisible: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val eink = LocalEinkEnabled.current
    if (eink) {
        EinkLibraryLayout(
            state = state,
            onQueryChange = onQueryChange,
            onMediaTypeChange = onMediaTypeChange,
            onTagChange = onTagChange,
            onSortChange = onSortChange,
            onPickFolder = onPickFolder,
            onDismissFolderMessage = onDismissFolderMessage,
            onDismissMessage = onDismissMessage,
            onImportFiles = onImportFiles,
            onImportFromFolder = onImportFromFolder,
            onDismissImportReport = onDismissImportReport,
            onWorkClick = onWorkClick,
            onOpenSettings = onOpenSettings,
            onCoverVisible = onCoverVisible,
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
                        text = stringResource(R.string.library_title),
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
        LibraryLazyContent(
            state = state,
            eink = false,
            onQueryChange = onQueryChange,
            onMediaTypeChange = onMediaTypeChange,
            onTagChange = onTagChange,
            onSortChange = onSortChange,
            onPickFolder = onPickFolder,
            onDismissFolderMessage = onDismissFolderMessage,
            onDismissMessage = onDismissMessage,
            onImportFiles = onImportFiles,
            onImportFromFolder = onImportFromFolder,
            onDismissImportReport = onDismissImportReport,
            onWorkClick = onWorkClick,
            onCoverVisible = onCoverVisible,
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
private fun EinkLibraryLayout(
    state: LibraryViewModelState,
    onQueryChange: (String) -> Unit,
    onMediaTypeChange: (MediaType?) -> Unit,
    onTagChange: (String?) -> Unit,
    onSortChange: (LibrarySort) -> Unit,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    onDismissMessage: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFromFolder: () -> Unit,
    onDismissImportReport: () -> Unit,
    onWorkClick: (String) -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    onCoverVisible: (String) -> Unit,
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
                    text = stringResource(R.string.library_title),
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
            LibraryLazyContent(
                state = state,
                eink = true,
                onQueryChange = onQueryChange,
                onMediaTypeChange = onMediaTypeChange,
                onTagChange = onTagChange,
                onSortChange = onSortChange,
                onPickFolder = onPickFolder,
                onDismissFolderMessage = onDismissFolderMessage,
                onDismissMessage = onDismissMessage,
                onImportFiles = onImportFiles,
                onImportFromFolder = onImportFromFolder,
                onDismissImportReport = onDismissImportReport,
                onWorkClick = onWorkClick,
                onCoverVisible = onCoverVisible,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryLazyContent(
    state: LibraryViewModelState,
    eink: Boolean,
    onQueryChange: (String) -> Unit,
    onMediaTypeChange: (MediaType?) -> Unit,
    onTagChange: (String?) -> Unit,
    onSortChange: (LibrarySort) -> Unit,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    onDismissMessage: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFromFolder: () -> Unit,
    onDismissImportReport: () -> Unit,
    onWorkClick: (String) -> Unit,
    onCoverVisible: (String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "library_controls") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LibrarySearchField(
                    query = state.query,
                    onQueryChange = onQueryChange,
                    eink = eink,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LibraryChoiceChip(
                        text = stringResource(R.string.search_filter_all),
                        selected = state.mediaType == null,
                        onClick = { onMediaTypeChange(null) },
                        eink = eink,
                    )
                    LibraryChoiceChip(
                        text = stringResource(R.string.search_filter_ebooks),
                        selected = state.mediaType == MediaType.EBOOK,
                        onClick = { onMediaTypeChange(MediaType.EBOOK) },
                        eink = eink,
                    )
                    LibraryChoiceChip(
                        text = stringResource(R.string.search_filter_audiobooks),
                        selected = state.mediaType == MediaType.AUDIOBOOK,
                        onClick = { onMediaTypeChange(MediaType.AUDIOBOOK) },
                        eink = eink,
                    )
                }
                if (state.availableTags.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.library_tags_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LibraryChoiceChip(
                            text = stringResource(R.string.search_filter_all),
                            selected = state.tagId == null,
                            onClick = { onTagChange(null) },
                            eink = eink,
                        )
                        state.availableTags.forEach { tag ->
                            LibraryChoiceChip(
                                text = tag.name,
                                selected = state.tagId == tag.id,
                                onClick = { onTagChange(tag.id) },
                                eink = eink,
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.library_sort_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (eink) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LibrarySort.entries.forEach { sort ->
                            LibraryChoiceChip(
                                text = stringResource(sortLabelRes(sort)),
                                selected = state.sort == sort,
                                onClick = { onSortChange(sort) },
                                eink = true,
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LibrarySort.entries.forEach { sort ->
                            LibraryChoiceChip(
                                text = stringResource(sortLabelRes(sort)),
                                selected = state.sort == sort,
                                onClick = { onSortChange(sort) },
                                eink = false,
                            )
                        }
                    }
                }
            }
        }

        if (state.folderAccessible) {
            item(key = "import_files") {
                LibroraOutlinedButton(
                    text = stringResource(R.string.library_import_files),
                    onClick = onImportFiles,
                )
            }
        }

        if (state.folderAccessible && state.folderCandidateCount > 0) {
            item(key = "import_from_folder") {
                LibroraOutlinedButton(
                    text = stringResource(R.string.library_import_from_folder, state.folderCandidateCount),
                    onClick = onImportFromFolder,
                )
            }
        }

        when (val importState = state.importState) {
            is LibraryImportState.Importing -> item(key = "import_state") {
                Text(
                    text = if (importState.currentFileName.isBlank()) {
                        stringResource(R.string.library_importing, importState.current, importState.total)
                    } else {
                        stringResource(
                            R.string.library_importing_file,
                            importState.current,
                            importState.total,
                            importState.currentFileName,
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            is LibraryImportState.Report -> item(key = "import_state") {
                LibraryImportReportBlock(
                    lines = importState.lines,
                    onDismiss = onDismissImportReport,
                    eink = eink,
                )
            }
            null -> Unit
        }

        if (!state.folderAccessible || state.folderMessage == LibraryFolderMessage.REFUSED) {
            item(key = "folder_banner") {
                LibraryFolderBanner(
                    state = state,
                    eink = eink,
                    onPickFolder = onPickFolder,
                    onDismissFolderMessage = onDismissFolderMessage,
                )
            }
        }

        state.message?.let { message ->
            item(key = "library_message") {
                LibraryMessageBlock(message = message, onDismiss = onDismissMessage, eink = eink)
            }
        }

        if (state.rows.isEmpty()) {
            item(key = "empty") {
                val noMatches = libraryEmptyKind(state) == LibraryEmptyKind.NO_MATCHES
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (noMatches) R.string.library_no_matches_title else R.string.library_empty_title,
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(
                            if (noMatches) R.string.library_no_matches_body else R.string.library_empty_body,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        items(items = state.rows, key = { it.workId }) { row ->
            LibraryRowItem(
                row = row,
                eink = eink,
                einkGrayscaleCovers = state.einkGrayscaleCovers,
                onClick = { onWorkClick(row.workId) },
                onCoverVisible = onCoverVisible,
            )
        }
    }
}

@Composable
private fun LibrarySearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    eink: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = LibroraShapes.pill(eink),
        color = if (eink) {
            MaterialTheme.colorScheme.background
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = LibroraDimens.MinTapTarget),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            placeholder = {
                Text(
                    text = stringResource(R.string.library_search_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                Icon(imageVector = LibroraIcons.Search, contentDescription = null)
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = if (eink) Modifier.size(LibroraDimens.MinTapTarget) else Modifier,
                    ) {
                        Icon(
                            imageVector = LibroraIcons.Close,
                            contentDescription = stringResource(R.string.search_clear),
                        )
                    }
                }
            },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun LibraryChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    eink: Boolean,
) {
    if (eink) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .heightIn(min = LibroraDimens.MinTapTarget)
                .semantics {
                    role = Role.RadioButton
                    this.selected = selected
                },
            shape = MaterialTheme.shapes.small,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.background
            },
            contentColor = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onBackground
            },
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = { Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
    }
}

@Composable
private fun LibraryFolderBanner(
    state: LibraryViewModelState,
    eink: Boolean,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
) {
    val refused = state.folderMessage == LibraryFolderMessage.REFUSED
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
                LibraryTextButton(
                    text = stringResource(R.string.downloads_dismiss),
                    onClick = onDismissFolderMessage,
                    eink = eink,
                )
            }
        }
    }
}

@Composable
private fun LibraryMessageBlock(
    message: LibraryMessage,
    onDismiss: () -> Unit,
    eink: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = if (eink) MaterialTheme.shapes.small else MaterialTheme.shapes.large,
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(libraryMessageRes(message)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onDismiss,
                modifier = if (eink) Modifier.size(LibroraDimens.MinTapTarget) else Modifier,
            ) {
                Icon(
                    imageVector = LibroraIcons.Close,
                    contentDescription = stringResource(R.string.search_notice_dismiss),
                )
            }
        }
    }
}

@Composable
private fun LibraryImportReportBlock(
    lines: List<String>,
    onDismiss: () -> Unit,
    eink: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = if (eink) MaterialTheme.shapes.small else MaterialTheme.shapes.large,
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
            lines.forEach { line ->
                Text(text = line, style = MaterialTheme.typography.bodyMedium)
            }
            LibraryTextButton(
                text = stringResource(R.string.downloads_dismiss),
                onClick = onDismiss,
                eink = eink,
            )
        }
    }
}

@Composable
private fun LibraryRowItem(
    row: LibraryRow,
    eink: Boolean,
    einkGrayscaleCovers: Boolean,
    onClick: () -> Unit,
    onCoverVisible: (String) -> Unit,
) {
    LaunchedEffect(row.workId) { onCoverVisible(row.workId) }
    val imported = stringResource(R.string.library_imported)
    val metaLine = listOfNotNull(
        row.year?.toString(),
        imported.takeIf { row.imported },
        row.tagNames.takeIf { it.isNotEmpty() }?.joinToString(", "),
    ).joinToString(separator = " · ")

    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = LibroraDimens.MinTapTarget),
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
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            LibroraCoverImage(
                coverUrl = row.coverUrl,
                embeddedCover = row.embeddedCover,
                mediaType = row.mediaType,
                einkGrayscaleCovers = einkGrayscaleCovers,
                modifier = Modifier.size(48.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!row.author.isNullOrBlank()) {
                Text(
                    text = row.author,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!row.narrator.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.library_narrator, row.narrator),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (metaLine.isNotEmpty()) {
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                row.assets.forEach { asset ->
                    LibraryAssetBadge(
                        text = "${asset.format.name} · ${libraryAssetStatusText(asset.localState)}",
                        eink = eink,
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun LibraryAssetBadge(text: String, eink: Boolean) {
    Surface(
        shape = LibroraShapes.pill(eink),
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
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun LibraryTextButton(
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

@StringRes
private fun sortLabelRes(sort: LibrarySort): Int = when (sort) {
    LibrarySort.TITLE -> R.string.library_sort_title
    LibrarySort.AUTHOR -> R.string.library_sort_author
    LibrarySort.YEAR -> R.string.library_sort_year
    LibrarySort.RECENT -> R.string.library_sort_recent
}
