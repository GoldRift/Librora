package com.goldrift.librora.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraBadgeShape
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraScreen
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.core.design.LibroraSegmentedGroup
import com.goldrift.librora.core.design.LibroraSegmentedRow
import com.goldrift.librora.core.design.LibroraShapeBadge
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.ui.eink.EinkToggle

@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SettingsScreen(
        state = state,
        onEinkChange = viewModel::setEinkEnabled,
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onEinkChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LibroraScreen(
        title = stringResource(R.string.settings_title),
        modifier = modifier,
        onBack = onBack,
    ) {
        LibroraSectionHeader(title = stringResource(R.string.settings_display_section))
        LibroraSegmentedGroup {
            EinkToggle(
                enabled = state.einkEnabled,
                onEnabledChange = onEinkChange,
            )
        }

        Spacer(Modifier.height(LibroraDimens.SectionSpacing))

        LibroraSectionHeader(title = stringResource(R.string.settings_about_section))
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
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsPreview() {
    LibroraTheme(eink = false, dynamicColor = false) {
        SettingsScreen(state = SettingsUiState(einkEnabled = false), onEinkChange = {}, onBack = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsDarkPreview() {
    LibroraTheme(eink = false, darkTheme = true, dynamicColor = false) {
        SettingsScreen(state = SettingsUiState(einkEnabled = false), onEinkChange = {}, onBack = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsEinkPreview() {
    LibroraTheme(eink = true) {
        SettingsScreen(state = SettingsUiState(einkEnabled = true), onEinkChange = {}, onBack = {})
    }
}
