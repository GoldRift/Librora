package com.goldrift.librora.core.design

import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumExtendedFloatingActionButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import com.goldrift.librora.R

object LibroraDimens {
    val MinTapTarget = 56.dp
    val ScreenHorizontalPadding = 16.dp
    val SectionSpacing = 24.dp
}

@Composable
fun LibroraScreen(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    topBarActions: @Composable RowScope.() -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    floatingAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalEinkEnabled.current) {
        EinkScreen(
            title = title,
            modifier = modifier,
            onBack = onBack,
            topBarActions = topBarActions,
            bottomBar = bottomBar,
            floatingAction = floatingAction,
            content = content,
        )
    } else {
        ExpressiveScreen(
            title = title,
            subtitle = subtitle,
            modifier = modifier,
            onBack = onBack,
            topBarActions = topBarActions,
            bottomBar = bottomBar,
            floatingAction = floatingAction,
            content = content,
        )
    }
}

@Composable
private fun EinkScreen(
    title: String,
    modifier: Modifier,
    onBack: (() -> Unit)?,
    topBarActions: @Composable RowScope.() -> Unit,
    bottomBar: (@Composable () -> Unit)?,
    floatingAction: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        LibroraTopBarIconButton(
                            icon = LibroraIcons.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            onClick = onBack,
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        content = topBarActions,
                    )
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
                Spacer(Modifier.height(20.dp))
                content()
                if (floatingAction != null) {
                    Spacer(Modifier.height(24.dp))
                    floatingAction()
                }
            }
            if (bottomBar != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    bottomBar()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraTopBarIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (LocalEinkEnabled.current) {
        Surface(
            onClick = onClick,
            modifier = modifier.size(LibroraDimens.MinTapTarget),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                )
            }
        }
    } else {
        FilledTonalIconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
            modifier = modifier.padding(end = 8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveScreen(
    title: String,
    subtitle: String?,
    modifier: Modifier,
    onBack: (() -> Unit)?,
    topBarActions: @Composable RowScope.() -> Unit,
    bottomBar: (@Composable () -> Unit)?,
    floatingAction: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val subtitleContent: (@Composable () -> Unit)? = subtitle?.let { value ->
        {
            Text(
                text = value,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                subtitle = subtitleContent,
                navigationIcon = {
                    if (onBack != null) {
                        FilledTonalIconButton(
                            onClick = onBack,
                            shapes = IconButtonDefaults.shapes(),
                            modifier = Modifier.padding(start = 8.dp),
                        ) {
                            Icon(
                                imageVector = LibroraIcons.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    }
                },
                actions = topBarActions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    subtitleContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = { bottomBar?.invoke() },
        floatingActionButton = { floatingAction?.invoke() },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = LibroraDimens.ScreenHorizontalPadding,
                    vertical = 16.dp,
                ),
            content = content,
        )
    }
}

@Composable
fun LibroraSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    val eink = LocalEinkEnabled.current
    Text(
        text = title,
        style = if (eink) {
            MaterialTheme.typography.titleMedium
        } else {
            MaterialTheme.typography.titleSmallEmphasized
        },
        color = if (eink) {
            MaterialTheme.colorScheme.onBackground
        } else {
            MaterialTheme.colorScheme.primary
        },
        modifier = modifier
            .padding(
                start = if (eink) 0.dp else 12.dp,
                bottom = 10.dp,
            )
            .semantics { heading() },
    )
}

@Composable
fun LibroraShapeBadge(
    icon: ImageVector,
    badgeShape: LibroraBadgeShape,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
) {
    val eink = LocalEinkEnabled.current
    Surface(
        modifier = modifier.size(size),
        shape = LibroraShapes.badge(badgeShape, eink),
        color = if (eink) MaterialTheme.colorScheme.background else containerColor,
        contentColor = if (eink) MaterialTheme.colorScheme.onBackground else contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraSegmentedGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val eink = LocalEinkEnabled.current
    if (eink) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(content = content)
        }
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun libroraSegmentedItemColors(): ListItemColors =
    ListItemDefaults.segmentedColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        leadingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        trailingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        overlineContentColor = MaterialTheme.colorScheme.primary,
        supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraSegmentedRow(
    index: Int,
    count: Int,
    headline: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    overline: String? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val eink = LocalEinkEnabled.current
    if (eink) {
        EinkSegmentedRow(
            index = index,
            headline = headline,
            supporting = supporting,
            overline = overline,
            leadingContent = leadingContent,
            trailingContent = trailingContent,
            onClick = onClick,
            modifier = modifier,
        )
        return
    }

    val shapes = ListItemDefaults.segmentedShapes(index = index, count = count)
    val colors = libroraSegmentedItemColors()
    val supportingSlot: (@Composable () -> Unit)? = supporting?.let { text ->
        { Text(text = text, style = MaterialTheme.typography.bodyMedium) }
    }
    val overlineSlot: (@Composable () -> Unit)? = overline?.let { text ->
        { Text(text = text, style = MaterialTheme.typography.labelMediumEmphasized) }
    }
    val headlineSlot: @Composable () -> Unit = {
        Text(text = headline, style = MaterialTheme.typography.titleMediumEmphasized)
    }

    if (onClick != null) {
        SegmentedListItem(
            onClick = onClick,
            shapes = shapes,
            colors = colors,
            leadingContent = leadingContent,
            trailingContent = trailingContent,
            overlineContent = overlineSlot,
            supportingContent = supportingSlot,
            modifier = modifier.fillMaxWidth(),
            content = headlineSlot,
        )
    } else {
        SegmentedListItem(
            shapes = shapes,
            colors = colors,
            leadingContent = leadingContent,
            trailingContent = trailingContent,
            overlineContent = overlineSlot,
            supportingContent = supportingSlot,
            modifier = modifier.fillMaxWidth(),
            content = headlineSlot,
        )
    }
}

@Composable
private fun EinkSegmentedRow(
    index: Int,
    headline: String,
    supporting: String?,
    overline: String?,
    leadingContent: (@Composable () -> Unit)?,
    trailingContent: (@Composable () -> Unit)?,
    onClick: (() -> Unit)?,
    modifier: Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (index > 0) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
        }
        val rowContent: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = LibroraDimens.MinTapTarget)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingContent != null) {
                    leadingContent()
                    Spacer(Modifier.width(16.dp))
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (overline != null) {
                        Text(
                            text = overline,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    if (supporting != null) {
                        Text(
                            text = supporting,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (trailingContent != null) {
                    Spacer(Modifier.width(12.dp))
                    trailingContent()
                }
            }
        }

        if (onClick != null) {
            Surface(
                onClick = onClick,
                color = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                content = rowContent,
            )
        } else {
            rowContent()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    enabled: Boolean = true,
) {
    if (LocalEinkEnabled.current) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
            shape = MaterialTheme.shapes.small,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
            contentColor = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onBackground,
            border = if (enabled) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingIcon != null) {
                    Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(text = text, style = MaterialTheme.typography.labelLarge)
                if (trailingIcon != null) {
                    Spacer(Modifier.width(10.dp))
                    Icon(trailingIcon, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
        }
    } else {
        val height = ButtonDefaults.MediumContainerHeight
        Button(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapesFor(height),
            modifier = modifier.fillMaxWidth().heightIn(min = height),
            contentPadding = ButtonDefaults.contentPaddingFor(
                buttonHeight = height,
                hasStartIcon = leadingIcon != null,
                hasEndIcon = trailingIcon != null,
            ),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)),
                )
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
            }
            Text(text = text, style = MaterialTheme.typography.labelLargeEmphasized)
            if (trailingIcon != null) {
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraTonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
) {
    if (LocalEinkEnabled.current) {
        LibroraOutlinedButton(text = text, onClick = onClick, modifier = modifier)
    } else {
        val height = ButtonDefaults.MediumContainerHeight
        FilledTonalButton(
            onClick = onClick,
            shapes = ButtonDefaults.shapesFor(height),
            modifier = modifier.fillMaxWidth().heightIn(min = height),
            contentPadding = ButtonDefaults.contentPaddingFor(
                buttonHeight = height,
                hasStartIcon = leadingIcon != null,
            ),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)),
                )
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
            }
            Text(text = text, style = MaterialTheme.typography.labelLargeEmphasized)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (LocalEinkEnabled.current) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = text, style = MaterialTheme.typography.labelLarge)
            }
        }
    } else {
        val height = ButtonDefaults.MediumContainerHeight
        OutlinedButton(
            onClick = onClick,
            shapes = ButtonDefaults.shapesFor(height),
            modifier = modifier.fillMaxWidth().heightIn(min = height),
            contentPadding = ButtonDefaults.contentPaddingFor(height),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Text(text = text, style = MaterialTheme.typography.labelLargeEmphasized)
        }
    }
}

@Composable
fun LibroraAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    if (!LocalEinkEnabled.current) {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            title = title,
            text = text,
            confirmButton = confirmButton,
            dismissButton = dismissButton,
        )
        return
    }
    Dialog(onDismissRequest = onDismissRequest) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.apply {
                setDimAmount(0f)
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.titleLarge) {
                    title()
                }
                androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                    text()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

@Composable
fun LibroraDialogTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    if (LocalEinkEnabled.current) {
        val disabledColor = Color(0xFF767676)
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.heightIn(min = LibroraDimens.MinTapTarget),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.background,
            contentColor = if (enabled) MaterialTheme.colorScheme.onBackground else disabledColor,
            border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.outline else disabledColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    } else {
        TextButton(onClick = onClick, enabled = enabled, modifier = modifier, content = content)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraFloatingAction(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (LocalEinkEnabled.current) {
        LibroraButton(text = text, leadingIcon = icon, onClick = onClick, modifier = modifier)
    } else {
        MediumExtendedFloatingActionButton(
            onClick = onClick,
            modifier = modifier,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Text(text = text, style = MaterialTheme.typography.labelLargeEmphasized)
        }
    }
}

@Composable
fun LibroraSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (LocalEinkEnabled.current) {
        val disabledColor = Color(0xFF767676)
        val containerColor = when {
            !enabled -> MaterialTheme.colorScheme.background
            checked -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.background
        }
        val contentColor = when {
            !enabled -> disabledColor
            checked -> MaterialTheme.colorScheme.onPrimary
            else -> MaterialTheme.colorScheme.onBackground
        }
        val borderColor = if (enabled) MaterialTheme.colorScheme.outline else disabledColor
        Surface(
            onClick = { onCheckedChange(!checked) },
            enabled = enabled,
            shape = MaterialTheme.shapes.small,
            color = containerColor,
            contentColor = contentColor,
            border = BorderStroke(1.dp, borderColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = modifier.semantics { if (!enabled) disabled() },
        ) {
            Text(
                text = stringResource(if (checked) R.string.eink_toggle_on else R.string.eink_toggle_off),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    } else {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
            thumbContent = {
                Icon(
                    imageVector = if (checked) LibroraIcons.Check else LibroraIcons.Close,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize),
                )
            },
        )
    }
}
