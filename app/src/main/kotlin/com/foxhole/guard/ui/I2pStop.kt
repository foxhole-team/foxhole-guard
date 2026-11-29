package com.foxhole.guard.ui

import com.foxhole.core.runtime.RuntimePolicyUpdateException

internal suspend fun commitI2pStop(
    stoppingTunnel: Boolean,
    disconnect: suspend () -> Unit,
    save: suspend () -> Unit,
    stopChild: suspend () -> Unit,
): Boolean {
    if (stoppingTunnel) disconnect()
    try {
        save()
    } catch (failure: RuntimePolicyUpdateException) {
        if (stoppingTunnel || failure.reason !in setOf(
                RuntimePolicyUpdateException.Reason.UNSUPPORTED,
                RuntimePolicyUpdateException.Reason.BUSY
            )
        ) {
            throw failure
        }
        return false
    }
    stopChild()
    return true
}
