package com.foxhole.guard.ui.cli.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.foxhole.guard.ui.cli.CliTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CliLanguageMenuAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun expandedLanguagesFollowTheEndOfTheAnchorInBothDirections() {
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val selection = mutableStateOf("EN")
        val options = listOf(CliDropdownOption("EN", "EN", flagCountry = "gb"),
            CliDropdownOption("DE", "Deutsch (Deutschland)", flagCountry = "de"))
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                CliTheme {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                        CliDropdownRow("Language", options.first { it.id == selection.value }.label, options,
                            selection.value, { selection.value = it }, showSelectedOptionIcon = true, alignMenuToEnd = true)
                    }
                }
            }
        }
        for (layout in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            compose.runOnIdle { direction.value = layout; selection.value = "EN" }
            compose.onNodeWithText("Language", ignoreCase = true).performClick()
            val anchor = compose.onNodeWithTag("language-menu-anchor", useUnmergedTree = true).fetchSemanticsNode()
            val menu = compose.onNodeWithTag("language-menu").assertIsDisplayed().fetchSemanticsNode()
            assertTrue(menu.size.width > anchor.size.width)
            val right = layout == LayoutDirection.Ltr
            assertEquals(anchor.positionOnScreen.x + (if (right) anchor.size.width else 0),
                menu.positionOnScreen.x + (if (right) menu.size.width else 0), 1f)
            compose.onNodeWithText("Deutsch (Deutschland)", ignoreCase = true).performClick()
            compose.runOnIdle { assertEquals("DE", selection.value) }
            compose.onNodeWithTag("language-menu").assertDoesNotExist()
        }
    }
}
