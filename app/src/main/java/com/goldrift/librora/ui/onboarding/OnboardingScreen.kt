package com.goldrift.librora.ui.onboarding

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraBadgeShape
import com.goldrift.librora.core.design.LibroraButton
import com.goldrift.librora.core.design.LibroraDialogTextButton
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraScreen
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.core.design.LibroraSegmentedGroup
import com.goldrift.librora.core.design.LibroraSegmentedRow
import com.goldrift.librora.core.design.LibroraShapeBadge
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.ui.eink.EinkToggle
import com.goldrift.librora.ui.settings.TorBoxKeyEntry

@Composable
fun OnboardingRoute(
    viewModel: OnboardingViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.rememberFolder(it.toString()) }
    }
    OnboardingScreen(
        state = state,
        onEinkChange = viewModel::setEinkEnabled,
        onAccept = viewModel::accept,
        onPickFolder = { folderPicker.launch(null) },
        onTestAndSaveTorBoxKey = viewModel::testAndSaveTorBoxKey,
        onClearTorBoxKey = viewModel::clearTorBoxKey,
        onDismissFolderMessage = viewModel::dismissFolderMessage,
        modifier = modifier,
    )
}

@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onEinkChange: (Boolean) -> Unit,
    onAccept: () -> Unit,
    onPickFolder: () -> Unit,
    onTestAndSaveTorBoxKey: (String) -> Unit,
    onClearTorBoxKey: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (LocalEinkEnabled.current) {
        EinkOnboardingScreen(
            state = state,
            onEinkChange = onEinkChange,
            onAccept = onAccept,
            onPickFolder = onPickFolder,
            onTestAndSaveTorBoxKey = onTestAndSaveTorBoxKey,
            onClearTorBoxKey = onClearTorBoxKey,
            onDismissFolderMessage = onDismissFolderMessage,
            modifier = modifier,
        )
    } else {
        ExpressiveOnboardingScreen(
            state = state,
            onEinkChange = onEinkChange,
            onAccept = onAccept,
            onPickFolder = onPickFolder,
            onTestAndSaveTorBoxKey = onTestAndSaveTorBoxKey,
            onClearTorBoxKey = onClearTorBoxKey,
            onDismissFolderMessage = onDismissFolderMessage,
            modifier = modifier,
        )
    }
}

@Composable
private fun OnboardingFolderSection(
    state: OnboardingUiState,
    onPickFolder: () -> Unit,
    onDismissFolderMessage: () -> Unit,
) {
    LibroraSectionHeader(title = stringResource(R.string.onboarding_folder_section))
    Text(
        text = stringResource(R.string.onboarding_folder_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    if (state.folderAccessible) {
        LibroraSegmentedGroup {
            LibroraSegmentedRow(
                index = 0,
                count = 1,
                headline = stringResource(R.string.settings_download_folder_accessible),
            )
        }
    } else {
        LibroraOutlinedButton(
            text = stringResource(R.string.downloads_choose_folder),
            onClick = onPickFolder,
        )
    }
    if (state.folderMessage == OnboardingFolderMessage.REFUSED) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.settings_download_folder_refused),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        LibroraDialogTextButton(onClick = onDismissFolderMessage) {
            Text(text = stringResource(R.string.settings_dismiss))
        }
    }
}

@Composable
private fun OnboardingTorBoxSection(
    state: OnboardingUiState,
    onTestAndSaveTorBoxKey: (String) -> Unit,
    onClearTorBoxKey: () -> Unit,
) {
    LibroraSectionHeader(title = stringResource(R.string.onboarding_torbox_section))
    Text(
        text = stringResource(R.string.onboarding_torbox_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    if (state.hasTorBoxKey) {
        LibroraSegmentedGroup {
            LibroraSegmentedRow(
                index = 0,
                count = 1,
                headline = stringResource(R.string.settings_torbox_saved),
            )
        }
        Spacer(Modifier.height(12.dp))
        LibroraOutlinedButton(
            text = stringResource(R.string.settings_torbox_clear),
            onClick = onClearTorBoxKey,
        )
    } else {
        TorBoxKeyEntry(
            torBoxKeyMessage = state.torBoxKeyMessage,
            testing = state.torBoxKeyTesting,
            onTestAndSave = onTestAndSaveTorBoxKey,
        )
    }
}

@Composable
private fun ExpressiveOnboardingScreen(
    state: OnboardingUiState,
    onEinkChange: (Boolean) -> Unit,
    onAccept: () -> Unit,
    onPickFolder: () -> Unit,
    onTestAndSaveTorBoxKey: (String) -> Unit,
    onClearTorBoxKey: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = LibroraDimens.ScreenHorizontalPadding, vertical = 16.dp),
                ) {
                    LibroraButton(
                        text = stringResource(R.string.onboarding_accept),
                        trailingIcon = LibroraIcons.ArrowForward,
                        onClick = onAccept,
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LibroraDimens.ScreenHorizontalPadding, vertical = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LibroraShapeBadge(
                    icon = LibroraIcons.AutoStories,
                    badgeShape = LibroraBadgeShape.Cookie,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    size = 64.dp,
                    iconSize = 30.dp,
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = stringResource(R.string.onboarding_title),
                    style = MaterialTheme.typography.displaySmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(28.dp))

            LibroraSectionHeader(title = stringResource(R.string.settings_display_section))
            LibroraSegmentedGroup {
                EinkToggle(enabled = state.einkEnabled, onEnabledChange = onEinkChange)
            }
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))

            LibroraSectionHeader(title = stringResource(R.string.legal_notice_title))
            LibroraSegmentedGroup {
                LibroraSegmentedRow(
                    index = 0,
                    count = 1,
                    headline = stringResource(R.string.legal_notice_title),
                    supporting = stringResource(R.string.legal_notice_body),
                    leadingContent = {
                        LibroraShapeBadge(
                            icon = LibroraIcons.Shield,
                            badgeShape = LibroraBadgeShape.Arch,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    },
                )
            }
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))

            OnboardingFolderSection(
                state = state,
                onPickFolder = onPickFolder,
                onDismissFolderMessage = onDismissFolderMessage,
            )
            Spacer(Modifier.height(LibroraDimens.SectionSpacing))

            OnboardingTorBoxSection(
                state = state,
                onTestAndSaveTorBoxKey = onTestAndSaveTorBoxKey,
                onClearTorBoxKey = onClearTorBoxKey,
            )
        }
    }
}

@Composable
private fun EinkOnboardingScreen(
    state: OnboardingUiState,
    onEinkChange: (Boolean) -> Unit,
    onAccept: () -> Unit,
    onPickFolder: () -> Unit,
    onTestAndSaveTorBoxKey: (String) -> Unit,
    onClearTorBoxKey: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LibroraScreen(
        title = stringResource(R.string.onboarding_title),
        modifier = modifier,
        bottomBar = {
            LibroraButton(
                text = stringResource(R.string.onboarding_accept),
                trailingIcon = LibroraIcons.ArrowForward,
                onClick = onAccept,
            )
        },
    ) {
        LibroraSectionHeader(title = stringResource(R.string.settings_display_section))
        LibroraSegmentedGroup {
            EinkToggle(enabled = state.einkEnabled, onEnabledChange = onEinkChange)
        }
        Spacer(Modifier.height(24.dp))
        LibroraSectionHeader(title = stringResource(R.string.legal_notice_title))
        LibroraSegmentedGroup {
            LibroraSegmentedRow(
                index = 0,
                count = 1,
                headline = stringResource(R.string.legal_notice_title),
                supporting = stringResource(R.string.legal_notice_body),
            )
        }
        Spacer(Modifier.height(24.dp))
        OnboardingFolderSection(
            state = state,
            onPickFolder = onPickFolder,
            onDismissFolderMessage = onDismissFolderMessage,
        )
        Spacer(Modifier.height(24.dp))
        OnboardingTorBoxSection(
            state = state,
            onTestAndSaveTorBoxKey = onTestAndSaveTorBoxKey,
            onClearTorBoxKey = onClearTorBoxKey,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingPreview() {
    LibroraTheme(eink = false, dynamicColor = false) {
        OnboardingScreen(
            state = OnboardingUiState(),
            onEinkChange = {},
            onAccept = {},
            onPickFolder = {},
            onTestAndSaveTorBoxKey = {},
            onClearTorBoxKey = {},
            onDismissFolderMessage = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingDarkPreview() {
    LibroraTheme(eink = false, darkTheme = true, dynamicColor = false) {
        OnboardingScreen(
            state = OnboardingUiState(),
            onEinkChange = {},
            onAccept = {},
            onPickFolder = {},
            onTestAndSaveTorBoxKey = {},
            onClearTorBoxKey = {},
            onDismissFolderMessage = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingEinkPreview() {
    LibroraTheme(eink = true) {
        OnboardingScreen(
            state = OnboardingUiState(einkEnabled = true),
            onEinkChange = {},
            onAccept = {},
            onPickFolder = {},
            onTestAndSaveTorBoxKey = {},
            onClearTorBoxKey = {},
            onDismissFolderMessage = {},
        )
    }
}
