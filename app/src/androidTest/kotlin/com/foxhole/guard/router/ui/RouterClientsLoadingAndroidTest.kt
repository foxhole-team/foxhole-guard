package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RouterClientsLoadingAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aSingleCenteredLoaderWaitsForBothTimeAndTheOwnedResponse() {
        var owner by mutableStateOf("first")
        val slow = CompletableDeferred<Unit>()
        compose.mainClock.autoAdvance = false
        compose.setContent { GuardRouterTestTheme {
            val ready = rememberRouterClientsReady(true, owner) { if (owner == "second") slow.await() }
            Box(Modifier.size(280.dp, 240.dp).testTag("body")) {
                if (ready) Column { Text("client-$owner"); Text("create-client") } else RouterClientsLoading()
            }
        } }
        fun pending() {
            val container = compose.onNodeWithTag("body").fetchSemanticsNode().boundsInRoot
            val indicators = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
            compose.onAllNodes(indicators).assertCountEquals(1)
            val loader = compose.onNode(indicators).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(container.center.x, loader.center.x, 1f)
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val text = context.getString(com.foxhole.guard.R.string.router_loader_data).uppercase(context.resources.configuration.locales[0])
            val label = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(container.center.y, (loader.top + label.bottom) / 2, 1f)
            org.junit.Assert.assertTrue(label.top >= loader.bottom)
            compose.onNodeWithText("client-$owner").assertDoesNotExist()
            compose.onNodeWithText("create-client").assertDoesNotExist()
        }
        fun done() {
            compose.onNodeWithTag("router-clients-loading").assertDoesNotExist()
            compose.onNodeWithText("client-$owner").assertIsDisplayed()
            compose.onNodeWithText("create-client").assertIsDisplayed()
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(880)
        pending()
        compose.mainClock.advanceTimeBy(240)
        done()
        compose.runOnIdle { owner = "second" }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(1600)
        pending()
        compose.runOnIdle { slow.complete(Unit) }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        done()
    }
}
