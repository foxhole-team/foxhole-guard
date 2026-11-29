package com.foxhole.guard.router.ui

import com.foxhole.guard.router.RouterVpnChange
import com.foxhole.guard.router.RouterManagementAccess
import com.foxhole.guard.router.RouterControlSnapshot
import com.foxhole.guard.router.RouterControlStage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.ui.cli.components.CliButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GuardRouterHubGeometryTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val vpn get() = context.getString(R.string.guard_router_router_review_router_vpn)
    private val clients get() = context.getString(R.string.guard_router_router_review_vpn_clients)
    private val footer get() = context.getString(R.string.router_connect)
    private var density = 0f

    private fun show(height: Int) {
        compose.setContent {
            density = LocalDensity.current.density
            GuardRouterTestTheme {
                Column(Modifier.width(320.dp).height(height.dp)) {
                    Box(Modifier.testTag("test-router-status")) { RouterHubConnectionStatus(RouterControlState(), false) }
                    GuardRouterConnectingContent(false, false, Modifier.fillMaxWidth().weight(1f), bottomContent = {
                        CliButton(footer, {}, Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight))
                    }) {
                        GuardRouterHubStatusAndActions(RouterControlState(), {}, {}) {
                            GuardRouterHubManagementButtons(showClients = true, enabled = true, onVpn = {}, onClients = {})
                        }
                    }
                }
            }
        }
    }

    private fun bounds(label: String) =
        compose.onNode(hasText(label, ignoreCase = true) and hasClickAction()).fetchSemanticsNode().boundsInRoot


    @Test fun routerDiscoveryAndVpnChangesShowOneCenteredLineBelowTheArtwork() {
        val stages = mutableStateOf(RouterControlState(stage = RouterControlStage.CONNECTING))
        val discovering = mutableStateOf(true)
        val none = JsonArray(emptyList())
        val connected = RouterControlSnapshot(4L, JsonObject(emptyMap()), none, none, none, emptyList(), emptyList(), "selected", true)
        compose.setContent { GuardRouterTestTheme {
            Box(Modifier.width(320.dp).height(580.dp)) {
                GuardRouterHub(state = stages.value, enabled = true, onSelect = {}, discovering = discovering.value, onProfileChoose = {},
                    onConnect = {}, onLocalTraffic = {}, management = {})
            }
        } }
        fun row(value: Int) {
            val resource = context.getString(value)
            val label = if (value == R.string.router_management_unavailable_title) {
                resource.uppercase(context.resources.configuration.locales[0])
            } else {
                resource
            }
            compose.onNodeWithText(context.getString(R.string.router_status_title)).assertDoesNotExist()
            compose.onAllNodes(hasText(label)).assertCountEquals(1)
            val bounds = compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val artwork = compose.onNodeWithTag("router-management-vector").fetchSemanticsNode().boundsInRoot
            assertEquals(artwork.center.x, bounds.center.x, 1f)
            org.junit.Assert.assertTrue("art=$artwork, status=$bounds", bounds.top >= artwork.bottom &&
                bounds.top - artwork.bottom <= with(compose.density) { 16.dp.toPx() })
        }
        row(R.string.router_loader_connecting)
        val area = compose.onNodeWithTag("router-hub-connection-area", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val loader = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
            ProgressBarRangeInfo.Indeterminate), useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val caption = compose.onNodeWithText(context.getString(R.string.router_loader_data), ignoreCase = true, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("spinner=$loader, caption=$caption", caption.top >= loader.bottom)
        assertEquals(area.center.y, (loader.top + caption.bottom) / 2f, 1.5f)
        assertEquals(area.center.x, loader.center.x, 1.5f)
        assertEquals(area.center.x, caption.center.x, 1.5f)
        compose.runOnIdle {
            discovering.value = false
            stages.value = RouterControlState(stage = RouterControlStage.OFFLINE, entryAccess = RouterManagementAccess.MOBILE)
        }
        row(R.string.router_management_unavailable_title)
        compose.onNodeWithText(context.getString(R.string.router_management_unavailable_mobile)).assertIsDisplayed()
        compose.runOnIdle { stages.value = RouterControlState(stage = RouterControlStage.CONNECTED, snapshot = connected) }
        row(R.string.router_status_connected)
        for (target in listOf(null, "selected")) {
            compose.runOnIdle { stages.value = stages.value.copy(vpnChange = RouterVpnChange(target, 5L)) }
            row(R.string.router_vpn_updating_status)
            compose.onNodeWithText(context.getString(R.string.router_loader_connecting)).assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.router_status_connected)).assertDoesNotExist()
        }
        compose.runOnIdle { stages.value = stages.value.copy(stage = RouterControlStage.OFFLINE) }
        row(R.string.router_management_unavailable_title)
        compose.onNodeWithText(context.getString(R.string.router_vpn_updating_status)).assertDoesNotExist()
    }

    @Test fun controlsAndProfileSitAboveThePinnedActionWithSpareSpaceBelowStatus() {
        show(448)
        val last = bounds(context.getString(R.string.router_status_location))
        val manage = bounds(vpn)
        val client = bounds(clients)
        assertEquals(8f * density, manage.top - last.bottom, 1.1f)
        assertEquals(manage.top, client.top, 1f)
        val profile = bounds(context.getString(R.string.router_status_profile))
        val heading = compose.onNodeWithTag("test-router-status").fetchSemanticsNode().boundsInRoot
        assertTrue("The details move down while the heading stays at the top", profile.top - heading.bottom > 80f * density)
        assertEquals(8f * density, bounds(footer).top - manage.bottom, 1.1f)
    }

    @Test fun shortHubScrollsTheIllustrationAndButtonsWithoutMovingTheBottomAction() {
        compose.setContent {
            GuardRouterTestTheme {
                androidx.compose.foundation.layout.Box(Modifier.width(320.dp).height(210.dp)) {
                    GuardRouterHub(RouterControlState(), true, {}, false, {}, {}, {}) {
                        GuardRouterHubManagementButtons(true, true, {}, {})
                    }
                }
            }
        }
        val before = bounds(footer)
        compose.onNodeWithText(clients, ignoreCase = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(vpn, ignoreCase = true).assertIsDisplayed()
        assertEquals(before, bounds(footer))
        assertTrue(bounds(clients).bottom <= before.top + 1f)
    }
}
