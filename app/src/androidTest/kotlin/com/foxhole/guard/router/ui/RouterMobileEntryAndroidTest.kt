package com.foxhole.guard.router.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.core.settings.SettingsFastUiStore
import com.foxhole.guard.router.RouterControlPreferences
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.RouterManagementAccess
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RouterMobileEntryAndroidTest {
    @get:Rule val compose = createComposeRule()
    @Test fun unpairedCellularShowsTheInstructionAndOnlyLocalShortcutSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent { GuardRouterTestTheme { RouterUnpairedMobileContent() } }
        compose.onNodeWithText(context.getString(R.string.router_unpaired_mobile)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.guard_router_router_review_management)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.guard_router_addon_settings_title)).assertIsEnabled()
        compose.onNodeWithContentDescription(context.getString(R.string.guard_router_router_review_add_router)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.guard_router_router_review_settings)).assertDoesNotExist()
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    @Test fun offlineAddonSheetWritesBothLocalShortcutsWithoutRouterAccess() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName.matches(Regex("""com\.foxhole\.guard\.(qa\.r[a-f0-9]{32}|review[a-z0-9]+\.debug)""")))
        val store = SettingsFastUiStore(context)
        val repository = (context.applicationContext as FoxholeApplication).appGraph.settingsRepository
        val home = store.readRouterHomeShortcutVisible()
        val dock = store.readRouterDockShortcutVisible()
        try {
            compose.setContent { GuardRouterTestTheme { RouterUnpairedMobileContent() } }
            compose.onNodeWithContentDescription(context.getString(R.string.guard_router_addon_settings_title)).performClick()
            for (label in listOf(R.string.guard_router_home_shortcut_label, R.string.guard_router_dock_shortcut_label)) {
                compose.onNode(hasText(context.getString(label), ignoreCase = true) and isToggleable()).performScrollTo().performClick()
            }
            compose.runOnIdle {
                assertEquals(!home, SettingsFastUiStore(context).readRouterHomeShortcutVisible())
                assertEquals(!dock, SettingsFastUiStore(context).readRouterDockShortcutVisible())
                assertEquals(!home, repository.navigation.routerHomeShortcutVisible.value)
                assertEquals(!dock, repository.navigation.routerDockShortcutVisible.value)
            }
        } finally {
            repository.navigation.updateRouterHomeShortcutVisible(home)
            repository.navigation.updateRouterDockShortcutVisible(dock)
        }
    }

    @Test fun pairedHeaderKeepsItsDestinationWhileCheckingAndUsesLocalShortcutsForEveryUnavailableRoute() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ready = RouterControlState(stage = RouterControlStage.CONNECTED, entryAccess = RouterManagementAccess.LOCAL,
            selectedRouterId = "review", preferences = RouterControlPreferences("review"))
        val state = mutableStateOf(ready)
        val discovering = mutableStateOf(false)
        var remoteOpens = 0
        compose.setContent { GuardRouterTestTheme {
            val local = rememberLocalRouterHeaderSettings(state.value, discovering.value)
            GuardRouterAddonSettingsButton(
                enabled = local || state.value.canOpenHeaderRouterSettings(discovering.value),
                onRouterSettings = if (local) null else ({ remoteOpens++ }),
            )
        } }
        val remote = compose.onNodeWithContentDescription(context.getString(R.string.guard_router_router_review_settings))
        val local = compose.onNodeWithContentDescription(context.getString(R.string.guard_router_addon_settings_title))
        remote.assertIsEnabled().performClick()
        compose.runOnIdle { discovering.value = true; state.value = ready.copy(stage = RouterControlStage.OFFLINE) }
        remote.assertIsNotEnabled()
        local.assertDoesNotExist()
        for (route in listOf(RouterManagementAccess.LOCAL, RouterManagementAccess.REMOTE,
                RouterManagementAccess.MOBILE, RouterManagementAccess.VPN_ACTIVE, RouterManagementAccess.UNAVAILABLE)) {
            compose.runOnIdle { discovering.value = false; state.value = ready.copy(stage = RouterControlStage.OFFLINE, entryAccess = route) }
            local.assertIsEnabled()
            remote.assertDoesNotExist()
        }
        compose.runOnIdle { discovering.value = true; state.value = ready.copy(stage = RouterControlStage.CONNECTING) }
        local.assertIsEnabled()
        remote.assertDoesNotExist()
        compose.runOnIdle { discovering.value = false; state.value = ready }
        remote.assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(2, remoteOpens) }
    }
}
