package com.foxhole.guard.router

import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.LOCAL_GUARD_PROFILE_ID
import com.foxhole.core.model.TrafficMode
import com.foxhole.core.runtime.LocalGuardMode
import com.foxhole.core.runtime.RuntimeControlPlaneOwnershipState

internal fun RuntimeControlPlaneOwnershipState.managesRouterWithFirewall(enabled: Boolean, state: ConnectionSnapshot): Boolean {
    if (!enabled || state.state != ConnectionState.CONNECTED) return false
    if (state.trafficMode != TrafficMode.TUNNEL || activeMode != TrafficMode.TUNNEL) return false
    if (activeLocalGuardMode == LocalGuardMode.FIREWALL) return state.profileId == LOCAL_GUARD_PROFILE_ID
    val session = activeSession ?: return false
    return session.profileId > 0 && session.profileId == state.profileId
}

internal data class RouterFirewallTun(val network: Long, val generation: Long)

internal fun pairedRouterFirewallTun(owned: Long, generation: Long, visibleVpns: List<Long>): RouterFirewallTun? =
    if (generation > 0 && visibleVpns.singleOrNull() == owned) RouterFirewallTun(owned, generation) else null

internal suspend fun pairedFirewallIdentity(
    expected: RouterTlsIdentity,
    owner: RouterFirewallTun,
    current: () -> RouterFirewallTun?,
    inspect: suspend () -> RouterTlsIdentity?,
): Boolean = current() == owner && inspect() == expected && current() == owner
