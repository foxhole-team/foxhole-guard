package com.foxhole.guard.router.ui

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import com.foxhole.guard.R

class RouterClientQrLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shareFooterKeepsItsPositionFromFetchThroughRenderingAndFailure() {
        val profile = mutableStateOf<String?>(null)
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent {
            Column(Modifier.width(240.dp)) {
                GuardRouterProfileManagementContent("Review", "Hysteria2", profile.value,
                    loading = profile.value == null, provisioned = true, enabled = true, onImport = {})
                Box(Modifier.testTag("qr-footer")) {
                    GuardRouterProfileActionsFooter(enabled = true, onShare = {}, onRemove = {})
                }
            }
        }
        fun footerTop() = compose.onNodeWithTag("qr-footer").fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithText(context.getString(R.string.router_loader_data), ignoreCase = true).assertIsDisplayed()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
            .assertWidthIsEqualTo(28.dp).assertHeightIsEqualTo(28.dp)
        val initialTop = footerTop()
        compose.runOnIdle { profile.value = "review-client" }
        val qr = context.getString(R.string.guard_router_router_control_qr_description, "Review")
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription(qr).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(initialTop, footerTop(), 0f)
        compose.runOnIdle { profile.value = "x".repeat(8193) }
        val unavailable = context.getString(R.string.guard_router_router_control_qr_unavailable)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(unavailable).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(initialTop, footerTop(), 0f)
    }
}
