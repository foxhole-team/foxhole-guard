package com.foxhole.guard.ui.cli.home

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.foxhole.guard.ui.cli.profiles.CliProtocolColumnWidths
import com.foxhole.guard.ui.cli.profiles.CliProtocolOptionRow
import com.foxhole.guard.ui.cli.profiles.CliProtocolRowPresentation
import com.foxhole.guard.ui.cli.profiles.CliProtocolStatus
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliTheme
import org.junit.Rule
import org.junit.Test

class CliProfileQuickSelectorTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun expandedProfileBadgeCentersWithTheNameAndProtocolMetrics() {
        composeRule.setContent { CliTheme {
            CliProtocolOptionRow(
                CliProtocolRowPresentation(name = "Test server", protocol = "HYSTERIA2", active = true,
                    enabled = true, stars = "", status = CliProtocolStatus.ACTIVE, connect = "11", ping = "22",
                    latency = "33", connectMs = 11, pingMs = 22, latencyMs = 33),
                widths = CliProtocolColumnWidths(30.dp, 30.dp, 30.dp, 30.dp), cellSpacing = 2.dp,
                onClick = {}, onToggleEnabled = null, showStatus = false,
            )
        } }
        fun center(label: String): Float {
            val bounds = composeRule.onNodeWithText(label, useUnmergedTree = true).getUnclippedBoundsInRoot()
            return ((bounds.top + bounds.bottom) / 2).value
        }
        val badge = center("Hysteria2")
        for (cell in listOf("Test server", "11", "22", "33")) assertEquals(cell, center(cell), badge, 1f)
    }

    @Test
    fun loadingStateUsesTheCurrentCliSelectorContract() {
        composeRule.setContent {
            CliTheme {
                CliProfileSelectorLoadingState()
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule
            .onNodeWithTag(CLI_PROFILE_SELECTOR_LOADING_TAG)
            .assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.cli_common_loading_data))
    }
}
