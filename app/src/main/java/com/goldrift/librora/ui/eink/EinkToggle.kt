package com.goldrift.librora.ui.eink

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraBadgeShape
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraSegmentedRow
import com.goldrift.librora.core.design.LibroraShapeBadge
import com.goldrift.librora.core.design.LibroraSwitch

@Composable
fun EinkToggle(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    index: Int = 0,
    count: Int = 1,
) {
    LibroraSegmentedRow(
        index = index,
        count = count,
        headline = stringResource(R.string.eink_toggle_label),
        supporting = stringResource(R.string.eink_toggle_description),
        onClick = { onEnabledChange(!enabled) },
        leadingContent = {
            LibroraShapeBadge(
                icon = LibroraIcons.Contrast,
                badgeShape = LibroraBadgeShape.Clover,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        },
        trailingContent = {
            LibroraSwitch(checked = enabled, onCheckedChange = onEnabledChange)
        },
        modifier = modifier,
    )
}
