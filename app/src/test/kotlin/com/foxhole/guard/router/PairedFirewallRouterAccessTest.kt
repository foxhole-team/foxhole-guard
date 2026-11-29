package com.foxhole.guard.router

import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.LOCAL_GUARD_PROFILE_ID
import com.foxhole.core.model.ProtocolHint
import com.foxhole.core.model.TrafficMode
import com.foxhole.core.model.VpnSession
import com.foxhole.core.runtime.LocalGuardMode
import com.foxhole.core.runtime.RuntimeControlPlaneOwnershipState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairedFirewallRouterAccessTest {
    private val home = RouterTlsIdentity(RouterEndpoint("192.168.1.1"), "a".repeat(64))
    private val tun = RouterFirewallTun(90L, 3L)
    private val connected = ConnectionSnapshot(state = ConnectionState.CONNECTED, profileId = LOCAL_GUARD_PROFILE_ID)

    @Test fun liveLocalFirewallNeedsNoVpnProfileAndAnOwnedProfileFirewallAlsoWorks() {
        val local = RuntimeControlPlaneOwnershipState(
            activeMode = TrafficMode.TUNNEL,
            activeLocalGuardMode = LocalGuardMode.FIREWALL
        )
        assertTrue(local.managesRouterWithFirewall(true, connected))
        assertFalse(local.managesRouterWithFirewall(false, connected))
        assertFalse(local.managesRouterWithFirewall(true, connected.copy(state = ConnectionState.RECONNECTING)))
        assertFalse(local.copy(activeLocalGuardMode = LocalGuardMode.DNS).managesRouterWithFirewall(true, connected))
        val session = VpnSession(15L, "test", ProtocolHint.VLESS, configJson = "{}", correlationId = "test")
        val profile = local.copy(activeSession = session, activeLocalGuardMode = null)
        assertTrue(profile.managesRouterWithFirewall(true, connected.copy(profileId = 15L)))
        assertFalse(profile.managesRouterWithFirewall(true, connected.copy(profileId = 21L)))
    }

    @Test fun externalAmbiguousAndAbsentVpnNeverGrantAPhysicalRoute() {
        assertEquals(tun, pairedRouterFirewallTun(90L, 3L, listOf(90L)))
        assertNull(pairedRouterFirewallTun(90L, 3L, listOf(94L)))
        assertNull(pairedRouterFirewallTun(90L, 3L, listOf(90L, 94L)))
        assertNull(pairedRouterFirewallTun(90L, 3L, emptyList()))
        assertNull(pairedRouterFirewallTun(90L, 0L, listOf(90L)))
    }

    @Test fun missingOrChangedTunnelOwnerAndAnotherRouterPinRefuseManagement() = runTest {
        assertTrue(pairedFirewallIdentity(home, tun, { tun }) { home })
        assertFalse(pairedFirewallIdentity(home, tun, { null }) { error("No probe outside the firewall") })
        assertFalse(pairedFirewallIdentity(home, tun, { tun }) { null })
        assertFalse(pairedFirewallIdentity(home, tun, { tun }) { home.copy(certificateSha256 = "b".repeat(64)) })
        assertFalse(pairedFirewallIdentity(home, tun, { tun }) { home.copy(endpoint = RouterEndpoint("192.168.1.2")) })
        var active: RouterFirewallTun? = tun
        assertFalse(
            pairedFirewallIdentity(home, tun, { active }) {
                active = null
                home
            }
        )
        active = tun
        assertFalse(
            pairedFirewallIdentity(home, tun, { active }) {
                active = tun.copy(generation = 8)
                home
            }
        )
    }
}
