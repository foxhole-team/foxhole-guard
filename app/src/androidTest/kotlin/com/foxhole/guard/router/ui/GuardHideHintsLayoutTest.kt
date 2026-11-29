package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliTheme
import com.foxhole.guard.ui.cli.components.CliHeaderHelpButton
import com.foxhole.guard.ui.cli.settings.CliHintsSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GuardHideHintsLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun topSettingHidesHelpButtonsAndReturnsTheHeaderSpace() {
        val hidden = mutableStateOf(false)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val title = R.string.guard_router_router_updates_title
        val description = context.getString(R.string.guard_router_router_help_open, context.getString(title))
        compose.setContent {
            CliTheme(hideHints = hidden.value) {
                Column {
                    CliHintsSwitch(hidden.value) { hidden.value = it }
                    CliHeaderHelpButton(contentDescription = "custom hint", onClick = {})
                    GuardRouterSheetContent(title, R.drawable.lin_settings, showAddonSettings = false, scrollable = false,
                        actions = { GuardRouterHelpButton(title, R.string.guard_router_router_help_setup_pair) }) {
                        Text("Content")
                    }
                }
            }
        }
        val toggle = compose.onNode(androidx.compose.ui.test.hasContentDescription(context.getString(R.string.settings_hide_hints)) and hasClickAction())
        val help = compose.onNodeWithContentDescription(description)
        val heading = compose.onNodeWithText(context.getString(title))
        toggle.assertIsOff()
        val minimumTouchPx = 48 * context.resources.displayMetrics.density
        assertTrue(toggle.fetchSemanticsNode().boundsInRoot.height + 1 >= minimumTouchPx)
        help.assertExists()
        val before = heading.fetchSemanticsNode().boundsInRoot.width
        toggle.performClick().assertIsOn()
        help.assertDoesNotExist()
        compose.onNodeWithContentDescription("custom hint").assertDoesNotExist()
        assertTrue(heading.fetchSemanticsNode().boundsInRoot.width > before + 20)
        compose.onNodeWithText("Content").assertExists()
        toggle.performClick().assertIsOff()
        help.assertExists()
        assertEquals(before, heading.fetchSemanticsNode().boundsInRoot.width, 1f)
    }
}
