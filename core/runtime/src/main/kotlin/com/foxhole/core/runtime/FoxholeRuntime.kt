package com.foxhole.core.runtime

import com.foxhole.core.model.LanProxyStatusSnapshot
import com.foxhole.core.model.LanProxyUnavailableReason
import com.foxhole.core.model.LocalProxyStatusSnapshot
import com.foxhole.core.model.LocalProxyUpstream
import com.foxhole.core.model.VpnSession
import java.net.InetAddress

/** Runtime-owned proxy endpoints and session-bound leases. */
interface RuntimeProxyControl {
    fun syncLanProxy(
        request: LanProxyRequest?,
        blocked: LanProxyUnavailableReason? = null,
    ): LanProxyStatusSnapshot = LanProxyStatusSnapshot()

    fun lanProxyStatus(): LanProxyStatusSnapshot = LanProxyStatusSnapshot()

    fun syncLocalProxy(request: LocalProxyRequest?): LocalProxyStatusSnapshot = LocalProxyStatusSnapshot()

    fun localProxyStatus(): LocalProxyStatusSnapshot = LocalProxyStatusSnapshot()

    suspend fun acquireI2pdEgressProxy(
        upstream: LocalProxyUpstream,
        isOwnerCurrent: () -> Boolean,
    ): I2pdEgressLease? = null

    suspend fun releaseI2pdEgressProxy(expected: I2pdEgressLease) {}

    fun syncTorProbeProxy(owner: TorProbeProxyOwner?): Result<TorProbeProxyLease?> =
        Result.failure(TorProbeProxyUnavailableException(TorProbeProxyFailure.NO_RUNTIME))

    /** Read-only current lease; credentials never leave process memory or enter settings. */
    fun torProbeProxyLease(): TorProbeProxyLease? = null

    /** Current owner-correlated typed failure; carries no network identity or credentials. */
    fun torProbeProxyIssue(): TorProbeProxyIssue? = null

    fun releaseTorProbeProxy(owner: TorProbeProxyOwner): Result<Boolean> =
        Result.failure(TorProbeProxyUnavailableException(TorProbeProxyFailure.NO_RUNTIME))
}

interface FoxholeRuntime : RuntimeNetworkChangeSource, RuntimeDnsRuleSetInstallSource, RuntimeProxyControl {
    suspend fun start(session: VpnSession, host: RuntimeServiceHost): Result<Unit>

    suspend fun reload(session: VpnSession, host: RuntimeServiceHost): Result<Unit>

    val atomicPolicyUpdateActive: Boolean get() = false

    suspend fun prepareAtomicPolicyUpdate(session: VpnSession): RuntimePolicyUpdate =
        throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.UNSUPPORTED)

    suspend fun quiesceForInterfaceHandover(): Boolean

    suspend fun stop(policy: RuntimeStopPolicy = RuntimeStopPolicy()): RuntimeStopResult

    suspend fun forceKill(reason: String): RuntimeKillResult =
        RuntimeKillResult(
            reason = reason,
            tunClosed = true,
            serverDetached = false,
        )

    fun nativeSnapshot(): NativeRuntimeSnapshot =
        NativeRuntimeSnapshot.NONE

    fun currentDnsServerAddress(): String? = null

    /** Null permits idle discovery only; an owned TUN with unpublished metadata must return false. */
    fun matchesCurrentTunNetwork(interfaceName: String?, dnsServers: List<InetAddress>): Boolean? = null

    fun runtimeStatsJson(): String? = null

    fun runtimeTrafficMapJson(): String? = null

    fun drainRuntimeTrafficEventsJson(max: Int): String? = null

    fun drainRuntimeAuditEventsJson(max: Int): String? = null

    fun drainRuntimeAuditEventsJson(max: Int, expectedNativeGeneration: Long): String? = null

    suspend fun installDnsRuleSet(
        name: String,
        manifest: ByteArray,
        signature: ByteArray,
        artifact: ByteArray,
    ): RuntimeDnsRuleSetInstallOutcome = RuntimeDnsRuleSetInstallOutcome.Deferred

    fun revokeFlows(target: RevokeTarget): RevokeOutcome = RevokeOutcome.NotRunning

    fun onDefaultNetworkAvailable() {
    }

    fun onDefaultNetworkLost() {
    }
}

interface RuntimeNetworkChangeSource {
    fun captureNetworkChangeLease(
        networkHandle: Long?,
        isServiceOwnerCurrent: () -> Boolean = { true },
    ): RuntimeNetworkChangeLease? = null
}

fun interface RuntimeNetworkChangeLease {
    suspend fun submit(): RuntimeNetworkChangeOutcome

    fun abandon() = Unit
}

sealed interface RuntimeDnsRuleSetInstallOutcome {
    data class Installed(val revision: Long) : RuntimeDnsRuleSetInstallOutcome

    data object Deferred : RuntimeDnsRuleSetInstallOutcome

    data object Superseded : RuntimeDnsRuleSetInstallOutcome

    data object Rejected : RuntimeDnsRuleSetInstallOutcome
}

interface RuntimeDnsRuleSetInstallLease {
    fun isCurrent(): Boolean

    suspend fun install(
        name: String,
        manifest: ByteArray,
        signature: ByteArray,
        artifact: ByteArray,
    ): RuntimeDnsRuleSetInstallOutcome
}

enum class RuntimeNetworkChangeOutcome { SUBMITTED, UNCHANGED, SUPERSEDED, UNAVAILABLE, FAILED }

interface RuntimeDnsRuleSetInstallSource {
    suspend fun captureDnsRuleSetInstallLease(
        isOwnerCurrent: () -> Boolean = { true },
    ): RuntimeDnsRuleSetInstallLease? = null
}
