package com.goldrift.librora.ui.sources

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraAlertDialog
import com.goldrift.librora.core.design.LibroraButton
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraDialogTextButton
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.core.design.LibroraSegmentedGroup
import com.goldrift.librora.core.design.LibroraSegmentedRow
import com.goldrift.librora.core.design.LibroraSwitch
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionSettingField
import com.goldrift.librora.data.sources.SourceHealth

data class SourcesActions(
    val onRepoUrlChange: (String) -> Unit = {},
    val onAddRepo: () -> Unit = {},
    val onRemoveRepo: (String) -> Unit = {},
    val onRefreshNow: () -> Unit = {},
    val onConfirmPendingKey: () -> Unit = {},
    val onDismissPendingKey: () -> Unit = {},
    val onToggleEnabled: (SourceId, Boolean) -> Unit = { _, _ -> },
    val onSetSetting: (SourceId, String, Any?) -> Unit = { _, _, _ -> },
    val onRequestRemove: (SourceId) -> Unit = {},
    val onConfirmRemove: () -> Unit = {},
    val onCancelRemove: () -> Unit = {},
    val onRollback: (SourceId) -> Unit = {},
)

@Composable
fun SourcesSection(state: SourcesUiState, actions: SourcesActions, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        LibroraSectionHeader(title = stringResource(R.string.sources_section))
        Text(
            text = stringResource(R.string.sources_repositories),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.repoUrlDraft,
            onValueChange = actions.onRepoUrlChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(text = stringResource(R.string.sources_repository_url_label)) },
            singleLine = true,
        )
        Spacer(Modifier.height(12.dp))
        LibroraButton(text = stringResource(R.string.sources_add_repository), onClick = actions.onAddRepo)
        if (state.repos.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            LibroraSegmentedGroup {
                state.repos.forEachIndexed { index, repo ->
                    LibroraSegmentedRow(
                        index = index,
                        count = state.repos.size,
                        headline = repo,
                        trailingContent = {
                            TextButton(
                                onClick = { actions.onRemoveRepo(repo) },
                                modifier = Modifier.heightIn(min = LibroraDimens.MinTapTarget),
                            ) { Text(text = stringResource(R.string.sources_remove_repository)) }
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        LibroraOutlinedButton(text = stringResource(R.string.sources_refresh_now), onClick = actions.onRefreshNow)
        val messageText = state.message?.let { m ->
            stringResource(
                when (m) {
                    SourcesMessage.INVALID_REPOSITORY_URL -> R.string.sources_invalid_repository_url
                    SourcesMessage.REPOSITORY_CHECK_FAILED -> R.string.sources_repository_check_failed
                    SourcesMessage.REMOTELY_DISABLED_REFUSED -> R.string.sources_remotely_disabled
                    SourcesMessage.REMOVE_FAILED -> R.string.sources_remove_failed
                    SourcesMessage.ROLLBACK_FAILED -> R.string.sources_rollback_failed
                    SourcesMessage.SETTING_REFUSED -> R.string.sources_setting_refused
                },
            )
        }
        if (messageText != null) {
            Spacer(Modifier.height(12.dp))
            Text(messageText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(LibroraDimens.SectionSpacing))
        Text(
            text = stringResource(R.string.sources_installed),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        if (state.sources.isEmpty()) {
            Text(stringResource(R.string.sources_none_installed), style = MaterialTheme.typography.bodyMedium)
        } else {
            groupSourcesByRepo(state.sources, state.repos).forEach { group ->
                val repoUrl = (group.origin as? ExtensionOrigin.Repository)?.let { origin ->
                    state.repos.firstOrNull { it.equals(origin.url, ignoreCase = true) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when (val origin = group.origin) {
                            ExtensionOrigin.Seed -> stringResource(R.string.sources_origin_seed)
                            ExtensionOrigin.Dev -> stringResource(R.string.sources_origin_dev)
                            is ExtensionOrigin.Repository -> origin.url
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (repoUrl != null) {
                        TextButton(
                            onClick = { actions.onRemoveRepo(repoUrl) },
                            modifier = Modifier.heightIn(min = LibroraDimens.MinTapTarget),
                        ) { Text(text = stringResource(R.string.sources_remove_repository)) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                group.sources.forEach { row ->
                    SourceRowSection(row = row, actions = actions)
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    state.pendingConfirmation?.let { pending ->
        LibroraAlertDialog(
            onDismissRequest = actions.onDismissPendingKey,
            title = { Text(stringResource(R.string.sources_confirm_key_title)) },
            text = {
                Text(stringResource(R.string.sources_confirm_key_body, pending.repoUrl, pending.keyId, pending.fingerprint))
            },
            confirmButton = {
                LibroraDialogTextButton(onClick = actions.onConfirmPendingKey) {
                    Text(stringResource(R.string.sources_confirm))
                }
            },
            dismissButton = {
                LibroraDialogTextButton(onClick = actions.onDismissPendingKey) {
                    Text(stringResource(R.string.sources_cancel))
                }
            },
        )
    }

    val removeId = state.confirmRemoveSourceId
    if (removeId != null) {
        val name = state.sources.firstOrNull { it.manifest.id == removeId }?.manifest?.name ?: removeId.value
        LibroraAlertDialog(
            onDismissRequest = actions.onCancelRemove,
            title = { Text(stringResource(R.string.sources_remove_confirm_title)) },
            text = { Text(stringResource(R.string.sources_remove_confirm_body, name)) },
            confirmButton = {
                LibroraDialogTextButton(onClick = actions.onConfirmRemove) {
                    Text(stringResource(R.string.sources_remove))
                }
            },
            dismissButton = {
                LibroraDialogTextButton(onClick = actions.onCancelRemove) {
                    Text(stringResource(R.string.sources_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceRowSection(row: SourceRow, actions: SourcesActions) {
    val eink = LocalEinkEnabled.current
    val manifest = row.manifest
    val healthLabel = when (SourceHealth.fromStorageValue(row.health)) {
        SourceHealth.HEALTHY -> stringResource(R.string.sources_health_healthy)
        SourceHealth.DEGRADED -> stringResource(R.string.sources_health_degraded)
        SourceHealth.BLOCKED -> stringResource(R.string.sources_health_blocked)
        SourceHealth.UNKNOWN -> stringResource(R.string.sources_health_unknown)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = if (eink) MaterialTheme.shapes.small else MaterialTheme.shapes.large,
        color = if (eink) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(manifest.name, style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    R.string.sources_version_api,
                    "${manifest.version.major}.${manifest.version.minor}.${manifest.version.patch}",
                    manifest.apiVersion,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                row.lastError ?: stringResource(R.string.sources_health, healthLabel),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (row.remotelyDisabled) {
                Text(
                    stringResource(R.string.sources_remotely_disabled),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.sources_enabled), style = MaterialTheme.typography.titleMedium)
                LibroraSwitch(
                    checked = row.enabled,
                    onCheckedChange = { checked -> actions.onToggleEnabled(manifest.id, checked) },
                )
            }
            manifest.settings.forEach { field ->
                val value = row.settingsValues[field.key]
                val error = row.fieldErrors[field.key]
                when (field) {
                    is ExtensionSettingField.Bool -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(field.label, style = MaterialTheme.typography.bodyLarge)
                            LibroraSwitch(
                                checked = value as? Boolean ?: field.default,
                                onCheckedChange = { checked -> actions.onSetSetting(manifest.id, field.key, checked) },
                            )
                        }
                    }
                    is ExtensionSettingField.Select -> {
                        Text(field.label, style = MaterialTheme.typography.bodyLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            field.options.forEach { option ->
                                FilterChip(
                                    selected = (value as? String ?: field.default) == option,
                                    onClick = { actions.onSetSetting(manifest.id, field.key, option) },
                                    label = { Text(option) },
                                )
                            }
                        }
                    }
                    is ExtensionSettingField.Text, is ExtensionSettingField.Url, is ExtensionSettingField.Number -> {
                        var draft by remember(manifest.id, field.key, value) {
                            mutableStateOf(value?.toString() ?: defaultText(field))
                        }
                        Text(field.label, style = MaterialTheme.typography.bodyLarge)
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        LibroraOutlinedButton(
                            text = stringResource(R.string.sources_save),
                            onClick = {
                                val typed: Any = when (field) {
                                    is ExtensionSettingField.Number -> draft.trim().toDoubleOrNull() ?: draft
                                    else -> draft
                                }
                                actions.onSetSetting(manifest.id, field.key, typed)
                            },
                        )
                    }
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            if (row.hasPreviousVersion) {
                LibroraOutlinedButton(text = stringResource(R.string.sources_rollback), onClick = { actions.onRollback(manifest.id) })
            }
            if (row.origin !is ExtensionOrigin.Seed) {
                LibroraOutlinedButton(text = stringResource(R.string.sources_remove), onClick = { actions.onRequestRemove(manifest.id) })
            }
        }
    }
}

private fun defaultText(field: ExtensionSettingField): String = when (field) {
    is ExtensionSettingField.Text -> field.default
    is ExtensionSettingField.Url -> field.default
    is ExtensionSettingField.Number -> field.default.toString()
    is ExtensionSettingField.Select -> field.default
    is ExtensionSettingField.Bool -> field.default.toString()
}
