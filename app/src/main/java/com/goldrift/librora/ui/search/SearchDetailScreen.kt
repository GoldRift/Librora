package com.goldrift.librora.ui.search

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.design.LibroraButton
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraScreen
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.domain.library.AddOutcome
import com.goldrift.librora.ui.cover.LibroraCoverImage
import com.goldrift.librora.ui.downloads.rememberNotificationPermissionRequest
import com.goldrift.librora.ui.eink.LibroraLoadingIndicator
import kotlinx.coroutines.delay

@Composable
fun SearchDetailRoute(
    viewModel: SearchViewModel,
    contentKey: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val requestNotification = rememberNotificationPermissionRequest()

    LaunchedEffect(contentKey) { viewModel.openDetail(contentKey) }

    SearchDetailScreen(
        detail = state.detail,
        isAdded = (state.detail as? SearchDetailUiState.Ready)?.result?.contentKey in state.addedContentKeys,
        sourceLabels = state.sourceLabels,
        notice = state.notice,
        einkGrayscaleCovers = state.einkGrayscaleCovers,
        onBack = onBack,
        onAdd = {
            requestNotification()
            viewModel.addDetailResult { outcome ->
                if (outcome !is AddOutcome.Refused) onBack()
            }
        },
        onDismissNotice = viewModel::dismissNotice,
        onOpenSource = { url ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: ActivityNotFoundException) {
                // No handler for the link. Expected edge, not an error to surface.
            }
        },
        modifier = modifier,
    )
}

@Composable
fun SearchDetailScreen(
    detail: SearchDetailUiState?,
    isAdded: Boolean = false,
    sourceLabels: Map<SourceId, String> = emptyMap(),
    notice: SearchNotice?,
    einkGrayscaleCovers: Boolean,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onDismissNotice: () -> Unit,
    onOpenSource: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val eink = LocalEinkEnabled.current
    val openSource: (String) -> Unit = onOpenSource ?: { url ->
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            // No handler for the link. Expected edge, not an error to surface.
        }
    }

    if (detail == null || detail is SearchDetailUiState.Loading) {
        val loadingTitle = (detail as? SearchDetailUiState.Loading)?.result?.primary?.item?.title.orEmpty()
        LibroraScreen(
            title = loadingTitle,
            modifier = modifier,
            onBack = onBack,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                LibroraLoadingIndicator()
            }
        }
        return
    }

    if (detail is SearchDetailUiState.Unavailable) {
        LibroraScreen(
            title = stringResource(R.string.search_detail_unavailable),
            modifier = modifier,
            onBack = onBack,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text = stringResource(R.string.search_detail_unavailable_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LibroraOutlinedButton(
                    text = stringResource(R.string.back),
                    onClick = onBack,
                )
            }
        }
        return
    }

    val ready = detail as SearchDetailUiState.Ready
    val displayedItem = ready.displayedItem
    val httpsUrls = httpsSourceUrls(ready.result).toSet()

    LibroraScreen(
        title = displayedItem.title,
        modifier = modifier,
        onBack = onBack,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            notice?.let { currentNotice ->
                NoticeBlock(notice = currentNotice, onDismiss = onDismissNotice, eink = eink)
            }

            LibroraCoverImage(
                coverUrl = displayedItem.coverUrl,
                storedUri = ready.storedCoverUri,
                mediaType = displayedItem.mediaType,
                einkGrayscaleCovers = einkGrayscaleCovers,
                modifier = Modifier.size(width = 140.dp, height = 200.dp),
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!displayedItem.author.isNullOrBlank()) {
                    Text(text = displayedItem.author, style = MaterialTheme.typography.titleMedium)
                }
                if (!displayedItem.description.isNullOrBlank()) {
                    Text(
                        text = displayedItem.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!displayedItem.language.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.library_language, displayedItem.language),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!displayedItem.publisher.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.library_publisher, displayedItem.publisher),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                displayedItem.year?.let { year ->
                    Text(
                        text = stringResource(R.string.library_year, year.toString()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val formatLine = sourceItemDetailLine(displayedItem)
                if (formatLine.isNotEmpty()) {
                    Text(
                        text = formatLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (ready.detailsUnavailable) {
                    Text(
                        text = stringResource(R.string.search_detail_unavailable_note),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LibroraSectionHeader(title = stringResource(R.string.search_sources_header))
                ready.result.occurrences.forEach { occurrence ->
                    val line = sourceItemDetailLine(occurrence.item)
                    val label = sourceLabels.labelFor(occurrence.item.sourceId)
                    Text(
                        text = if (line.isNotEmpty()) "$label · $line" else label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (occurrence.item.sourceUrl in httpsUrls) {
                        LibroraOutlinedButton(
                            text = stringResource(R.string.search_detail_source_page),
                            onClick = { openSource(occurrence.item.sourceUrl) },
                        )
                    }
                }
            }

            ready.magnetUri?.let { magnet ->
                var magnetCopied by remember(magnet) { mutableStateOf(false) }
                LaunchedEffect(magnetCopied) {
                    if (magnetCopied) {
                        delay(3_000)
                        magnetCopied = false
                    }
                }
                LibroraOutlinedButton(
                    text = stringResource(R.string.search_copy_magnet_action),
                    onClick = {
                        copyMagnet(context, magnet)
                        magnetCopied = true
                    },
                )
                if (magnetCopied) {
                    Text(
                        text = stringResource(R.string.magnet_copied),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            LibroraButton(
                text = stringResource(if (isAdded) R.string.search_added else R.string.search_add),
                leadingIcon = if (isAdded) LibroraIcons.Check else null,
                enabled = !isAdded,
                onClick = onAdd,
            )

            Spacer(Modifier.height(4.dp))
        }
    }
}
