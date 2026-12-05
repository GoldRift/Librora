package com.goldrift.librora.ui.onboarding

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraBadgeShape
import com.goldrift.librora.core.design.LibroraButton
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraScreen
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.core.design.LibroraSegmentedGroup
import com.goldrift.librora.core.design.LibroraSegmentedRow
import com.goldrift.librora.core.design.LibroraShapeBadge
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.ui.eink.EinkToggle

@Composable
fun OnboardingScreen(
    einkEnabled: Boolean,
    onEinkChange: (Boolean) -> Unit,
    onAccept: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (LocalEinkEnabled.current) {
        EinkOnboardingScreen(
            einkEnabled = einkEnabled,
            onEinkChange = onEinkChange,
            onAccept = onAccept,
            modifier = modifier,
        )
    } else {
        ExpressiveOnboardingScreen(
            einkEnabled = einkEnabled,
            onEinkChange = onEinkChange,
            onAccept = onAccept,
            modifier = modifier,
        )
    }
}

@Composable
private fun ExpressiveOnboardingScreen(
    einkEnabled: Boolean,
    onEinkChange: (Boolean) -> Unit,
    onAccept: () -> Unit,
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
                EinkToggle(enabled = einkEnabled, onEnabledChange = onEinkChange)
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
        }
    }
}

@Composable
private fun EinkOnboardingScreen(
    einkEnabled: Boolean,
    onEinkChange: (Boolean) -> Unit,
    onAccept: () -> Unit,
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
            EinkToggle(enabled = einkEnabled, onEnabledChange = onEinkChange)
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
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingPreview() {
    LibroraTheme(eink = false, dynamicColor = false) {
        OnboardingScreen(einkEnabled = false, onEinkChange = {}, onAccept = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingDarkPreview() {
    LibroraTheme(eink = false, darkTheme = true, dynamicColor = false) {
        OnboardingScreen(einkEnabled = false, onEinkChange = {}, onAccept = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingEinkPreview() {
    LibroraTheme(eink = true) {
        OnboardingScreen(einkEnabled = true, onEinkChange = {}, onAccept = {})
    }
}
