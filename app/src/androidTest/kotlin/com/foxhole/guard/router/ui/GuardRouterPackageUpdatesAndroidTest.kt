package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.cliHeadingText
import com.foxhole.guard.router.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GuardRouterPackageUpdatesAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun availableUpdateShowsVersionsReleaseNotesAndOneApplyAction() {
        val id = "a".repeat(64)
        val status = RouterUpdateStatus(true, id, 4, "1.0.9-r2", "1.0.10-r2", RouterUpdateAvailability.AVAILABLE,
            null, null, false, RouterUpdateAuto(true, 86400, null, null, null), emptyList(), null, null, null)
        val plan = RouterUpdatePlan(id, 4, "update-plan-" + "a".repeat(32), "b".repeat(64), "1.0.9-r2", "1.0.10-r2",
            emptySet(), emptyList(), RouterEngineImpact.RECONNECT_REQUIRED, 9000, "boot", RouterEngineBudget(4,4,4,8,4,8,1))
        val state = RouterUpdateControlState(true, status, plan)
        var applied = 0
        compose.setContent { GuardRouterTestTheme { Column {
            GuardRouterPackageUpdates(state, true, {}, loadNotes = { version ->
                assertEquals("1.0.10-r2", version)
                "Change from the selected release"
            })
            GuardRouterPackageUpdateFooter(state, true, { error("unexpected check") }, { applied++ }, {})
        } } }
        compose.onNodeWithText("1.0.9-r2", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("1.0.10-r2", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Change from the selected release").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_apply), ignoreCase = true).performClick()
        compose.runOnIdle { assertEquals(1, applied) }
    }

    @Test fun unsupportedNeverSaysUpToDateOrOffersAnUpdate() {
        compose.setContent { GuardRouterTestTheme { Column {
            GuardRouterPackageUpdates(RouterUpdateControlState(supported = false), true, {})
            GuardRouterPackageUpdateFooter(RouterUpdateControlState(supported = false), true, {}, {}, {})
        } } }
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_unsupported)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_current)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_apply)).assertDoesNotExist()
        compose.onNodeWithText(cliHeadingText(context.getString(R.string.guard_router_router_updates_check_entry))).assertIsNotEnabled()
    }

    @Test fun uncertainOutcomeOffersOnlyStatusAndNeverApplyOrAnotherCheck() {
        var refresh = 0
        val state = RouterUpdateControlState(supported = true,
            pending = RouterUpdatePending(RouterUpdateOperation.APPLY, "update-plan-" + "a".repeat(32), null))
        compose.setContent { GuardRouterTestTheme { Column {
            GuardRouterPackageUpdates(state, true, {})
            GuardRouterPackageUpdateFooter(state, true, { error("must not check") }, { error("must not apply") }, { refresh++ })
        } } }
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_uncertain)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_apply)).assertDoesNotExist()
        compose.onNodeWithText(cliHeadingText(context.getString(R.string.guard_router_router_updates_check_entry))).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_status)).performClick()
        compose.runOnIdle { assertEquals(1, refresh) }
    }

    @Test fun autoCheckboxSendsOneRequestAndWaitsForAuthoritativeReadback() {
        var requests = 0
        val status = RouterUpdateStatus(true, "a".repeat(64), 1, "1.0.0-r2", null, RouterUpdateAvailability.NOT_CHECKED,
            null, null, false, RouterUpdateAuto(false, 86400, null, null, null), emptyList(), null, null, null)
        compose.setContent { GuardRouterTestTheme { Column {
            GuardRouterPackageUpdates(RouterUpdateControlState(true, status), true, { requests++ })
        } } }
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_auto)).performClick().assertIsOff()
        compose.runOnIdle { assertEquals(1, requests) }
    }
    @Test fun legacyConnectionShowsDisconnectGuidanceWithoutCallingThePlatformUnsupported() {
        val status = RouterUpdateStatus(true, "a".repeat(64), 1, "1.0.0-r2", "1.0.1-r1", RouterUpdateAvailability.AVAILABLE,
            null, null, false, RouterUpdateAuto(false, 86400, null, null, RouterUpdateFailureReason.LEGACY_CONNECTION_ACTIVE),
            emptyList(), null, null, null)
        compose.setContent { GuardRouterTestTheme { Column {
            GuardRouterPackageUpdates(RouterUpdateControlState(true, status), true, {}, loadNotes = { null })
        } } }
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_disconnect_before_update)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.guard_router_router_updates_unsupported)).assertDoesNotExist()
    }

}
