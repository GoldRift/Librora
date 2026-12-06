package com.goldrift.librora.ui.search

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraScreen
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.core.design.LibroraSegmentedGroup
import com.goldrift.librora.core.design.LibroraSegmentedRow
import com.goldrift.librora.core.design.LibroraShapes
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.core.design.LibroraTonalButton
import com.goldrift.librora.core.design.LibroraTopBarIconButton
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.download.DownloadRefusal
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.domain.search.SearchOccurrence
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.domain.search.SourceFailureReason
import com.goldrift.librora.domain.search.SourceSearchStatus
import com.goldrift.librora.ui.eink.LibroraLoadingIndicator

private val MediaScopeLabels = listOf(
    R.string.search_filter_all,
    R.string.search_filter_ebooks,
    R.string.search_filter_audiobooks,
)

@Composable
fun SearchRoute(
    viewModel: SearchViewModel,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SearchScreen(
        state = state,
        onQueryChange = viewModel::onQueryChange,
        onSubmit = viewModel::submit,
        onRefresh = viewModel::refresh,
        onLoadMore = viewModel::loadMore,
        onToggleSource = viewModel::toggleSource,
        onSetMediaTypes = viewModel::setMediaTypes,
        onRetrySource = viewModel::retrySource,
        onAddResult = viewModel::addResult,
        onDismissNotice = viewModel::dismissNotice,
        onOpenSettings = onOpenSettings,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchScreen(
    state: SearchUiState,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleSource: (SourceId) -> Unit,
    onSetMediaTypes: (Set<MediaType>) -> Unit,
    onRetrySource: (SourceId) -> Unit,
    onAddResult: (SearchResult) -> Unit,
    onDismissNotice: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eink = LocalEinkEnabled.current

    LibroraScreen(
        title = stringResource(R.string.search_title),
        modifier = modifier,
        topBarActions = {
            LibroraTopBarIconButton(
                icon = LibroraIcons.Settings,
                contentDescription = stringResource(R.string.search_open_settings),
                onClick = onOpenSettings,
            )
        },
    ) {
        SearchField(
            query = state.query,
            onQueryChange = onQueryChange,
            onSearch = onSubmit,
            eink = eink,
        )

        Spacer(Modifier.height(12.dp))
        LibroraTonalButton(
            text = stringResource(R.string.search_refresh),
            onClick = onRefresh,
        )

        Spacer(Modifier.height(16.dp))
        MediaScopeGroup(
            eink = eink,
            selectedIndex = mediaScopeIndex(state.mediaTypes),
            onSelect = { index -> onSetMediaTypes(mediaTypesOf(index)) },
        )

        state.notice?.let { notice ->
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))
            NoticeBlock(notice = notice, onDismiss = onDismissNotice, eink = eink)
        }

        if (state.availableSources.isNotEmpty()) {
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))
            LibroraSectionHeader(title = stringResource(R.string.search_sources_header))
            SourceChips(
                sources = state.availableSources,
                selected = state.selectedSources,
                onToggle = onToggleSource,
                eink = eink,
            )
        }

        if (state.statuses.isNotEmpty()) {
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))
            LibroraSectionHeader(title = stringResource(R.string.search_status_header))
            SourceStatusList(statuses = state.statuses, onRetry = onRetrySource)
        }

        if (state.searching) {
            Spacer(Modifier.height(16.dp))
            LibroraLoadingIndicator()
        }

        if (state.results.isNotEmpty()) {
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.results.forEach { result ->
                    ResultEntry(
                        result = result,
                        eink = eink,
                        onAdd = { onAddResult(result) },
                    )
                }
            }
        }

        if (!state.searching && state.results.isEmpty() && state.page > 0) {
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))
            Text(
                text = stringResource(R.string.search_no_results),
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        // canLoadMore is already false while a search runs, so the button never shows mid-search.
        if (state.canLoadMore && !state.searching) {
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))
            LibroraOutlinedButton(
                text = stringResource(R.string.search_load_more),
                onClick = onLoadMore,
            )
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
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
            modifier = Modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            placeholder = {
                Text(
                    text = stringResource(R.string.search_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = LibroraIcons.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            imageVector = LibroraIcons.Close,
                            contentDescription = stringResource(R.string.search_clear),
                        )
                    }
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MediaScopeGroup(
    eink: Boolean,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    if (eink) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MediaScopeLabels.forEachIndexed { index, labelRes ->
                val isSelected = index == selectedIndex
                Surface(
                    onClick = { onSelect(index) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = LibroraDimens.MinTapTarget)
                        .semantics {
                            role = Role.RadioButton
                            selected = isSelected
                        },
                    shape = MaterialTheme.shapes.small,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.background
                    },
                    contentColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onBackground
                    },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        MediaScopeLabels.forEachIndexed { index, labelRes ->
            val checked = index == selectedIndex
            val weight = when (index) {
                0 -> 0.78f
                1 -> 1.0f
                else -> 1.38f
            }
            ToggleButton(
                checked = checked,
                onCheckedChange = { if (it) onSelect(index) },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    MediaScopeLabels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(weight)
                    .heightIn(min = 48.dp)
                    .semantics { role = Role.RadioButton },
            ) {
                if (checked) {
                    Icon(
                        imageVector = LibroraIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SourceChips(
    sources: List<SourceId>,
    selected: Set<SourceId>,
    onToggle: (SourceId) -> Unit,
    eink: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        sources.forEach { sourceId ->
            SourceChip(
                sourceId = sourceId,
                selected = sourceId in selected,
                onClick = { onToggle(sourceId) },
                eink = eink,
            )
        }
    }
}

@Composable
private fun SourceChip(
    sourceId: SourceId,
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
                    role = Role.Checkbox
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
                if (selected) {
                    Icon(
                        imageVector = LibroraIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(text = sourceLabel(sourceId), style = MaterialTheme.typography.labelLarge)
            }
        }
    } else {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = { Text(text = sourceLabel(sourceId)) },
            leadingIcon = if (selected) {
                {
                    Icon(
                        imageVector = LibroraIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun SourceStatusList(
    statuses: Map<SourceId, SourceSearchStatus>,
    onRetry: (SourceId) -> Unit,
) {
    val rows = statuses.entries.toList()
    LibroraSegmentedGroup {
        rows.forEachIndexed { index, row ->
            val status = row.value
            val failed = status is SourceSearchStatus.Failed
            LibroraSegmentedRow(
                index = index,
                count = rows.size,
                headline = sourceLabel(row.key),
                supporting = statusLabel(status),
                trailingContent = if (failed) {
                    {
                        Text(
                            text = stringResource(R.string.search_retry),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                } else {
                    null
                },
                onClick = if (failed) {
                    { onRetry(row.key) }
                } else {
                    null
                },
            )
        }
    }
}

private fun mediaScopeIndex(mediaTypes: Set<MediaType>): Int = when (mediaTypes) {
    setOf(MediaType.EBOOK) -> 1
    setOf(MediaType.AUDIOBOOK) -> 2
    else -> 0
}

private fun mediaTypesOf(index: Int): Set<MediaType> = when (index) {
    1 -> setOf(MediaType.EBOOK)
    2 -> setOf(MediaType.AUDIOBOOK)
    else -> emptySet()
}

@Composable
private fun sourceLabel(sourceId: SourceId): String = when (sourceId) {
    SourceId.ANNAS -> stringResource(R.string.search_source_annas)
    SourceId.LIBGEN -> stringResource(R.string.search_source_libgen)
    SourceId.ZLIBRARY -> stringResource(R.string.search_source_zlibrary)
    SourceId.WELIB -> stringResource(R.string.search_source_welib)
    SourceId.ABB -> stringResource(R.string.search_source_abb)
}

@Composable
private fun statusLabel(status: SourceSearchStatus): String = when (status) {
    SourceSearchStatus.Searching -> stringResource(R.string.search_status_searching)
    SourceSearchStatus.Degraded -> stringResource(R.string.search_status_degraded)
    SourceSearchStatus.Done -> stringResource(R.string.search_status_done)
    is SourceSearchStatus.Failed -> failureLabel(status.reason)
}

@Composable
private fun failureLabel(reason: SourceFailureReason): String = when (reason) {
    is SourceFailureReason.Blocked -> stringResource(R.string.search_status_blocked)
    is SourceFailureReason.RateLimited -> stringResource(R.string.search_status_rate_limited)
    is SourceFailureReason.Refused -> stringResource(R.string.search_status_refused)
    is SourceFailureReason.Error -> stringResource(R.string.search_status_failed)
    SourceFailureReason.Timeout -> stringResource(R.string.search_status_timeout)
}

@Composable
private fun ResultEntry(
    result: SearchResult,
    eink: Boolean,
    onAdd: () -> Unit,
) {
    val primary = result.primary.item
    val alsoOn = result.occurrences
        .filterNot { it.isPrimary }
        .map { sourceLabel(it.item.sourceId) }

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
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = primary.title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = metaLine(primary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProvenanceBadge(text = sourceLabel(primary.sourceId), eink = eink)
                if (alsoOn.isNotEmpty()) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.search_also_on),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        alsoOn.forEach { secondary ->
                            ProvenanceBadge(text = secondary, eink = eink)
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            LibroraTonalButton(
                text = stringResource(R.string.search_add),
                onClick = onAdd,
            )
        }
    }
}

@Composable
private fun ProvenanceBadge(text: String, eink: Boolean) {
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
private fun NoticeBlock(
    notice: SearchNotice,
    onDismiss: () -> Unit,
    eink: Boolean,
) {
    val context = LocalContext.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = if (eink) MaterialTheme.shapes.small else MaterialTheme.shapes.medium,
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
            Text(text = noticeText(notice), style = MaterialTheme.typography.bodyLarge)
            if (notice is SearchNotice.Magnet) {
                Text(
                    text = stringResource(R.string.search_copy_magnet),
                    style = MaterialTheme.typography.labelLarge,
                )
                LibroraOutlinedButton(
                    text = stringResource(R.string.search_copy_magnet_action),
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText(
                                context.getString(R.string.search_copy_magnet),
                                notice.magnet,
                            ),
                        )
                    },
                )
                SelectionContainer {
                    Text(text = notice.magnet, style = MaterialTheme.typography.bodyMedium)
                }
            }
            LibroraOutlinedButton(
                text = stringResource(R.string.search_notice_dismiss),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun noticeText(notice: SearchNotice): String = when (notice) {
    SearchNotice.Added -> stringResource(R.string.search_notice_added)
    SearchNotice.AddedRemote -> stringResource(R.string.search_notice_added_remote)
    SearchNotice.NoSource -> stringResource(R.string.search_notice_no_source)
    is SearchNotice.Magnet -> stringResource(R.string.search_notice_magnet)
    SearchNotice.Refused -> stringResource(R.string.search_notice_refused)
    is SearchNotice.NotQueued -> refusalText(notice.reason)
}

@Composable
private fun refusalText(reason: DownloadRefusal): String = when (reason) {
    DownloadRefusal.DUPLICATE_CONTENT_KEY -> stringResource(R.string.search_notice_not_queued_duplicate)
    DownloadRefusal.HOST_BUSY -> stringResource(R.string.search_notice_not_queued_host_busy)
    DownloadRefusal.NO_SLOT -> stringResource(R.string.search_notice_not_queued_no_slot)
    DownloadRefusal.ASSET_NOT_FOUND,
    DownloadRefusal.JOB_NOT_FOUND,
    DownloadRefusal.ALREADY_RUNNING,
    -> stringResource(R.string.search_notice_not_queued_failed)
}

private fun metaLine(item: SourceItem): String = listOfNotNull(
    item.author,
    item.year?.toString(),
    item.format?.name,
    item.sizeBytes?.let(::sizeLabel),
).joinToString(separator = " · ")

private fun sizeLabel(bytes: Long): String = when {
    bytes >= MEGABYTE -> "${bytes / MEGABYTE} MB"
    else -> "${bytes / KILOBYTE} KB"
}

private const val KILOBYTE = 1024L
private const val MEGABYTE = 1024L * KILOBYTE

private fun previewItem(sourceId: SourceId): SourceItem = SourceItem(
    sourceId = sourceId,
    sourceRef = "preview-${sourceId.name}",
    sourceUrl = "https://example.invalid/dune",
    title = "Dune",
    author = "Frank Herbert",
    year = 1965,
    mediaType = MediaType.EBOOK,
    format = AssetFormat.EPUB,
    sizeBytes = 2_097_152,
    hashType = HashType.MD5,
    hashValue = "0123456789abcdef0123456789abcdef",
)

private val PreviewState = SearchUiState(
    query = "dune",
    availableSources = listOf(SourceId.LIBGEN, SourceId.ZLIBRARY),
    selectedSources = setOf(SourceId.LIBGEN),
    results = listOf(
        SearchResult(
            contentKey = ContentKey.md5(MediaType.EBOOK, "0123456789abcdef0123456789abcdef"),
            occurrences = listOf(
                SearchOccurrence(previewItem(SourceId.LIBGEN), isPrimary = true),
                SearchOccurrence(previewItem(SourceId.ZLIBRARY), isPrimary = false),
            ),
        ),
    ),
    statuses = mapOf(
        SourceId.LIBGEN to SourceSearchStatus.Done,
        SourceId.ZLIBRARY to SourceSearchStatus.Failed(SourceFailureReason.Timeout),
    ),
    page = 1,
    canLoadMore = true,
    notice = SearchNotice.Added,
)

@Preview(showBackground = true)
@Composable
private fun SearchPreview() {
    LibroraTheme(eink = false, dynamicColor = false) {
        SearchScreen(
            state = PreviewState,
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
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SearchDarkPreview() {
    LibroraTheme(eink = false, darkTheme = true, dynamicColor = false) {
        SearchScreen(
            state = PreviewState,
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
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SearchEinkPreview() {
    LibroraTheme(eink = true) {
        SearchScreen(
            state = PreviewState,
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
        )
    }
}
