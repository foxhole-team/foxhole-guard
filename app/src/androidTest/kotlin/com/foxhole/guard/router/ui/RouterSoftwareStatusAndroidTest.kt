package com.foxhole.guard.router.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlSnapshot
import com.foxhole.guard.router.RouterControlState
import com.foxhole.core.model.ThemeMode
import com.foxhole.guard.ui.cli.CliTheme
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RouterSoftwareStatusAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun softwareStatusSkeletonHidesUnconfirmedFlagsUntilReadback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val loading = mutableStateOf(true)
        val state = mutableStateOf(RouterControlState())
        compose.setContent {
            CliTheme(ThemeMode.OLED) { GuardRouterTypography { RouterAboutContent(state.value, loading = loading.value) } }
        }
        val loader = compose.onNodeWithContentDescription(context.getString(R.string.router_loader_data))
        val enabled = compose.onNodeWithText(context.getString(R.string.router_setting_enabled))
        val disabled = compose.onNodeWithText(context.getString(R.string.router_setting_disabled))
        loader.assertExists()
        enabled.assertDoesNotExist()
        disabled.assertDoesNotExist()

        compose.runOnIdle { loading.value = false }
        loader.assertDoesNotExist()
        enabled.assertDoesNotExist()
        disabled.assertDoesNotExist()

        val empty = JsonArray(emptyList())
        compose.runOnIdle {
            state.value = state.value.copy(snapshot = RouterControlSnapshot(
                1, buildJsonObject { put("localRules", false); put("vpnServerEnabled", true) },
                empty, empty, empty, emptyList(), emptyList(), null, false,
            ))
        }
        enabled.assertExists()
        disabled.assertExists()
    }
}
