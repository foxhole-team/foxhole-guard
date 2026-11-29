package com.foxhole.guard.runtime

import com.foxhole.core.model.AppTunnelLane
import com.foxhole.core.model.ExpertSettings
import com.foxhole.core.model.PerAppRoutingMode
import com.foxhole.core.model.PrivacyRouteMode
import com.foxhole.core.model.PrivacyRouteScope
import com.foxhole.core.model.PrivacyRouteSettings
import com.foxhole.core.model.Profile
import com.foxhole.core.model.ProfileProtocolOption
import com.foxhole.core.model.ProfileSourceType
import com.foxhole.core.model.ProtocolHint
import com.foxhole.core.model.Settings
import com.foxhole.core.model.withLane
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnTorStartPreflightTest {
    @Test fun confirmedParallelPlacementSurvivesTheStartPresetForHysteria() {
        val scope = PrivacyRouteScope.SELECTED_APPS
        val chosen = vpnTorSettings().copy(
            expert = ExpertSettings().withLane(AppTunnelLane.TOR, listOf("example.selected"))
        )
        val profile = profileWithOptions("hy2").copy(
            protocolHint = ProtocolHint.HYSTERIA2,
            protocolOptions = emptyList(),
            selectedProtocolOptionId = null
        )
        fun start(settings: Settings) = com.foxhole.guard.core.settings.applyRoutingModePresetTo(
            settings,
            com.foxhole.core.model.RoutingModePreset.VPN_TOR,
            scope
        )
        val nested = start(chosen)
        assertEquals(
            VpnTorStartBlockReason.INCOMPATIBLE_VPN_PROTOCOL,
            vpnTorStartBlockReason(nested, profile, null, false)
        )
        val approved = com.foxhole.guard.core.settings.updatePrivacyRouteModeAndBypassVpnTunnelIn(
            chosen,
            PrivacyRouteMode.TOR_OVER_VPN,
            true
        )
        val combined = start(approved)
        assertTrue(combined.privacyRoute.bypassVpnTunnel)
        assertTrue(combined.ui.parallelTorWithVpn)
        assertNull(vpnTorStartBlockReason(combined, profile, null, false))
        assertEquals(
            com.foxhole.guard.ui.cli.home.CliConnectMode.VPN_TOR,
            com.foxhole.guard.ui.cli.home.configuredConnectMode(combined)
        )
        val standalone = com.foxhole.guard.core.settings.applyRoutingModePresetTo(
            combined,
            com.foxhole.core.model.RoutingModePreset.TOR,
            scope
        )
        assertEquals(
            com.foxhole.guard.ui.cli.home.CliConnectMode.TOR,
            com.foxhole.guard.ui.cli.home.configuredConnectMode(standalone)
        )
    }

    @Test
    fun `ordinary VPN does not require a profile through the TOR preflight`() {
        assertNull(vpnTorStartBlockReason(Settings(), null, null, torOnlyConnect = false))
    }

    @Test
    fun `stale TOR-only command is refused while the desired route is off`() {
        val moduleAvailable = Settings(
            privacyRoute = PrivacyRouteSettings(permitted = true, mode = PrivacyRouteMode.OFF),
        )

        assertEquals(
            VpnTorStartBlockReason.TOR_PERMISSION_REQUIRED,
            vpnTorStartBlockReason(moduleAvailable, null, null, torOnlyConnect = true),
        )
        assertEquals(
            VpnTorStartBlockReason.TOR_PERMISSION_REQUIRED,
            vpnTorStartBlockReason(Settings(), null, null, torOnlyConnect = true),
        )
    }

    @Test
    fun `stored TOR mode cannot pass preflight after module permission is revoked`() {
        val invalid =
            Settings(
                privacyRoute = PrivacyRouteSettings(mode = PrivacyRouteMode.TOR_OVER_VPN),
            )

        assertEquals(
            VpnTorStartBlockReason.TOR_PERMISSION_REQUIRED,
            vpnTorStartBlockReason(invalid, profileWithHint(ProtocolHint.VLESS), null, torOnlyConnect = false),
        )
    }

    @Test
    fun `direct TOR remains the supported profile-less route`() {
        assertNull(
            vpnTorStartBlockReason(
                settings = vpnTorSettings(bypassVpnTunnel = true),
                profile = null,
                protocolOptionId = null,
                torOnlyConnect = true,
            ),
        )
    }

    @Test
    fun `VPN plus TOR refuses to fall back to TOR-only without a profile`() {
        assertEquals(
            VpnTorStartBlockReason.PROFILE_REQUIRED,
            vpnTorStartBlockReason(
                settings = vpnTorSettings(),
                profile = null,
                protocolOptionId = null,
                torOnlyConnect = true,
            ),
        )
    }

    @Test
    fun `VPN plus TOR blocks a selected UDP protocol`() {
        val profile = profileWithOptions(selectedId = "wg")
        assertEquals(
            VpnTorStartBlockReason.INCOMPATIBLE_VPN_PROTOCOL,
            vpnTorStartBlockReason(vpnTorSettings(), profile, null, torOnlyConnect = false),
        )
    }

    @Test
    fun `VPN plus TOR allows a selected TCP protocol`() {
        val profile = profileWithOptions(selectedId = "vless")
        assertNull(vpnTorStartBlockReason(vpnTorSettings(), profile, null, torOnlyConnect = false))
    }

    @Test
    fun `explicit UDP override is checked instead of persisted TCP selection`() {
        val profile = profileWithOptions(selectedId = "vless")
        assertEquals(
            VpnTorStartBlockReason.INCOMPATIBLE_VPN_PROTOCOL,
            vpnTorStartBlockReason(vpnTorSettings(), profile, "wg", torOnlyConnect = false),
        )
    }

    @Test
    fun `every shipped UDP transport is incompatible with VPN plus TOR`() {
        listOf(ProtocolHint.HYSTERIA2, ProtocolHint.TUIC, ProtocolHint.WIREGUARD).forEach { hint ->
            val profile = profileWithHint(hint)
            assertEquals(
                hint.name,
                VpnTorStartBlockReason.INCOMPATIBLE_VPN_PROTOCOL,
                vpnTorStartBlockReason(vpnTorSettings(), profile, null, torOnlyConnect = false),
            )
        }
    }

    @Test
    fun `protocol test policy is transient vpn only and fail closed`() {
        val stored = vpnTorSettings().copy(i2p = Settings().i2p.copy(engaged = true))

        val runtime = stored.forProtocolTestTrafficFreeze(enabled = true)

        assertFalse(runtime.privacyRoute.enabled)
        assertFalse(runtime.i2p.engaged)
        assertTrue(stored.privacyRoute.enabled)
        assertTrue(stored.i2p.engaged)
        assertEquals(stored, stored.forProtocolTestTrafficFreeze(enabled = false))
    }

    @Test
    fun `whole-device TOR is refused while the VPN carries only the selected apps`() {
        val profile = profileWithOptions(selectedId = "vless")
        assertEquals(
            VpnTorStartBlockReason.TOR_ALL_APPS_NEEDS_FULL_TUNNEL,
            vpnTorStartBlockReason(includeSplitWholeDeviceTorSettings(), profile, null, torOnlyConnect = false),
        )
    }

    @Test
    fun `whole-device TOR stays allowed where there is no include split to contradict`() {
        val profile = profileWithOptions(selectedId = "vless")
        assertNull(
            vpnTorStartBlockReason(
                includeSplitWholeDeviceTorSettings().let {
                    it.copy(expert = it.expert.copy(perAppRoutingMode = PerAppRoutingMode.FULL_TUNNEL))
                },
                profile,
                null,
                torOnlyConnect = false,
            ),
        )
        assertEquals(
            VpnTorStartBlockReason.PROFILE_REQUIRED,
            vpnTorStartBlockReason(includeSplitWholeDeviceTorSettings(), null, null, torOnlyConnect = true),
        )
    }

    private fun includeSplitWholeDeviceTorSettings(): Settings =
        Settings(
            expert =
            ExpertSettings(perAppRoutingMode = PerAppRoutingMode.INCLUDE_SELECTED_APPS)
                .withLane(AppTunnelLane.VPN, listOf("com.example.v1")),
            privacyRoute =
            PrivacyRouteSettings(
                permitted = true,
                mode = PrivacyRouteMode.TOR_OVER_VPN,
                scope = PrivacyRouteScope.ALL_APPS,
            ),
        )

    private fun vpnTorSettings(bypassVpnTunnel: Boolean = false): Settings =
        Settings(
            privacyRoute =
            PrivacyRouteSettings(
                permitted = true,
                mode = PrivacyRouteMode.TOR_OVER_VPN,
                bypassVpnTunnel = bypassVpnTunnel,
            ),
        )

    private fun profileWithOptions(selectedId: String): Profile =
        Profile(
            id = 1L,
            name = "test",
            sourceType = ProfileSourceType.RAW_CONFIG_JSON,
            secretRef = "secret",
            protocolHint = ProtocolHint.VLESS,
            lastUpdatedAt = null,
            lastEtag = null,
            protocolOptions =
            listOf(
                ProfileProtocolOption("vless", "VLESS", ProtocolHint.VLESS),
                ProfileProtocolOption("wg", "WireGuard", ProtocolHint.WIREGUARD),
            ),
            selectedProtocolOptionId = selectedId,
            isActive = true,
        )

    private fun profileWithHint(hint: ProtocolHint): Profile =
        profileWithOptions(selectedId = "vless").copy(
            protocolHint = hint,
            protocolOptions = emptyList(),
            selectedProtocolOptionId = null,
        )
}
