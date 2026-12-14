package com.goldrift.librora.ui.library

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.R
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.design.LibroraAlertDialog
import com.goldrift.librora.core.design.LibroraButton
import com.goldrift.librora.core.design.LibroraDialogTextButton
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraScreen
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.core.design.LibroraShapes
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.ui.cover.LibroraCoverImage
import com.goldrift.librora.ui.downloads.formatDownloadSize
import com.goldrift.librora.ui.eink.LibroraLoadingIndicator
import kotlinx.coroutines.delay

@Composable
fun LibraryWorkRoute(
    viewModel: LibraryViewModel,
    workId: String,
    onBack: () -> Unit,
    onViewInDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var pendingDeleteAsset by remember { mutableStateOf<LibraryAssetDetail?>(null) }
    var pendingDeleteWork by remember { mutableStateOf(false) }

    LaunchedEffect(workId) { viewModel.setWork(workId) }

    LibraryWorkDetailScreen(
        workId = workId,
        detailState = detail,
        message = state.message,
        einkGrayscaleCovers = state.einkGrayscaleCovers,
        onDismissMessage = viewModel::dismissMessage,
        onBack = onBack,
        onAddTag = { viewModel.addTagByName(workId, it) },
        onRemoveTag = { viewModel.removeTag(workId, it) },
        onOpenAsset = viewModel::openAsset,
        onShareAsset = viewModel::shareAsset,
        onViewInDownloads = onViewInDownloads,
        onDeleteAssetRequest = { pendingDeleteAsset = it },
        onDeleteWorkRequest = { pendingDeleteWork = true },
        modifier = modifier,
    )

    pendingDeleteAsset?.let { asset ->
        LibraryDeleteAssetDialog(
            onConfirm = {
                viewModel.deleteAsset(asset.assetId)
                pendingDeleteAsset = null
            },
            onDismiss = { pendingDeleteAsset = null },
        )
    }

    if (pendingDeleteWork) {
        LibraryDeleteWorkDialog(
            onConfirm = {
                viewModel.deleteWork(workId)
                pendingDeleteWork = false
            },
            onDismiss = { pendingDeleteWork = false },
        )
    }
}

@Composable
internal fun LibraryDeleteAssetDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    LibroraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.library_delete_asset_title)) },
        text = { Text(text = stringResource(R.string.library_delete_asset_body)) },
        confirmButton = {
            LibroraDialogTextButton(onClick = onConfirm) {
                Text(text = stringResource(R.string.library_action_delete))
            }
        },
        dismissButton = {
            LibroraDialogTextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.downloads_cancel))
            }
        },
    )
}

@Composable
internal fun LibraryDeleteWorkDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    LibroraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.library_delete_book_title)) },
        text = { Text(text = stringResource(R.string.library_delete_book_body)) },
        confirmButton = {
            LibroraDialogTextButton(onClick = onConfirm) {
                Text(text = stringResource(R.string.library_action_delete))
            }
        },
        dismissButton = {
            LibroraDialogTextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.downloads_cancel))
            }
        },
    )
}

@Composable
fun LibraryWorkDetailScreen(
    workId: String,
    detailState: LibraryDetailUiState,
    message: LibraryMessage?,
    einkGrayscaleCovers: Boolean = true,
    onDismissMessage: () -> Unit,
    onBack: () -> Unit,
    onAddTag: (String) -> Unit,
    onRemoveTag: (tagId: String) -> Unit,
    onOpenAsset: (assetId: String) -> Unit,
    onShareAsset: (assetId: String) -> Unit,
    onViewInDownloads: () -> Unit,
    onDeleteAssetRequest: (LibraryAssetDetail) -> Unit,
    onDeleteWorkRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eink = LocalEinkEnabled.current
    val detail = detailState.detailForWork(workId)
    if (detail == null) {
        if (detailState.isUnavailableForWork(workId)) {
            LibroraScreen(
                title = stringResource(R.string.library_detail_unavailable),
                modifier = modifier,
                onBack = onBack,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        text = stringResource(R.string.library_detail_unavailable_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LibroraOutlinedButton(
                        text = stringResource(R.string.back),
                        onClick = onBack,
                    )
                }
            }
        } else {
            LibroraScreen(
                title = "",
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
        }
        return
    }

    LibroraScreen(
        title = detail.title,
        modifier = modifier,
        onBack = onBack,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            message?.let { LibraryDetailMessage(message = it, onDismiss = onDismissMessage, eink = eink) }

            LibroraCoverImage(
                coverUrl = detail.coverUrl,
                embeddedCover = detail.embeddedCover,
                mediaType = detail.assets.firstOrNull()?.mediaType ?: MediaType.EBOOK,
                einkGrayscaleCovers = einkGrayscaleCovers,
                modifier = Modifier.size(width = 140.dp, height = 200.dp),
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!detail.author.isNullOrBlank()) {
                    Text(text = detail.author, style = MaterialTheme.typography.titleMedium)
                }
                if (!detail.narrator.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.library_narrator, detail.narrator),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!detail.description.isNullOrBlank()) {
                    Text(
                        text = detail.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!detail.language.isNullOrBlank()) {
                    DetailMetaLine(stringResource(R.string.library_language, detail.language))
                }
                if (!detail.publisher.isNullOrBlank()) {
                    DetailMetaLine(stringResource(R.string.library_publisher, detail.publisher))
                }
                detail.year?.let { DetailMetaLine(stringResource(R.string.library_year, it.toString())) }
            }

            LibraryTagsEditor(
                workId = detail.workId,
                tags = detail.tags,
                onAddTag = onAddTag,
                onRemoveTag = onRemoveTag,
                eink = eink,
            )

            LibroraSectionHeader(title = stringResource(R.string.library_assets_label))
            detail.assets.forEach { asset ->
                LibraryAssetSection(
                    asset = asset,
                    eink = eink,
                    onOpen = { onOpenAsset(asset.assetId) },
                    onShare = { onShareAsset(asset.assetId) },
                    onViewInDownloads = onViewInDownloads,
                    onDelete = { onDeleteAssetRequest(asset) },
                )
            }

            LibroraOutlinedButton(
                text = stringResource(R.string.library_delete_book),
                onClick = onDeleteWorkRequest,
            )
        }
    }
}

@Composable
private fun DetailMetaLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun LibraryTagsEditor(
    workId: String,
    tags: List<Tag>,
    onAddTag: (String) -> Unit,
    onRemoveTag: (tagId: String) -> Unit,
    eink: Boolean,
) {
    var tagText by remember(workId) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LibroraSectionHeader(title = stringResource(R.string.library_tags_label))
        if (tags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tags.forEach { tag ->
                    LibraryTagChip(tag = tag, eink = eink, onRemove = { onRemoveTag(tag.id) })
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = tagText,
                onValueChange = { tagText = it },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = LibroraDimens.MinTapTarget),
                singleLine = true,
                placeholder = { Text(text = stringResource(R.string.library_tag_hint)) },
            )
            LibroraOutlinedButton(
                text = stringResource(R.string.library_tag_add),
                onClick = {
                    onAddTag(tagText)
                    tagText = ""
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun LibraryTagChip(tag: Tag, eink: Boolean, onRemove: () -> Unit) {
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
        Row(
            modifier = Modifier.heightIn(min = LibroraDimens.MinTapTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tag.name,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp),
            )
            IconButton(
                onClick = onRemove,
                modifier = if (eink) Modifier.size(LibroraDimens.MinTapTarget) else Modifier,
            ) {
                Icon(
                    imageVector = LibroraIcons.Close,
                    contentDescription = stringResource(R.string.library_tag_remove, tag.name),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun LibraryAssetSection(
    asset: LibraryAssetDetail,
    eink: Boolean,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onViewInDownloads: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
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
            Text(text = asset.format.name, style = MaterialTheme.typography.titleMedium)
            Text(
                text = asset.statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            asset.sizeBytes?.let { size ->
                Text(
                    text = formatDownloadSize(size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (asset.sourceLabels.isNotEmpty()) {
                Text(
                    text = "${stringResource(R.string.search_sources_header)}: ${asset.sourceLabels.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (asset.canOpenShare) {
                LibroraButton(text = stringResource(R.string.library_action_open), onClick = onOpen)
                LibroraOutlinedButton(text = stringResource(R.string.library_action_share), onClick = onShare)
            }
            asset.magnetUri?.let { magnet ->
                var magnetCopied by remember(magnet) { mutableStateOf(false) }
                LaunchedEffect(magnetCopied) {
                    if (magnetCopied) {
                        delay(3_000)
                        magnetCopied = false
                    }
                }
                LibroraOutlinedButton(
                    text = stringResource(R.string.library_copy_magnet),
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
            if (asset.showInDownloads) {
                LibroraOutlinedButton(
                    text = stringResource(R.string.library_action_view_in_downloads),
                    onClick = onViewInDownloads,
                )
            }
            LibroraOutlinedButton(
                text = stringResource(R.string.library_action_delete),
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun LibraryDetailMessage(message: LibraryMessage, onDismiss: () -> Unit, eink: Boolean) {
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
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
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

// Same clipboard shape as SearchScreen.copyMagnet: ClipboardManager plus a
// plain-text clip labelled with search_copy_magnet, no extra feedback.
private fun copyMagnet(context: android.content.Context, magnet: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(
        ClipData.newPlainText(
            context.getString(R.string.search_copy_magnet),
            magnet,
        ),
    )
}
