package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.components.CliButton
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class GuardRouterPageFrameTest {
    @get:Rule val compose = createComposeRule()
    @Test fun allRouterFootersUseTheHomeActionGapWhenTheDockIsPresent() {
        val gap = mutableStateOf(com.foxhole.guard.ui.cli.CliSpacing.md)
        compose.setContent {
            GuardRouterTestTheme {
                CompositionLocalProvider(LocalGuardRouterFooterGap provides gap.value) {
                    Box(Modifier.height(360.dp).testTag("router-frame")) {
                        GuardRouterSheetContent(R.string.router_status_title, R.drawable.lin_router,
                            scrollable = false, showAddonSettings = false,
                            footer = { CliButton("Back", {}, Modifier.fillMaxWidth().testTag("footer-action")) }) {}
                    }
                }
            }
        }
        for (expected in listOf(com.foxhole.guard.ui.cli.CliSpacing.md, com.foxhole.guard.ui.cli.CliSpacing.xs)) {
            compose.runOnIdle { gap.value = expected }
            val frame = compose.onNodeWithTag("router-frame").getUnclippedBoundsInRoot()
            val action = compose.onNodeWithTag("footer-action").getUnclippedBoundsInRoot()
            assertEquals(expected.value, (frame.bottom - action.bottom).value, 0.5f)
        }
    }

    @Test fun hubManagementClientsAndSettingsReplaceTheirActionsOnTheFirstFrame() {
        var stops = 0
        var adds = 0
        compose.setContent {
            GuardRouterTestTheme {
                var selected by remember { mutableStateOf("hub") }
                GuardRouterPageFrame(selected) { showing ->
                    GuardRouterSheetContent(R.string.router_status_title, R.drawable.lin_router, Modifier.height(360.dp),
                        scrollable = false, showAddonSettings = false, footer = {
                            if (showing == "clients") CliButton("Add client", { adds++ }, Modifier.fillMaxWidth())
                        }) {
                        Text(showing)
                        if (showing == "hub") CliButton("Disconnect", { stops++ }, Modifier.fillMaxWidth())
                        CliButton("Next", { selected = when (showing) { "hub" -> "management"; "management" -> "clients"; "clients" -> "settings"; else -> "hub" } })
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        fun next() {
            compose.onNodeWithText("Next", ignoreCase = true).performClick()
            compose.mainClock.advanceTimeByFrame()
        }
        next()
        compose.onNodeWithText("management").assertIsDisplayed()
        compose.onNodeWithText("Disconnect", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Add client", ignoreCase = true).assertDoesNotExist()
        next()
        compose.onNodeWithText("Disconnect", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Add client", ignoreCase = true).assertIsDisplayed().performClick()
        next()
        compose.onNodeWithText("Add client", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Disconnect", ignoreCase = true).assertDoesNotExist()
        next()
        compose.onNodeWithText("Disconnect", ignoreCase = true).performClick()
        compose.runOnIdle { assertEquals(1, adds); assertEquals(1, stops) }
    }
}
