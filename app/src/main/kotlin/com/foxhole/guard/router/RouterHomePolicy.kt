package com.foxhole.guard.router

internal data class RouterHomeProof(
    val pairingId: String,
    val serverId: String,
    val generation: String,
    val verifiedAtElapsedMs: Long,
    val thisPhoneRouted: Boolean,
    val tunnelValidated: Boolean,
)

internal data class RouterHomeOffEvidence(val pairingId: String, val verifiedAtElapsedMs: Long, val observedRouterUptimeMs: Long? = null)

internal data class RouterPhoneSession(
    val profileId: String,
    val profileRevision: Long,
    val connectionId: Long,
)

internal data class RouterAutomaticPause(
    val owner: RouterPhoneSession,
    val pairingId: String,
)

internal sealed interface RouterHomeAction {
    data object None : RouterHomeAction
    data class Pause(val ownership: RouterAutomaticPause) : RouterHomeAction
    data class Resume(val ownership: RouterAutomaticPause) : RouterHomeAction
}

internal class RouterHomePolicy {
    private var pause: RouterAutomaticPause? = null
    private var lastHealthyAtElapsedMs: Long? = null
    private var offSinceElapsedMs: Long? = null
    private var offSinceRouterUptimeMs: Long? = null
    private var manualOverride = false
    private var observedPairingId: String? = null

    fun evaluate(
        enabled: Boolean,
        pairedId: String?,
        wifiIsPaired: Boolean,
        proof: RouterHomeProof?,
        nowElapsedMs: Long,
        connectedPhone: RouterPhoneSession?,
        selectedProfileId: String?,
        profileRevision: Long,
        phoneIdle: Boolean,
        confirmedOff: RouterHomeOffEvidence? = null,
    ): RouterHomeAction {
        if (!enabled || pairedId == null || nowElapsedMs < 0) {
            clear()
            manualOverride = false
            observedPairingId = null
            return RouterHomeAction.None
        }
        observePairing(pairedId)
        if (manualOverride && wifiIsPaired) return RouterHomeAction.None
        manualOverride = false
        val healthy = proof?.takeIf { it.isHealthyFor(pairedId, nowElapsedMs) }
        val paused = pause
        if (paused != null) {
            return if (paused.stillOwns(pairedId, connectedPhone, selectedProfileId, profileRevision)) {
                evaluatePaused(paused, wifiIsPaired, healthy, confirmedOff, nowElapsedMs, phoneIdle)
            } else {
                clear()
                RouterHomeAction.None
            }
        }
        return if (!wifiIsPaired || healthy == null || connectedPhone == null) {
            RouterHomeAction.None
        } else if (connectedPhone.matches(selectedProfileId, profileRevision)) {
            beginPause(connectedPhone, pairedId, healthy)
        } else {
            RouterHomeAction.None
        }
    }

    private fun beginPause(connectedPhone: RouterPhoneSession, pairedId: String, healthy: RouterHomeProof): RouterHomeAction {
        val ownership = RouterAutomaticPause(connectedPhone, pairedId)
        pause = ownership
        lastHealthyAtElapsedMs = healthy.verifiedAtElapsedMs
        resetLossWindow()
        return RouterHomeAction.Pause(ownership)
    }

    private fun RouterAutomaticPause.stillOwns(
        pairedId: String,
        connectedPhone: RouterPhoneSession?,
        selectedProfileId: String?,
        profileRevision: Long,
    ): Boolean = pairingId == pairedId && owner.matches(selectedProfileId, profileRevision) &&
        (connectedPhone == null || connectedPhone == owner)

    private fun observePairing(pairedId: String) {
        if (observedPairingId != null && observedPairingId != pairedId) {
            clear()
            manualOverride = false
        }
        observedPairingId = pairedId
    }

    private fun evaluatePaused(
        paused: RouterAutomaticPause,
        wifiIsPaired: Boolean,
        healthy: RouterHomeProof?,
        confirmedOff: RouterHomeOffEvidence?,
        now: Long,
        phoneIdle: Boolean,
    ): RouterHomeAction = when {
        !wifiIsPaired && phoneIdle -> resume(paused)
        healthy != null -> {
            recordHealthy(healthy.verifiedAtElapsedMs)
            RouterHomeAction.None
        }
        else -> evaluateLoss(paused, confirmedOff, now, phoneIdle)
    }

    private fun RouterPhoneSession.matches(profile: String?, revision: Long): Boolean =
        profileId == profile && profileRevision == revision

    private fun RouterHomeProof.isHealthyFor(pairedId: String, now: Long): Boolean {
        val knownServer = pairingId == pairedId && serverId.isNotBlank() && generation.isNotBlank()
        return knownServer && tunnelValidated && thisPhoneRouted && freshAt(verifiedAtElapsedMs, now)
    }

    private fun freshAt(observed: Long, now: Long): Boolean =
        now >= observed && now - observed <= FRESH_PROOF_MS

    private fun recordHealthy(observed: Long) {
        lastHealthyAtElapsedMs = maxOf(lastHealthyAtElapsedMs ?: 0L, observed)
        resetLossWindow()
    }

    private fun evaluateLoss(
        paused: RouterAutomaticPause,
        off: RouterHomeOffEvidence?,
        now: Long,
        phoneIdle: Boolean,
    ): RouterHomeAction {
        val healthy = lastHealthyAtElapsedMs
        val confirmed = off?.takeIf {
            it.pairingId == paused.pairingId && it.verifiedAtElapsedMs >= (healthy ?: 0L) && freshAt(it.verifiedAtElapsedMs, now)
        }
        val lost = if (confirmed != null) {
            observeLoss(confirmed)
        } else {
            resetLossWindow()
            false
        }
        val expired = healthy != null && now >= healthy && now - healthy >= MISSING_PROOF_GRACE_MS
        return if (phoneIdle && (lost || expired)) resume(paused) else RouterHomeAction.None
    }

    private fun observeLoss(off: RouterHomeOffEvidence): Boolean {
        val observed = off.verifiedAtElapsedMs
        val uptime = off.observedRouterUptimeMs
        val previousUptime = offSinceRouterUptimeMs
        if (uptime != null && previousUptime != null && uptime < previousUptime) resetLossWindow()
        if (offSinceElapsedMs == null) offSinceRouterUptimeMs = uptime
        val since = offSinceElapsedMs ?: observed.also { offSinceElapsedMs = it }
        val startedAt = offSinceRouterUptimeMs
        val routerSpaced = uptime == null || startedAt == null || uptime - startedAt >= CONFIRMED_LOSS_MS
        return observed >= since && observed - since >= CONFIRMED_LOSS_MS && routerSpaced
    }

    private fun resume(paused: RouterAutomaticPause): RouterHomeAction.Resume {
        clear()
        return RouterHomeAction.Resume(paused)
    }

    private fun resetLossWindow() {
        offSinceElapsedMs = null
        offSinceRouterUptimeMs = null
    }

    fun manualPhoneAction() {
        clear()
        manualOverride = true
    }
    fun pauseFailed(owner: RouterAutomaticPause) { if (pause == owner) clear() }
    fun resumeFailed(owner: RouterAutomaticPause, nowElapsedMs: Long) {
        val stillSelected = !manualOverride && observedPairingId == owner.pairingId
        if (pause == null && stillSelected && nowElapsedMs >= 0) {
            pause = owner
            lastHealthyAtElapsedMs = (nowElapsedMs - MISSING_PROOF_GRACE_MS).coerceAtLeast(0)
        }
    }

    private fun clear() {
        pause = null
        lastHealthyAtElapsedMs = null
        resetLossWindow()
    }
    private companion object {
        const val FRESH_PROOF_MS = 5000L
        const val CONFIRMED_LOSS_MS = 2000L
        const val MISSING_PROOF_GRACE_MS = 30000L
    }
}
