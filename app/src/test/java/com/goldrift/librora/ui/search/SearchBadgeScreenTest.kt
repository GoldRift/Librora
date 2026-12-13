package com.goldrift.librora.ui.search

import androidx.compose.ui.test.onNodeWithTag
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.ui.screenshot.ScreenshotCaptureTestBase
import org.junit.Test

class SearchBadgeScreenTest : ScreenshotCaptureTestBase() {

    private fun setSearch(eink: Boolean, badgeVisible: Boolean) {
        composeRule.setContent {
            LibroraTheme(eink = eink, darkTheme = false, dynamicColor = false) {
                SearchScreen(
                    state = SearchUiState(updateBadgeVisible = badgeVisible),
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
                    onResultClick = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun badgeVisibleInNormalMode() {
        setSearch(eink = false, badgeVisible = true)
        composeRule.onNodeWithTag("search_settings_update_badge").assertExists()
    }

    @Test
    fun badgeHiddenInNormalMode() {
        setSearch(eink = false, badgeVisible = false)
        composeRule.onNodeWithTag("search_settings_update_badge").assertDoesNotExist()
    }

    @Test
    fun badgeVisibleInEinkMode() {
        setSearch(eink = true, badgeVisible = true)
        composeRule.onNodeWithTag("search_settings_update_badge").assertExists()
    }

    @Test
    fun badgeHiddenInEinkMode() {
        setSearch(eink = true, badgeVisible = false)
        composeRule.onNodeWithTag("search_settings_update_badge").assertDoesNotExist()
    }
}
