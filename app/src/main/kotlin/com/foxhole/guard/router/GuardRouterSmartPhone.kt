package com.foxhole.guard.router

import com.foxhole.guard.FoxholeApplication
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal class GuardRouterSmartPhone(private val app: FoxholeApplication) : RouterSmartPhone {
    private val connection get() = app.appGraph.connectionController
    override val changes = connection.snapshot.map { Triple(it.state, it.profileId, it.protocolOptionId) }
        .distinctUntilChanged().map { Unit }
    override fun manualGeneration(): Long = connection.smartRouter.routerSmartManualGeneration()
    override fun isIdle(): Boolean = connection.smartRouter.routerSmartIdle()
    override fun isCurrent(paused: RouterSmartPause): Boolean = connection.smartRouter.routerSmartPauseCurrent(paused)
    override fun pause(
        profile: RouterConnectedProfile,
        local: RouterWifiConnection,
        verifiedAt: Long,
        authorityRevision: Long,
        pairingId: String
    ): RouterSmartPause? =
        connection.smartRouter.pauseRouterSmartIfCurrent(profile, local, verifiedAt, authorityRevision, pairingId)
    override suspend fun resume(
        paused: RouterSmartPause,
        authorityRevision: Long,
        awayHandle: Long,
        stillAllowed: () -> Boolean
    ): Boolean =
        connection.smartRouter.resumeRouterSmart(paused, authorityRevision, awayHandle, stillAllowed)
    override fun localFirewallHandle(
        paused: RouterSmartPause
    ): Long? = connection.smartRouter.routerSmartFirewallHandle(
        paused
    )
    override fun expectsLocalFirewall(
        paused: RouterSmartPause
    ): Boolean = connection.smartRouter.routerSmartExpectsFirewall(
        paused
    )
    override suspend fun manualConnect(
        paused: RouterSmartPause,
        authorityRevision: Long,
        stillAllowed: () -> Boolean
    ): Boolean =
        connection.smartRouter.manualConnectRouterSmart(paused, authorityRevision, stillAllowed)
    override fun trackingStart(paused: RouterSmartPause): Boolean = connection.smartRouter.trackingRouterSmartStart(
        paused
    )
    override fun recoverFailedStart(
        paused: RouterSmartPause
    ): Boolean = connection.smartRouter.recoverFailedRouterSmartStart(
        paused
    )
    override fun forget(paused: RouterSmartPause) = connection.smartRouter.forgetRouterSmartPause(paused)
}
