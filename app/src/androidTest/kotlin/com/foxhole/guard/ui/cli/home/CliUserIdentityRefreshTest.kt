package com.foxhole.guard.ui.cli.home

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.IpInfo
import com.foxhole.guard.ui.HomeRouteUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CliUserIdentityRefreshTest {
    @get:Rule val compose = createComposeRule()

    @Test fun backgroundRefreshKeepsBothLabelsButNetworkHandoverClearsThem() {
        val observation = IpInfo("203.0.113.8", countryCode = "DE", countryName = "Germany",
            city = "Berlin", isp = null, fetchedAt = 1000)
        val home = mutableStateOf(HomeRouteUiState(connection = ConnectionSnapshot(lastChangeAt = 500),
            settingsHydrated = true, profilesLoaded = true, ipInfo = observation))
        val networkChangedAt = mutableLongStateOf(0)
        compose.setContent { CliUserNetworkSummary(home.value, networkChangedAt.longValue, connected = false) }
        compose.onNodeWithText(observation.ip).assertExists()
        compose.runOnIdle { home.value = home.value.copy(ipInfo = null, ipInfoLoading = true) }
        compose.onNodeWithText(observation.ip).assertExists()
        compose.onNodeWithText("Germany. Berlin").assertExists()
        compose.runOnIdle { networkChangedAt.longValue = 2000 }
        compose.onNodeWithText(observation.ip).assertDoesNotExist()
        compose.onNodeWithText("Germany. Berlin").assertDoesNotExist()
        compose.runOnIdle { home.value = home.value.copy(ipInfo = observation.copy(ip = "203.0.113.9", fetchedAt = 2100)) }
        compose.onNodeWithText("203.0.113.9").assertExists()
    }
}
