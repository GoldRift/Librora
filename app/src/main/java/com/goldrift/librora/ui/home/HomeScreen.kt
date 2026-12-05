package com.goldrift.librora.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraScreen
import com.goldrift.librora.core.design.LibroraShapes
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.core.design.LibroraTopBarIconButton
import com.goldrift.librora.core.design.LocalEinkEnabled

private val MediaScopeLabels = listOf(
    R.string.home_filter_all,
    R.string.home_filter_ebooks,
    R.string.home_filter_audiobooks,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eink = LocalEinkEnabled.current
    var query by rememberSaveable { mutableStateOf("") }
    var selectedScope by rememberSaveable { mutableIntStateOf(0) }

    LibroraScreen(
        title = stringResource(R.string.home_title),
        modifier = modifier,
        topBarActions = {
            LibroraTopBarIconButton(
                icon = LibroraIcons.Settings,
                contentDescription = stringResource(R.string.home_open_settings),
                onClick = onOpenSettings,
            )
        },
    ) {
        SearchField(
            query = query,
            onQueryChange = { query = it },
            eink = eink,
        )
        Spacer(Modifier.height(14.dp))
        MediaScopeGroup(
            eink = eink,
            selectedIndex = selectedScope,
            onSelect = { selectedScope = it },
        )
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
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
                    text = stringResource(R.string.home_search_placeholder),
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
                            contentDescription = stringResource(R.string.home_clear_search),
                        )
                    }
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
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

@Preview(showBackground = true)
@Composable
private fun HomePreview() {
    LibroraTheme(eink = false, dynamicColor = false) {
        HomeScreen(onOpenSettings = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeDarkPreview() {
    LibroraTheme(eink = false, darkTheme = true, dynamicColor = false) {
        HomeScreen(onOpenSettings = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeEinkPreview() {
    LibroraTheme(eink = true) {
        HomeScreen(onOpenSettings = {})
    }
}
