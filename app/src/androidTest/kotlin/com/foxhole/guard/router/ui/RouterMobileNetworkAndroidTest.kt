package com.foxhole.guard.router.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import org.junit.Rule
import org.junit.Test
import org.junit.Assume.assumeTrue

/** Run on a dedicated target with Android's active cellular transport and Wi-Fi disconnected. */
class RouterMobileNetworkAndroidTest {
    @get:Rule val compose = createComposeRule()
    @Test fun onlyAnUnpairedCellularEntrySuppressesManagementActions() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mobileNetworkTest") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val paired = mutableStateOf(false)
        compose.setContent { GuardRouterTestTheme {
            if (rememberRouterMobileNetwork(!paired.value)) RouterUnpairedMobileContent()
            else Text("normal-entry")
        } }
        compose.onNodeWithText(context.getString(R.string.router_unpaired_mobile)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.guard_router_addon_settings_title)).assertIsEnabled()
        compose.onNodeWithContentDescription(context.getString(R.string.guard_router_router_review_add_router)).assertDoesNotExist()
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.runOnIdle { paired.value = true }
        compose.onNodeWithText("normal-entry").assertIsDisplayed()
    }
}
