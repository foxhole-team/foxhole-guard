package com.foxhole.guard.router

internal data class RouterUpdatePollStep(val delayMs: Long, val timeoutMs: Long, val statusOnly: Boolean)

// One foreground transaction epoch. Network/connection flips never reset its budgets.
internal class RouterUpdatePollBudget(private var startedAtMs: Long? = null, private val selectedRouterId: String?) {
    private var recoveryStartedAtMs: Long? = null
    private var recoveryAttempts = 0

    // First visible monitoring starts the epoch; navigation never renews it.
    fun begin(nowMs: Long): Long = startedAtMs ?: nowMs.also { startedAtMs = it }

    fun next(state: RouterControlState, nowMs: Long): RouterUpdatePollStep? {
        val started = begin(nowMs)
        if (nowMs < started || !canPoll(state)) return null
        val owned = state.updates.pending != null || state.updates.job?.running == true
        val automatic = state.updates.status?.activeAutomaticJob?.running == true
        if (!owned && !automatic) return null
        val totalRemaining = 300_000L - (nowMs - started)
        val recovering = state.stage != RouterControlStage.CONNECTED || state.updates.unreachable ||
            state.updates.reconnecting || state.updates.pending != null
        return when {
            !recovering -> liveStep(totalRemaining)
            owned -> recoveryStep(nowMs, totalRemaining)
            else -> null
        }
    }

    private fun canPoll(state: RouterControlState): Boolean {
        val paired = state.selectedRouterId == selectedRouterId && state.preferences?.enabled == true
        val requiresAccess = state.stage == RouterControlStage.PAIRING_REQUIRED || state.error in setOf(
            RouterWizardError.PIN,
            RouterWizardError.IDENTITY,
            RouterWizardError.LOCKED,
            RouterWizardError.LOCAL_NETWORK_PERMISSION,
        )
        return paired && !requiresAccess && state.updates.failure != RouterUpdateFailureReason.AUTHENTICATION_FAILED
    }

    private fun liveStep(availableMs: Long): RouterUpdatePollStep? {
        if (availableMs <= 1500L) return null
        return RouterUpdatePollStep(1500, minOf(30_500, availableMs - 1500), false)
    }

    // Only a caller-owned job can recover an interrupted connection.
    private fun recoveryStep(nowMs: Long, totalRemaining: Long): RouterUpdatePollStep? {
        val recoveryStart = recoveryStartedAtMs ?: nowMs.also { recoveryStartedAtMs = it }
        val remaining = minOf(totalRemaining, 90_000L - (nowMs - recoveryStart))
        if (recoveryAttempts >= 10) return null
        val delay = when (recoveryAttempts) {
            0 -> 2000L
            1 -> 4000L
            2 -> 8000L
            else -> 10_000L
        }
        if (remaining <= delay) return null
        recoveryAttempts++
        return RouterUpdatePollStep(delay, minOf(30_500, remaining - delay), true)
    }
}
