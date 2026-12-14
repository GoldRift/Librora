package com.goldrift.librora.ui.search

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraBadgeShape
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraShapeBadge
import com.goldrift.librora.core.design.LibroraShapes
import com.goldrift.librora.core.design.LibroraTheme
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
import com.goldrift.librora.ui.downloads.rememberNotificationPermissionRequest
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
    onResultClick: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val requestNotification = rememberNotificationPermissionRequest()
    SearchScreen(
        state = state,
        onQueryChange = viewModel::onQueryChange,
        onSubmit = viewModel::submit,
        onRefresh = viewModel::refresh,
        onLoadMore = viewModel::loadMore,
        onToggleSource = viewModel::toggleSource,
        onSetMediaTypes = viewModel::setMediaTypes,
        onRetrySource = viewModel::retrySource,
        onAddResult = { result ->
            requestNotification()
            viewModel.addResult(result)
        },
        onDismissNotice = viewModel::dismissNotice,
        onOpenSettings = onOpenSettings,
        onResultClick = onResultClick,
        onSelectRecentQuery = viewModel::selectRecentQuery,
        onClearRecentQueries = viewModel::clearRecentQueries,
    )
}

internal fun showSourceStatusStrip(state: SearchUiState): Boolean =
    state.statuses.isNotEmpty() && (state.searching || state.statuses.values.any { it != SourceSearchStatus.Done })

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
    onResultClick: (String) -> Unit = {},
    onSelectRecentQuery: (String) -> Unit = {},
    onClearRecentQueries: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val eink = LocalEinkEnabled.current
    val keyboard = LocalSoftwareKeyboardController.current
    val submitAndHideKeyboard = {
        keyboard?.hide()
        onSubmit()
    }
    val canRefresh = !state.searching && (state.page > 0 || state.results.isNotEmpty())

    if (eink) {
        EinkSearchLayout(
            state = state,
            canRefresh = canRefresh,
            onQueryChange = onQueryChange,
            onSubmit = submitAndHideKeyboard,
            onRefresh = onRefresh,
            onLoadMore = onLoadMore,
            onToggleSource = onToggleSource,
            onSetMediaTypes = onSetMediaTypes,
            onRetrySource = onRetrySource,
            onAddResult = onAddResult,
            onDismissNotice = onDismissNotice,
            onOpenSettings = onOpenSettings,
            onResultClick = onResultClick,
            onSelectRecentQuery = onSelectRecentQuery,
            onClearRecentQueries = onClearRecentQueries,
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
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.search_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (canRefresh) {
                        LibroraTopBarIconButton(
                            icon = LibroraIcons.Refresh,
                            contentDescription = stringResource(R.string.search_refresh),
                            onClick = onRefresh,
                        )
                    }
                    SettingsGearWithBadge(
                        showBadge = state.updateBadgeVisible,
                        eink = false,
                        onClick = onOpenSettings,
                    )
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
        SearchLazyContent(
            state = state,
            eink = false,
            onQueryChange = onQueryChange,
            onSubmit = submitAndHideKeyboard,
            onLoadMore = onLoadMore,
            onToggleSource = onToggleSource,
            onSetMediaTypes = onSetMediaTypes,
            onRetrySource = onRetrySource,
            onAddResult = onAddResult,
            onDismissNotice = onDismissNotice,
            onResultClick = onResultClick,
            onSelectRecentQuery = onSelectRecentQuery,
            onClearRecentQueries = onClearRecentQueries,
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
private fun SettingsGearWithBadge(showBadge: Boolean, eink: Boolean, onClick: () -> Unit) {
    Box {
        LibroraTopBarIconButton(
            icon = LibroraIcons.Settings,
            contentDescription = stringResource(R.string.search_open_settings),
            onClick = onClick,
        )
        if (showBadge) {
            if (eink) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = 2.dp)
                        .size(8.dp)
                        .testTag("search_settings_update_badge"),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.background,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {}
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = 2.dp)
                        .size(8.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .testTag("search_settings_update_badge"),
                )
            }
        }
    }
}

@Composable
private fun EinkSearchLayout(
    state: SearchUiState,
    canRefresh: Boolean,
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
    onResultClick: (String) -> Unit = {},
    onSelectRecentQuery: (String) -> Unit = {},
    onClearRecentQueries: () -> Unit = {},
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
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.search_title),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (canRefresh) {
                        LibroraTopBarIconButton(
                            icon = LibroraIcons.Refresh,
                            contentDescription = stringResource(R.string.search_refresh),
                            onClick = onRefresh,
                        )
                    }
                    SettingsGearWithBadge(
                        showBadge = state.updateBadgeVisible,
                        eink = true,
                        onClick = onOpenSettings,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
            SearchLazyContent(
                state = state,
                eink = true,
                onQueryChange = onQueryChange,
                onSubmit = onSubmit,
                onLoadMore = onLoadMore,
                onToggleSource = onToggleSource,
                onSetMediaTypes = onSetMediaTypes,
                onRetrySource = onRetrySource,
                onAddResult = onAddResult,
                onDismissNotice = onDismissNotice,
                onResultClick = onResultClick,
                onSelectRecentQuery = onSelectRecentQuery,
                onClearRecentQueries = onClearRecentQueries,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchLazyContent(
    state: SearchUiState,
    eink: Boolean,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleSource: (SourceId) -> Unit,
    onSetMediaTypes: (Set<MediaType>) -> Unit,
    onRetrySource: (SourceId) -> Unit,
    onAddResult: (SearchResult) -> Unit,
    onDismissNotice: () -> Unit,
    onResultClick: (String) -> Unit = {},
    onSelectRecentQuery: (String) -> Unit = {},
    onClearRecentQueries: () -> Unit = {},
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "search_controls") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SearchField(
                    query = state.query,
                    onQueryChange = onQueryChange,
                    onSearch = onSubmit,
                    eink = eink,
                )
                MediaScopeGroup(
                    eink = eink,
                    selectedIndex = mediaScopeIndex(state.mediaTypes),
                    onSelect = { index -> onSetMediaTypes(mediaTypesOf(index)) },
                )
                if (state.availableSources.isNotEmpty()) {
                    SourceChips(
                        sources = state.availableSources,
                        selected = state.selectedSources,
                        sourceLabels = state.sourceLabels,
                        onToggle = onToggleSource,
                        eink = eink,
                    )
                }
            }
        }

        state.notice?.let { notice ->
            item(key = "notice") {
                NoticeBlock(notice = notice, onDismiss = onDismissNotice, eink = eink)
            }
        }

        if (showSourceStatusStrip(state)) {
            item(key = "statuses") {
                SourceStatusStrip(
                    statuses = state.statuses,
                    sourceLabels = state.sourceLabels,
                    onRetry = onRetrySource,
                    eink = eink,
                )
            }
        }

        if (state.page == 0 && !state.searching && state.results.isEmpty() && state.recentQueries.isNotEmpty()) {
            item(key = "recent_queries") {
                RecentQueriesBlock(
                    queries = state.recentQueries,
                    onSelect = onSelectRecentQuery,
                    onClear = onClearRecentQueries,
                    eink = eink,
                )
            }
        }

        if (state.searching && state.results.isNotEmpty()) {
            item(key = "streaming_progress") {
                if (eink) {
                    Text(
                        text = stringResource(R.string.search_searching_sources),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        if (state.searching && state.results.isEmpty()) {
            item(key = "loading") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LibroraLoadingIndicator()
                    Text(
                        text = stringResource(R.string.search_searching_sources),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!state.searching && state.results.isEmpty() && state.page == 0) {
            item(key = "empty_initial") {
                EmptyStateBlock(
                    icon = LibroraIcons.AutoStories,
                    badgeShape = LibroraBadgeShape.Cookie,
                    title = stringResource(R.string.search_empty_title),
                    body = stringResource(R.string.search_empty_body),
                )
            }
        }

        if (!state.searching && state.results.isEmpty() && state.page > 0) {
            item(key = "no_results") {
                EmptyStateBlock(
                    icon = LibroraIcons.Search,
                    badgeShape = LibroraBadgeShape.SoftBurst,
                    title = stringResource(R.string.search_no_results),
                    body = stringResource(R.string.search_no_results_hint),
                )
            }
        }

        items(
            items = state.results,
            key = { it.contentKey.value },
        ) { result ->
            ResultEntry(
                result = result,
                sourceLabels = state.sourceLabels,
                eink = eink,
                onAdd = { onAddResult(result) },
                onClick = { onResultClick(result.contentKey.value) },
            )
        }

        // canLoadMore is already false while a search runs, so the button never shows mid-search.
        if (state.canLoadMore && !state.searching) {
            item(key = "load_more") {
                Spacer(Modifier.height(4.dp))
                LibroraOutlinedButton(
                    text = stringResource(R.string.search_load_more),
                    onClick = onLoadMore,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = LibroraDimens.MinTapTarget),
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
            trailingIcon = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = if (eink) Modifier else Modifier.padding(end = 6.dp),
                ) {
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
                    if (eink) {
                        VerticalDivider(
                            modifier = Modifier.height(LibroraDimens.MinTapTarget),
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Surface(
                            onClick = onSearch,
                            enabled = query.isNotBlank(),
                            modifier = Modifier.size(LibroraDimens.MinTapTarget),
                            color = if (query.isNotBlank()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.background
                            },
                            contentColor = if (query.isNotBlank()) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = LibroraIcons.ArrowForward,
                                    contentDescription = stringResource(R.string.search_submit),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    } else {
                        FilledIconButton(
                            onClick = onSearch,
                            enabled = query.isNotBlank(),
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = LibroraIcons.ArrowForward,
                                contentDescription = stringResource(R.string.search_submit),
                            )
                        }
                    }
                }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceChips(
    sources: List<SourceId>,
    selected: Set<SourceId>,
    sourceLabels: Map<SourceId, String>,
    onToggle: (SourceId) -> Unit,
    eink: Boolean,
) {
    if (eink) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            sources.forEach { sourceId ->
                SourceChip(
                    label = sourceLabels.labelFor(sourceId),
                    selected = sourceId in selected,
                    onClick = { onToggle(sourceId) },
                    eink = true,
                )
            }
        }
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        sources.forEach { sourceId ->
            SourceChip(
                label = sourceLabels.labelFor(sourceId),
                selected = sourceId in selected,
                onClick = { onToggle(sourceId) },
                eink = false,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentQueriesBlock(
    queries: List<String>,
    onSelect: (String) -> Unit,
    onClear: () -> Unit,
    eink: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.search_recent_header),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onClear) {
                Text(text = stringResource(R.string.search_recent_clear))
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            queries.forEach { query ->
                if (eink) {
                    Surface(
                        onClick = { onSelect(query) },
                        modifier = Modifier.heightIn(min = LibroraDimens.MinTapTarget),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(text = query, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                } else {
                    FilterChip(
                        selected = false,
                        onClick = { onSelect(query) },
                        label = { Text(text = query, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceChip(
    label: String,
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
                Text(text = label, style = MaterialTheme.typography.labelLarge)
            }
        }
    } else {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = { Text(text = label) },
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
private fun SourceStatusStrip(
    statuses: Map<SourceId, SourceSearchStatus>,
    sourceLabels: Map<SourceId, String>,
    onRetry: (SourceId) -> Unit,
    eink: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        statuses.forEach { (sourceId, status) ->
            SourceStatusPill(
                label = sourceLabels.labelFor(sourceId),
                status = status,
                onRetry = { onRetry(sourceId) },
                eink = eink,
            )
        }
    }
}

@Composable
private fun SourceStatusPill(
    label: String,
    status: SourceSearchStatus,
    onRetry: () -> Unit,
    eink: Boolean,
) {
    val failed = status is SourceSearchStatus.Failed
    val containerColor = when {
        eink -> MaterialTheme.colorScheme.background
        failed -> MaterialTheme.colorScheme.errorContainer
        status == SourceSearchStatus.Degraded -> MaterialTheme.colorScheme.tertiaryContainer
        status == SourceSearchStatus.Searching -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        eink -> MaterialTheme.colorScheme.onBackground
        failed -> MaterialTheme.colorScheme.onErrorContainer
        status == SourceSearchStatus.Degraded -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = if (failed) {
        "$label · ${statusLabel(status)} · ${stringResource(R.string.search_retry)}"
    } else if (status == SourceSearchStatus.Done) {
        label
    } else {
        "$label · ${statusLabel(status)}"
    }

    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = if (eink && failed) 14.dp else 6.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (status == SourceSearchStatus.Done) {
                Icon(
                    imageVector = LibroraIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            } else if (failed) {
                Icon(
                    imageVector = LibroraIcons.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }

    if (failed) {
        Surface(
            onClick = onRetry,
            modifier = if (eink) Modifier.heightIn(min = LibroraDimens.MinTapTarget) else Modifier,
            shape = LibroraShapes.pill(eink),
            color = containerColor,
            contentColor = contentColor,
            border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            content = content,
        )
    } else {
        Surface(
            shape = LibroraShapes.pill(eink),
            color = containerColor,
            contentColor = contentColor,
            border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            content = content,
        )
    }
}

@Composable
private fun EmptyStateBlock(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badgeShape: LibroraBadgeShape,
    title: String,
    body: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LibroraShapeBadge(
            icon = icon,
            badgeShape = badgeShape,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            size = 64.dp,
            iconSize = 28.dp,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ResultEntry(
    result: SearchResult,
    sourceLabels: Map<SourceId, String>,
    eink: Boolean,
    onAdd: () -> Unit,
    onClick: () -> Unit,
) {
    val primary = result.primary.item
    val alsoOn = result.occurrences
        .filterNot { it.isPrimary }
        .map { sourceLabels.labelFor(it.item.sourceId) }
    val isAudiobook = primary.mediaType == MediaType.AUDIOBOOK
    val details = sourceItemDetailLine(primary)

    Surface(
        onClick = onClick,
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                LibroraShapeBadge(
                    icon = if (isAudiobook) LibroraIcons.Headphones else LibroraIcons.AutoStories,
                    badgeShape = if (isAudiobook) LibroraBadgeShape.Sunny else LibroraBadgeShape.Clover,
                    containerColor = if (isAudiobook) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    contentColor = if (isAudiobook) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = primary.title,
                        style = if (eink) {
                            MaterialTheme.typography.titleMedium
                        } else {
                            MaterialTheme.typography.titleMediumEmphasized
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!primary.author.isNullOrBlank()) {
                        Text(
                            text = primary.author,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (details.isNotEmpty()) {
                        Text(
                            text = details,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProvenanceBadge(text = sourceLabels.labelFor(primary.sourceId), eink = eink)
                    if (alsoOn.isNotEmpty()) {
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
                CompactAddButton(onClick = onAdd, eink = eink)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CompactAddButton(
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
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = LibroraIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.search_add),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        return
    }

    val height = ButtonDefaults.MinHeight
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapesFor(height),
        modifier = Modifier.heightIn(min = height),
        contentPadding = ButtonDefaults.contentPaddingFor(
            buttonHeight = height,
            hasStartIcon = true,
        ),
    ) {
        Icon(
            imageVector = LibroraIcons.Add,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)),
        )
        Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
        Text(
            text = stringResource(R.string.search_add),
            style = MaterialTheme.typography.labelLargeEmphasized,
        )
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NoticeBlock(
    notice: SearchNotice,
    onDismiss: () -> Unit,
    eink: Boolean,
) {
    val context = LocalContext.current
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
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = noticeText(notice),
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
            if (notice is SearchNotice.Magnet) {
                Row(
                    modifier = Modifier.padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (eink) {
                        LibroraOutlinedButton(
                            text = stringResource(R.string.search_copy_magnet_action),
                            onClick = { copyMagnet(context, notice.magnet) },
                        )
                    } else {
                        val height = ButtonDefaults.MinHeight
                        FilledTonalButton(
                            onClick = { copyMagnet(context, notice.magnet) },
                            shapes = ButtonDefaults.shapesFor(height),
                            modifier = Modifier.heightIn(min = height),
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text(
                                text = stringResource(R.string.search_copy_magnet_action),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                        }
                    }
                }
                SelectionContainer(modifier = Modifier.padding(end = 8.dp)) {
                    Text(
                        text = notice.magnet,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

internal fun copyMagnet(context: android.content.Context, magnet: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(
        ClipData.newPlainText(
            context.getString(R.string.search_copy_magnet),
            magnet,
        ),
    )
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

private fun previewItem(sourceId: SourceId): SourceItem = SourceItem(
    sourceId = sourceId,
    sourceRef = "preview-${sourceId.value}",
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
    availableSources = listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
    selectedSources = setOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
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
