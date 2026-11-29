package com.foxhole.guard.router

internal enum class RouterSmartNetwork { HOME_WIFI, CELLULAR, OTHER_WIFI, UNKNOWN }
internal val RouterSmartNetwork.isAway: Boolean get() = this == RouterSmartNetwork.CELLULAR || this == RouterSmartNetwork.OTHER_WIFI

internal data class RouterSmartPause(val profile: RouterConnectedProfile, val pairingId: String, val token: String) {
    override fun toString(): String = "RouterSmartPause"
}

internal fun routerSmartConsent(settings: RouterControlPreferences, pairingId: String): Boolean =
    settings.pairingId == pairingId && settings.enabled && settings.homeAutodetection &&
        settings.publicIpConfirmed && settings.homeVpnManagementEnabled && settings.authenticatedHomeServerEnabled == true

internal fun routerSmartResumeAllowed(
    paused: RouterSmartPause,
    trusted: RouterTrustedProfile?,
    pairing: RouterPairing,
    settings: RouterControlPreferences,
    network: RouterSmartNetwork,
    idle: Boolean,
    ownedPause: Boolean,
    anotherVpn: Boolean
): Boolean = routerSmartConsent(settings, paused.pairingId) && pairing.active &&
    pairing.id == paused.pairingId && trusted != null && trusted.marker.pairingId == pairing.id &&
    trusted.certificateSha256 == pairing.identity.certificateSha256 &&
    routerLocalProfileMatches(paused.profile.id, paused.profile.configSha256, trusted.profileId, trusted.configSha256) &&
    network.isAway && idle && ownedPause && !anotherVpn

internal enum class RouterSmartWifiState { HOME, PROBE, GRACE, UNVERIFIED }

internal class RouterSmartWifiEvidence(home: Long, hint: String?, verifiedAt: Long) {
    var homeHandle = home
        private set
    var homeHint = hint
        private set
    private var observed = home
    private var observedHint = hint
    private var anchor = verifiedAt
    private var delay = homeValidity(hint)
    private var failures = 0

    fun state(handle: Long, hint: String?, now: Long, force: Boolean = false): RouterSmartWifiState {
        val sameUncertainLink = failures > 0 && observed == handle &&
            ambiguousHome(handle, observedHint) && ambiguousHome(handle, hint)
        val linkChanged = observed != handle || observedHint != hint && !sameUncertainLink
        val expired = now < anchor || now - anchor >= delay
        if (force || linkChanged || expired) {
            return RouterSmartWifiState.PROBE
        }
        return when {
            failures == 0 -> RouterSmartWifiState.HOME
            failures == 1 && ambiguousHome(handle, hint) -> RouterSmartWifiState.GRACE
            else -> RouterSmartWifiState.UNVERIFIED
        }
    }

    fun result(handle: Long, hint: String?, now: Long, authenticated: Boolean): RouterSmartWifiState {
        if (authenticated) {
            homeHandle = handle
            homeHint = hint
            failures = 0
        } else {
            val sameLink = observed == handle && (observedHint == hint || ambiguousHome(handle, observedHint) && ambiguousHome(handle, hint))
            failures = if (sameLink && now >= anchor) (failures + 1).coerceAtMost(2) else 1
        }
        observed = handle
        observedHint = hint
        anchor = now
        delay = when {
            authenticated -> homeValidity(hint)
            failures == 1 && ambiguousHome(handle, hint) -> 10_000L
            else -> 30_000L
        }
        return state(handle, hint, now)
    }

    fun mayPromptOn(handle: Long): Boolean = handle != homeHandle || observed == handle && failures >= 2 ||
        observed == handle && failures > 0 && !ambiguousHome(handle, observedHint)

    private fun ambiguousHome(handle: Long, hint: String?): Boolean =
        handle == homeHandle && (homeHint == null || hint == null || homeHint == hint)

    private fun homeValidity(hint: String?): Long = if (hint == null) 30_000L else 90_000L
}

internal fun routerSmartUncertainWifi(homeHint: String?, currentHint: String?, otherHomeHints: Set<String>): Boolean =
    homeHint == null || currentHint == null || homeHint == currentHint || currentHint in otherHomeHints

internal enum class RouterSmartReconnect { AUTOMATIC, MANUAL, WAIT }

internal fun routerSmartReconnect(
    network: RouterSmartNetwork,
    unidentifiedWifi: Boolean,
    firewall: Boolean,
    withinWindow: Boolean,
    idle: Boolean
): RouterSmartReconnect = when {
    !network.isAway || !idle && !firewall -> RouterSmartReconnect.WAIT
    unidentifiedWifi || firewall || !withinWindow -> RouterSmartReconnect.MANUAL
    else -> RouterSmartReconnect.AUTOMATIC
}

internal class RouterSmartTransitionWindow {
    private var lostAt: Long? = null
    private var manualOverride = false
    fun manualAction() { manualOverride = true }
    fun permitsPause(): Boolean = !manualOverride
    fun observe(network: RouterSmartNetwork, now: Long): Boolean {
        if (now < 0) return false
        if (network == RouterSmartNetwork.HOME_WIFI) {
            lostAt = null
            return false
        }
        if (manualOverride) {
            // Missing callbacks or an unvalidated network do not prove that the user left home.
            if (!network.isAway) return false
            manualOverride = false
            lostAt = null
        }
        val since = lostAt ?: now.also { lostAt = it }
        return network.isAway && now >= since && now - since <= 90_000L
    }
    fun expired(now: Long): Boolean = lostAt?.let { now < it || now - it > 90_000L } == true
}
