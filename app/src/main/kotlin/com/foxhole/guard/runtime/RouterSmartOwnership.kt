package com.foxhole.guard.runtime

import com.foxhole.core.model.Settings
import com.foxhole.core.model.TrafficMode
import com.foxhole.core.model.VpnSession
import com.foxhole.core.runtime.RuntimeCommand
import com.foxhole.core.runtime.RuntimeCommandSource
import com.foxhole.guard.router.RouterSmartPause

internal data class RouterOwnedResume(
    val token: String,
    val profileId: Long,
    val protocolOptionId: String?,
    val requestGeneration: Long,
    val authorityRevision: Long
) {
    override fun toString(): String = "RouterOwnedResume"
}
internal fun validRouterSmartToken(value: String): Boolean = value.matches(
    Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
)
internal fun routerOwnedResumeCommand(): RuntimeCommand =
    RuntimeCommand.Reload(reason = "router_smart_owned_start", source = RuntimeCommandSource.SYSTEM)

internal fun routerSmartPausableProfile(settings: Settings, session: VpnSession?): Boolean =
    settings.traffic.mode == TrafficMode.TUNNEL && !settings.privacyRoute.enabled && !settings.i2p.enabled &&
        (!settings.statistics.dnsFilteringEnabled || settings.expert.firewallEnabled) &&
        session != null && session.profileId > 0 && !session.torActive && session.appliedTorRoute == null &&
        session.i2pEndpointGeneration == null && !session.quarantineNewApps && session.runtimeConfigFingerprint != null

internal fun routerSmartResumeOwnerMatches(
    expected: RouterOwnedResume,
    supplied: RouterOwnedResume,
    requestGeneration: Long,
    selectedProfile: Long?,
    materialGeneration: String?,
    expectedMaterialGeneration: String,
    selectionGeneration: Long,
    expectedSelectionGeneration: Long,
    authorityRevision: Long,
    idle: Boolean,
    cellular: Boolean,
    anotherVpn: Boolean,
    consent: Boolean
): Boolean =
    expected == supplied && validRouterSmartToken(supplied.token) && supplied.profileId > 0 &&
        supplied.requestGeneration == requestGeneration && supplied.profileId == selectedProfile &&
        materialGeneration == expectedMaterialGeneration && selectionGeneration == expectedSelectionGeneration &&
        supplied.authorityRevision == authorityRevision && idle && cellular && !anotherVpn && consent

internal class RouterSmartGuardState(
    val pause: RouterSmartPause,
    val stop: RouterOwnedDisconnect,
    val settings: Settings,
    val session: VpnSession,
    val materialGeneration: String,
    val selectionGeneration: Long
) {
    @Volatile var awayHandle: Long? = null

    @Volatile var acknowledged = false

    @Volatile var queued: RouterOwnedResume? = null

    @Volatile var establishedTun = false
        private set

    @Volatile var retryGeneration: Long? = null
        private set
    val ownedGeneration: Long get() = retryGeneration ?: queued?.requestGeneration ?: stop.requestGeneration

    @Synchronized fun <T> establishIfQueued(command: RouterOwnedResume, establish: () -> T?): T? {
        if (queued != command || retryGeneration != null || establishedTun) return null
        return establish()?.also { establishedTun = true }
    }

    @Synchronized fun rejectBeforeTun(command: RouterOwnedResume, currentGeneration: Long): Boolean {
        if (queued != command || currentGeneration != command.requestGeneration || establishedTun) return false
        // Keep the reserved generation for a user tap. The rejected service command cannot run again.
        retryGeneration = command.requestGeneration
        queued = null
        prepared = null
        authority = null
        return true
    }

    @Volatile var prepared: RouterSmartPreparedStart? = null

    @Volatile var authority: (() -> Boolean)? = null
    override fun toString(): String = "RouterSmartGuardState"
}
internal class RouterSmartPreparedStart(
    val owner: RouterOwnedResume,
    val settings: Settings,
    val session: VpnSession,
    val privateDnsState: com.foxhole.core.runtime.PrivateDnsState
) {
    override fun toString(): String = "RouterSmartPreparedStart"
}

internal fun routerOwnedResumeFromFields(
    token: String?,
    profileId: Long,
    optionId: String?,
    requestGeneration: Long,
    authorityRevision: Long
): RouterOwnedResume? {
    if (token == null || !validRouterSmartToken(token)) return null
    if (profileId <= 0 || requestGeneration < 0 || authorityRevision < 0) return null
    val invalidOption = optionId != null && (optionId.length !in 1..128 || optionId.any(Char::isISOControl))
    if (invalidOption) return null
    return RouterOwnedResume(token, profileId, optionId, requestGeneration, authorityRevision)
}
