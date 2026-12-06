package com.foxhole.guard.router.ui

import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import org.junit.Rule
import org.junit.Test

class RouterSupportedModelsAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyTheInstructionLinkOpensRouterQuickStartAndItsCollapsedModels() {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        val link = c.getString(R.string.router_find_instruction_link)
        val full = c.getString(R.string.router_find_intro, link)
        compose.setContent { GuardRouterTestTheme {
            GuardRouterEntrySheet(onSetup = {}, onPair = {}, onFind = {}, wifiConnected = true)
        } }
        compose.onNodeWithText(c.getString(R.string.guard_router_beta_badge)).assertDoesNotExist()
        compose.onNodeWithText(c.getString(R.string.router_find_brand)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("WR3000 v1*, WR3000S v1").performScrollTo().assertIsDisplayed()
        val note = compose.onNodeWithText("* " + c.getString(R.string.router_find_ram_note)).performScrollTo().assertIsDisplayed()
        val layoutsNote = mutableListOf<TextLayoutResult>()
        note.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> check(get(layoutsNote)) }
        org.junit.Assert.assertEquals(androidx.compose.ui.text.style.TextAlign.Center, layoutsNote.single().layoutInput.style.textAlign)
        org.junit.Assert.assertTrue(layoutsNote.single().layoutInput.text.spanStyles.any { it.start == 0 && it.end == 1 })
        compose.onNodeWithText("Cudy WR3000 v1").assertDoesNotExist()
        val guide = compose.onNodeWithText(full).performScrollTo()
        val layouts = mutableListOf<TextLayoutResult>()
        guide.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> check(get(layouts)) }
        val layout = layouts.single()
        val range = layout.layoutInput.text.getLinkAnnotations(0, full.length).single()
        org.junit.Assert.assertEquals(link, full.substring(range.start, range.end))
        val glyph = layout.getBoundingBox(range.start).center
        guide.performTouchInput { click(glyph) }
        compose.onNodeWithText(c.getString(R.string.help_router_title), ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("Cudy WR3000 v1").assertDoesNotExist()
        compose.onNode(androidx.compose.ui.test.hasText(c.getString(R.string.router_models_title)) and androidx.compose.ui.test.hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("Cudy WR3000 v1").performScrollTo().assertIsDisplayed()
    }

    @Test fun entryOffersSearchAndLeavesDismissalToNavigation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent { GuardRouterTestTheme {
            GuardRouterEntrySheet(onSetup = {}, onPair = {}, onFind = {}, wifiConnected = true)
        } }
        compose.onNodeWithText(context.getString(R.string.guard_router_router_review_find_router)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.guard_router_vpn_close)).assertDoesNotExist()
    }

    @Test fun modelListCanBeOpenedAndClosedWithoutAPairedRouter() {
        val title = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.router_models_title)
        compose.setContent { MaterialTheme { RouterSupportedModels() } }
        compose.onAllNodesWithText("Cudy WR3000 v1").assertCountEquals(0)
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithText("Cudy WR3000 v1").assertIsDisplayed()
        compose.onNodeWithText("Cudy WR3000S v1").assertIsDisplayed()
        compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.router_models_ram_only)).assertExists()
        compose.onNodeWithText(title).performClick()
        compose.onAllNodesWithText("Cudy WR3000S v1").assertCountEquals(0)
    }
}
