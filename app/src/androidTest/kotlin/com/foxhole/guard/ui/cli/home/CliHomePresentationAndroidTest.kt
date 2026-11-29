package com.foxhole.guard.ui.cli.home

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.foxhole.guard.ui.cli.CliType
import kotlin.math.abs
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.core.model.CachedActiveProfile
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.I2pNetworkPhase
import com.foxhole.core.model.I2pPhaseSnapshot
import com.foxhole.core.model.TOR_ONLY_PROFILE_ID
import com.foxhole.core.model.IpInfo
import com.foxhole.core.model.LOCAL_GUARD_PROFILE_ID
import com.foxhole.core.model.Profile
import com.foxhole.core.model.ProfileSourceType
import com.foxhole.core.model.ProtocolHint
import com.foxhole.core.model.ThemeMode
import com.foxhole.core.model.TrafficMapUiState
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeRouteUiState
import com.foxhole.guard.ui.cli.CliTheme
import com.foxhole.guard.ui.cli.components.CliFlagIcon
import com.foxhole.guard.ui.cli.map.CliMapOverviewContent
import com.foxhole.guard.ui.cli.map.CliMapOverviewPanel
import com.foxhole.guard.ui.cli.map.rememberCliMapOverviewState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CliHomePresentationAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val ready = HomeRouteUiState(profilesLoaded = true, settingsHydrated = true)

    @Test fun userKeepsOneCenteredStatusIpAndLocationSlot() {
        val ip = IpInfo("1.1.1.1", countryCode = "DE", countryName = "Germany", city = "Berlin", isp = null, fetchedAt = 2000)
        val data = mutableStateOf(ip)
        compose.setContent { CliTheme { Column {
            val home = ready.copy(connection = ConnectionSnapshot(lastChangeAt = 1000), deviceIpInfo = data.value, ipInfo = data.value,
                settings = ready.settings.copy(ui = ready.settings.ui.copy(interfaceMode = com.foxhole.core.model.InterfaceMode.USER)))
            CliTerminalHeader(home, {}, {})
            CliUserNetworkSummary(home, 0L, connected = false)
        } } }
        val status = compose.onNodeWithTag("guard_home_connection_status", useUnmergedTree = true)
        val ipRow = compose.onNodeWithText(ip.ip, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val location = compose.onNodeWithTag("guard_home_location")
        val place = location.fetchSemanticsNode().boundsInRoot
        assertTrue(status.fetchSemanticsNode().boundsInRoot.bottom <= ipRow.top && ipRow.bottom <= place.top)
        compose.onNodeWithTag("guard_status_planet", useUnmergedTree = true).assertDoesNotExist()
        val text = compose.onNodeWithText(context.getString(R.string.cli_home_status_none), ignoreCase = true,
            useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(place.center.x, text.center.x, 2f)
        compose.onNodeWithText("Germany. Berlin", useUnmergedTree = true).assertExists()
        compose.runOnIdle { data.value = ip.copy(ip = "1.1.1.2", city = null, countryCode = null, countryName = null) }
        compose.mainClock.advanceTimeBy(LOCATION_UNAVAILABLE_DELAY_MS + 1_000L)
        compose.onNodeWithText(context.getString(R.string.user_home_city_unavailable), useUnmergedTree = true).assertExists()
        assertEquals(place, location.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun connectionStatusKeepsItsTextWithoutAPlanetAcrossModesAndStates() {
        val phase = mutableStateOf(ConnectionSnapshot())
        val mode = mutableStateOf(com.foxhole.core.model.InterfaceMode.USER)
        compose.setContent { CliTheme(themeMode = ThemeMode.OLED) {
            val settings = ready.settings.copy(ui = ready.settings.ui.copy(interfaceMode = mode.value, themeMode = ThemeMode.OLED))
            CliHomeConnectionStatus(ready.copy(settings = settings, connection = phase.value))
        } }
        compose.onNodeWithText(context.getString(R.string.cli_home_status_none), ignoreCase = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("guard_status_planet", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle {
            mode.value = com.foxhole.core.model.InterfaceMode.EXPERT
            phase.value = ConnectionSnapshot(state = ConnectionState.CONNECTED, profileId = 2)
        }
        compose.onNodeWithTag("guard_home_connection_status").assertExists()
        compose.onNodeWithTag("guard_status_planet", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun activeConnectionsUsesThreeLeftAlignedSectionHeadingsAndCenteredEmptyText() {
        val map = TrafficMapUiState(originLat = 51.5, originLon = -.13, originCountryCode = "GB")
        compose.setContent { CliTheme { com.foxhole.guard.ui.cli.map.CliMapContent(map, ready, true, {}) } }
        compose.onNodeWithText(context.getString(R.string.guard_map_active_connections), ignoreCase = true).assertExists()
        compose.onNodeWithText(context.getString(R.string.cli_dock_map), ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.cli_cfg_home_additional_info_map), ignoreCase = true).assertExists()
        compose.onNodeWithText(context.getString(R.string.cli_cfg_home_additional_info_route), ignoreCase = true).assertExists()
        val empty = compose.onNodeWithTag("guard_countries_empty", useUnmergedTree = true).performScrollTo()
        val next = compose.onNodeWithText(context.getString(R.string.cli_common_no_traffic_data), ignoreCase = true, useUnmergedTree = true)
        assertEquals(empty.fetchSemanticsNode().boundsInRoot.center.x, next.fetchSemanticsNode().boundsInRoot.center.x, 1f)
        compose.onNodeWithTag("guard_map_geography", useUnmergedTree = true).performScrollTo()
        var leading: Float? = null
        for ((tag, resource) in listOf("guard_map_traffic_title" to R.string.cli_cfg_home_additional_info_map,
            "guard_map_route_title" to R.string.cli_cfg_home_additional_info_route,
            "guard_map_countries_title" to R.string.guard_map_connection_countries)) {
            val heading = compose.onNodeWithTag(tag, useUnmergedTree = true)
            heading.performScrollTo().assertTextEquals(context.getString(resource).uppercase())
            val left = heading.fetchSemanticsNode().boundsInRoot.left
            leading?.let { assertEquals(it, left, 1f) }
            leading = left
            val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            heading.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layout) }
            assertEquals(androidx.compose.ui.text.style.TextAlign.Start, layout.single().layoutInput.style.textAlign)
        }
    }

    @Test fun activitySettingsChangeTheActualStoredChoiceAndCanRestoreTheShortcut() {
        val pending = mutableListOf<Boolean>()
        val ui = mutableStateOf(ready.settings.ui.copy(interfaceMode = com.foxhole.core.model.InterfaceMode.EXPERT))
        compose.setContent { CliTheme {
            com.foxhole.guard.ui.cli.map.CliMapContent(TrafficMapUiState(), ready.copy(settings = ready.settings.copy(ui = ui.value)),
                mapEnabled = false, onEnableMap = {}, onDockChange = { pending += it })
        } }
        compose.onNodeWithContentDescription(context.getString(R.string.cli_dock_settings), ignoreCase = true).performClick()
        val toggle = compose.onNodeWithText(context.getString(R.string.guard_activity_dock_shortcut), ignoreCase = true)
        toggle.assertIsOn().performClick()
        compose.runOnIdle { assertEquals(listOf(false), pending); ui.value = ui.value.copy(activityDockOverride = false) }
        toggle.assertIsOff().performClick()
        compose.runOnIdle { assertEquals(listOf(false, true), pending); ui.value = ui.value.copy(activityDockOverride = true) }
        toggle.assertIsOn()
    }

    @Test fun expertStatusUsesNeutralInkForIdleAndConnectedInNight() {
        val live = mutableStateOf(false)
        compose.setContent { CliTheme(themeMode = ThemeMode.OLED, monochromeEnabled = true) {
            CliHomeCardPalette(ThemeMode.OLED) {
                val ui = ready.settings.ui.copy(themeMode = ThemeMode.OLED, monochromeEnabled = true)
                Column(Modifier.background(Color.Black)) {
                    CliExpertConnectionStatusFact(ready.copy(settings = ready.settings.copy(ui = ui),
                        connection = if (live.value) ConnectionSnapshot(state = ConnectionState.CONNECTED, profileId = 1L) else ConnectionSnapshot()))
                }
            }
        } }
        fun assertNeutral(text: String) {
            val pixels = compose.onNodeWithText(text, ignoreCase = true, useUnmergedTree = true).displayedPixels()
            val ink = (0 until pixels.height).flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y] } }
                .filter { it.alpha > .8f && maxOf(it.red, it.green, it.blue) > .35f }
            assertTrue(ink.isNotEmpty())
            assertTrue(ink.all { maxOf(it.red, it.green, it.blue) - minOf(it.red, it.green, it.blue) < .04f })
        }
        assertNeutral(context.getString(R.string.guard_expert_disconnected))
        compose.runOnIdle { live.value = true }
        assertNeutral(context.getString(R.string.guard_expert_connected_to, "VPN"))
    }

    @Test fun expertMetricsAndStatusDistinguishOfflineTransitionsAndAnActualError() {
        val phase = mutableStateOf(ConnectionState.IDLE)
        compose.setContent { CliTheme { Column {
            val connection = ConnectionSnapshot(state = phase.value)
            CliExpertConnectionStatusFact(ready.copy(connection = connection))
            CliUnavailableConnectionMetrics(cliHomeTransitionLabel(connection.homeFactState()))
        } } }
        val disconnected = context.getString(R.string.guard_expert_disconnected)
        compose.onNodeWithText(disconnected, ignoreCase = true).assertExists()
        compose.onAllNodesWithText(context.getString(R.string.cli_home_metric_no_connection), ignoreCase = true).assertCountEquals(3)
        for ((state, res) in listOf(ConnectionState.CONNECTING to R.string.status_connecting,
            ConnectionState.RECONNECTING to R.string.status_reconnecting)) {
            compose.runOnIdle { phase.value = state }
            compose.mainClock.advanceTimeBy(2500)
            compose.onNodeWithTag("guard_expert_connection_status").assertExists()
            compose.onAllNodesWithText(context.getString(res), ignoreCase = true, useUnmergedTree = true).assertCountEquals(4)
        }
        compose.runOnIdle { phase.value = ConnectionState.ERROR }
        compose.onNodeWithText(context.getString(R.string.notification_status_error), ignoreCase = true).assertExists()
    }

    @Test fun subscriptionExpiryAddsNoRowDuringColdLoadOrProfileSwitchWithFullIpv6() {
        val profile = Profile(1, "Example", ProfileSourceType.SUBSCRIPTION_URL, "fixture", ProtocolHint.VLESS,
            null, null, subscriptionExpiresAt = 1_889_740_800_000L, isActive = true)
        val ip = "2001:db8:abcd:1234:5678:9abc:def0:1234"
        val initial = ready.copy(profilesLoaded = false, activeProfile = profile,
            connection = ConnectionSnapshot(lastChangeAt = 500L),
            settings = ready.settings.copy(lastActiveProfile = CachedActiveProfile(1, profile.name, profile.sourceType,
                profile.protocolHint, hasSubscriptionExpiry = true)),
            ipInfo = IpInfo(ip, countryCode = "GB", countryName = "United Kingdom", city = "London", isp = null, fetchedAt = 1000))
        val state = mutableStateOf(initial)
        compose.setContent { CliTheme { CliUserNetworkSummary(state.value, 0L, connected = false) } }
        val removed = compose.onNodeWithTag("guard_home_expiry")
        val ipRow = compose.onNodeWithTag(CLI_HOME_IP_TAG)
        removed.assertDoesNotExist()
        val ipBounds = ipRow.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { state.value = initial.copy(profilesLoaded = true) }
        removed.assertDoesNotExist()
        compose.onNodeWithText(ip).assertExists()
        compose.onNodeWithText("United Kingdom. London").assertExists()
        assertEquals(ipBounds.top, ipRow.fetchSemanticsNode().boundsInRoot.top)
        compose.runOnIdle { state.value = state.value.copy(activeProfile = profile.copy(id = 2, subscriptionExpiresAt = null)) }
        removed.assertDoesNotExist()
    }

    @Test fun headerShowsUppercaseLocalGuardErrorsAndTransitionLabelsWithoutAPlanet() {
        val state = mutableStateOf(ready)
        compose.setContent { CliTheme { CliHomeConnectionStatus(state.value) } }
        val fixtures = listOf(
            ConnectionSnapshot() to R.string.cli_home_status_none,
            ConnectionSnapshot(state = ConnectionState.ERROR, profileId = LOCAL_GUARD_PROFILE_ID) to R.string.cli_home_status_error,
            ConnectionSnapshot(state = ConnectionState.CONNECTING) to R.string.cli_home_status_connecting,
            ConnectionSnapshot(state = ConnectionState.RECONNECTING) to R.string.cli_home_status_reconnecting,
            ConnectionSnapshot(state = ConnectionState.DISCONNECTING) to R.string.cli_home_state_disconnecting,
        )
        for ((connection, label) in fixtures) {
            compose.runOnIdle { state.value = ready.copy(connection = connection) }
            compose.mainClock.advanceTimeBy(2500)
            compose.onNodeWithText(context.getString(label).uppercase(context.resources.configuration.locales[0]), useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("guard_status_planet", useUnmergedTree = true).assertDoesNotExist()
        }
        compose.onNodeWithText(context.getString(R.string.cli_badge_beta)).assertDoesNotExist()
    }

    @Test fun establishedHeaderCoversVpnTorI2pAndFirewall() {
        val state = mutableStateOf(ready)
        compose.setContent { CliTheme { CliHomeConnectionStatus(state.value) } }
        fun text(id: Int) = context.getString(id).uppercase(context.resources.configuration.locales[0])
        val prefix = text(R.string.cli_home_status_connected_prefix) + " "
        val vpn = text(R.string.cli_home_status_net_vpn)
        val tor = text(R.string.cli_home_status_net_tor)
        val live = ConnectionSnapshot(state = ConnectionState.CONNECTED, profileId = 1L)
        val fixtures = listOf(
            ready.copy(connection = live) to prefix + vpn,
            ready.copy(connection = live.copy(torActive = true)) to prefix + vpn + text(R.string.cli_home_status_network_joiner) + tor,
            ready.copy(connection = live.copy(profileId = TOR_ONLY_PROFILE_ID)) to prefix + tor,
            ready.copy(settings = ready.settings.copy(i2p = ready.settings.i2p.copy(enabled = true, engaged = true)),
                i2pPhase = I2pPhaseSnapshot(I2pNetworkPhase.CONNECTED)) to prefix + text(R.string.cli_home_status_net_i2p),
            ready.copy(connection = live.copy(profileId = LOCAL_GUARD_PROFILE_ID),
                settings = ready.settings.copy(expert = ready.settings.expert.copy(firewallEnabled = true))) to text(R.string.cli_home_status_firewall_active),
        )
        for ((snapshot, expected) in fixtures) {
            compose.runOnIdle { state.value = snapshot }
            compose.onNodeWithText(expected, useUnmergedTree = true).assertExists()
        }
    }

    @Test fun statusAndPhoneIconInkTrackCapitalAndDigitHeightAtDifferentScales() {
        val fontScale = mutableStateOf(1f)
        val glyph = mutableStateOf("H")
        val icon = mutableStateOf(R.drawable.lin_shield)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale.value)) {
                CliTheme(pixelArtEnabled = false) {
                    val style = CliType.body.copy(fontSize = 20.sp)
                    Row(Modifier.background(Color.Black)) {
                        CliHomeGlyphIcon(icon.value, glyph.value, style, Color.White, Modifier.testTag("glyphIcon"))
                        Text(glyph.value, modifier = Modifier.alignByBaseline().testTag("glyphText"),
                            color = Color.White, style = style)
                    }
                }
            }
        }
        fun paintedHeight(tag: String): Int {
            val image = compose.onNodeWithTag(tag).displayedPixels()
            val rows = (0 until image.height).filter { y -> (0 until image.width).any { x ->
                image[x, y].let { it.alpha > .5f && it.red > .35f && it.green > .35f && it.blue > .35f }
            } }
            assertTrue(rows.isNotEmpty())
            return rows.last() - rows.first() + 1
        }
        for (scale in listOf(.85f, 1.5f)) for ((drawable, char) in listOf(
            R.drawable.lin_globe to "H", R.drawable.lin_shield to "H", R.drawable.lin_apps to "H", R.drawable.lin_device to "0")) {
            compose.runOnIdle { fontScale.value = scale; icon.value = drawable; glyph.value = char }
            assertTrue(abs(paintedHeight("glyphIcon") - paintedHeight("glyphText")) <= 2)
        }
    }

    @Test fun bothMapViewsKeepGeographyWithoutTheTransportLegend() {
        val full = mutableStateOf(false)
        val map = TrafficMapUiState(originLat = 51.5, originLon = -.13, originCountryCode = "GB")
        val live = ready.copy(connection = ConnectionSnapshot(state = ConnectionState.CONNECTED, profileId = 1))
        compose.setContent { CliTheme {
            val original = rememberCliMapOverviewState(map, live)
            val overview = original.copy(routeMode = original.routeMode.copy(vpn = true))
            CliMapOverviewPanel(map, live, overview, if (full.value) CliMapOverviewContent.ALL else CliMapOverviewContent.MAP,
                prewarmMapAssets = false)
        } }
        compose.onNodeWithTag("guard_map_geography", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("guard_map_transport_legend", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { full.value = true }
        compose.onNodeWithTag("guard_map_geography", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("guard_map_transport_legend", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun actualUserGeoFlagKeepsItsColorsInNightAndManualMonochrome() {
        val theme = mutableStateOf(ThemeMode.DARK)
        val mono = mutableStateOf(true)
        val code = mutableStateOf("GB")
        val direction = mutableStateOf(LayoutDirection.Ltr)
        compose.setContent { CliTheme(themeMode = theme.value, monochromeEnabled = mono.value) {
            CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                CliHomeCardPalette(theme.value) {
                    val ip = IpInfo("1.1.1.1", countryCode = code.value, countryName = "Country", city = "City", isp = null, fetchedAt = 2000)
                    val home = ready.copy(connection = ConnectionSnapshot(lastChangeAt = 1000), ipInfo = ip, deviceIpInfo = ip,
                        settings = ready.settings.copy(ui = ready.settings.ui.copy(themeMode = theme.value,
                            interfaceMode = com.foxhole.core.model.InterfaceMode.USER, monochromeEnabled = mono.value)))
                    CliUserNetworkSummary(home, 0, false, Modifier.background(Color.Black))
                }
            }
        } }
        for ((mode, manual) in listOf(ThemeMode.DARK to true, ThemeMode.OLED to true, ThemeMode.OLED to false)) {
            for (country in listOf("GB", "NL")) {
                compose.runOnIdle {
                    theme.value = mode; mono.value = manual; code.value = country
                    direction.value = if (country == "NL") LayoutDirection.Rtl else LayoutDirection.Ltr
                }
                val pixels = compose.onNodeWithContentDescription(country).displayedPixels()
                var red = false; var blue = false
                for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                    val c = pixels[x, y]
                    red = red || c.red > c.blue + .15f
                    blue = blue || c.blue > c.red + .15f
                }
                assertTrue("$country $mode manual=$manual", red && blue)
            }
        }
    }
}
