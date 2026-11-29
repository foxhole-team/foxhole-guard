package com.foxhole.guard.ui.cli.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliTheme
import com.foxhole.guard.ui.cli.onboarding.CliUpdateNoticeSheetContent
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class HintsLocationsAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun settingsAndHelpShareTheChoiceAndReadingTheNoticeDoesNotAcknowledgeIt() {
        val page = mutableStateOf("settings")
        val hidden = mutableStateOf(com.foxhole.core.model.UiSettings().hideHints)
        var dismissed = false
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val label = context.getString(R.string.settings_hide_hints)
        compose.setContent {
            CliTheme(hideHints = hidden.value) {
                when (page.value) {
                    "settings" -> CliHideHintsSettingsRow(hidden.value) { hidden.value = it }
                    "help" -> CliHelpSubScreen(onHideHints = { hidden.value = it })
                    else -> CliUpdateNoticeSheetContent(showInterfaceModeChoice = false, hideHints = hidden.value,
                        onHideHintsChanged = { hidden.value = it }, onDismiss = { dismissed = true })
                }
            }
        }
        val setting = hasText(label, ignoreCase = true) and isToggleable()
        val help = hasContentDescription(label) and isToggleable()
        compose.onNode(setting).assertIsOn().performClick().assertIsOff()
        compose.runOnIdle { page.value = "help" }
        compose.onNode(help).assertIsOff().performClick().assertIsOn()
        compose.runOnIdle { page.value = "notice" }
        compose.onNode(help).assertDoesNotExist()
        compose.onNode(setting).performScrollTo().assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText(context.getString(R.string.cli_common_close_action), ignoreCase = true).assertDoesNotExist()
        compose.runOnIdle { assertFalse(dismissed); page.value = "settings" }
        compose.onNode(setting).assertIsOff()
        compose.runOnIdle { assertFalse(dismissed) }
    }
}
