package com.foxhole.guard.router

import kotlinx.coroutines.flow.Flow

internal interface RouterSmartPhone {
    val changes: Flow<Unit>
    fun manualGeneration(): Long
    fun isIdle(): Boolean
    fun isCurrent(paused: RouterSmartPause): Boolean
    fun pause(
        profile: RouterConnectedProfile,
        local: RouterWifiConnection,
        verifiedAt: Long,
        authorityRevision: Long,
        pairingId: String
    ): RouterSmartPause?
    suspend fun resume(
        paused: RouterSmartPause,
        authorityRevision: Long,
        awayHandle: Long,
        stillAllowed: () -> Boolean
    ): Boolean
    fun localFirewallHandle(paused: RouterSmartPause): Long? = null
    fun expectsLocalFirewall(paused: RouterSmartPause): Boolean = false
    suspend fun manualConnect(paused: RouterSmartPause, authorityRevision: Long, stillAllowed: () -> Boolean): Boolean
    fun trackingStart(paused: RouterSmartPause): Boolean
    fun recoverFailedStart(paused: RouterSmartPause): Boolean
    fun forget(paused: RouterSmartPause)
}
