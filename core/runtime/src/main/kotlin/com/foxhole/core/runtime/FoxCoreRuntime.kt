
package com.foxhole.core.runtime

import android.os.ParcelFileDescriptor
import com.foxhole.core.model.FoxCoreSessionConfig
import com.foxhole.core.model.LanProxyStatusSnapshot
import com.foxhole.core.model.LanProxyUnavailableReason
import com.foxhole.core.model.LocalProxyStatusSnapshot
import com.foxhole.core.model.LocalProxyUpstream
import com.foxhole.core.model.VpnSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetAddress

@Suppress("LargeClass")
// Single Android owner of the JNI handle and master TUN; stale native work commits only under its generation.
internal class FoxCoreRuntime internal constructor(
    private val diagnosticsLogger: RuntimeDiagnosticsSink,
    private val translator: FoxCoreConfigTranslator = FoxCoreConfigTranslator(),
    private val native: FoxCoreNativeApi = JniFoxCoreNativeApi,
    shareNative: FoxCoreShareNativeApi = JniFoxCoreShareNativeApi,
    private val shareRuntime: FoxCoreShareRuntimeAdapter = FoxCoreShareRuntimeAdapter(shareNative),
) : FoxholeRuntime,
    RuntimeNativeStartFenceOwner,
    RuntimeSettledCancellationOwner,
    RuntimeNativeStatsSource,
    FoxCoreShareRuntime by shareRuntime {
    private val transitionMutex = Mutex()
    private val stateLock = Any()
    private val networkChanges = NetworkChangeController()

    private val lanProxy = LanProxyController(native)
    private val localProxy = LocalProxyController(native)
    private val torProbeProxy = TorProbeProxyController(native)
    private val i2pdEgressProxy = I2pdEgressProxyController(native)

    /** Owns Android's master TUN descriptor: establish, close and the ownership journal. */
    private val tunOwner = FoxCoreTunOwner(diagnosticsLogger)
    private val nativeEngine = FoxCoreNativeEngineOperations(native, diagnosticsLogger, translator)
    private val nativeStartOwnership = RuntimeNativeStartOwnership(diagnosticsLogger, tunOwner)
    private val transitionExecutor = NativeTransitionExecutor()

    @Volatile
    private var active: ActiveFoxCoreSession? = null

    @Volatile
    private var state: RuntimeState = RuntimeState.IDLE

    @Volatile
    private var generation: Long = 0L

    @Volatile
    private var activeTransitionGeneration: Long? = null

    @Volatile
    private var lastStopReason: String? = null

    @Volatile
    private var cleanupDraining: Boolean = false

    @Volatile
    private var handoverQuiesced: Boolean = false

    private val forceStopPoison = NativeForceStopPoisonController(diagnosticsLogger)

    /** Native JNI work runs outside [transitionMutex]; this is the owned transition it may finish. */
    private var pendingTransition: PendingNativeTransition? = null

    @Volatile
    private var heldPolicyUpdate: HeldPolicyUpdate? = null

    override val atomicPolicyUpdateActive: Boolean get() = heldPolicyUpdate != null

    private class HeldPolicyUpdate(
        val identity: Any,
        var candidate: FoxCoreSessionConfig,
    ) {
        fun requireCommitAccess(current: HeldPolicyUpdate?, sessionIdentity: Any?, busy: Boolean) {
            if (current !== this || sessionIdentity !== identity) {
                throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.SUPERSEDED)
            }
            if (busy) throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.BUSY)
        }
    }

    override suspend fun prepareAtomicPolicyUpdate(session: VpnSession): RuntimePolicyUpdate {
        val prepared = transitionMutex.withLock {
            val current = active ?: throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.UNSUPPORTED)
            if (pendingTransition != null || heldPolicyUpdate != null || state != RuntimeState.RUNNING) {
                throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.BUSY)
            }
            val candidate = nativeEngine.translate(session, current.policyRevision)
                ?: throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.UNSUPPORTED)
            if (!current.translated.tunPlan.capturesWholeDevice() || candidate.tunPlan != current.translated.tunPlan ||
                nativeEngine.immutableFingerprint(candidate) != current.immutableFingerprint
            ) {
                throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.UNSUPPORTED)
            }
            val held = HeldPolicyUpdate(current.sessionIdentity, candidate)
            val permit = nativeStartOwnership.open("policy_gate")
            heldPolicyUpdate = held
            pendingTransition = PendingNativeTransition.PolicyGate(permit)
            Triple(held, current, permit)
        }
        val (held, current, permit) = prepared
        val blocked = current.translated.withPolicyGate(true, current.policyRevision)
        val outcome = runAbandonableNativeRuntimeCall("policy_gate", 3_000L) {
            nativeEngine.reloadPolicy(current, blocked)
        }
        transitionMutex.withLock {
            requirePolicyUpdateOwner(held, permit)
            pendingTransition = null
            if (outcome !is PolicyReloadOutcome.Applied) {
                throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.FAILED)
            }
            active = current.copy(translated = blocked, policyRevision = outcome.revision)
        }
        current.host.onRoutingPolicyGateEstablished()
        return object : RuntimePolicyUpdate {
            override suspend fun stage(session: VpnSession) {
                transitionMutex.withLock {
                    val current = active
                    if (heldPolicyUpdate !== held || current?.sessionIdentity !== held.identity) {
                        throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.SUPERSEDED)
                    }
                    if (pendingTransition != null) {
                        throw RuntimePolicyUpdateException(
                            RuntimePolicyUpdateException.Reason.BUSY
                        )
                    }
                    val admitted = requireNotNull(current)
                    val candidate = nativeEngine.translate(session, admitted.policyRevision)
                        ?: throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.UNSUPPORTED)
                    if (candidate.tunPlan != admitted.translated.tunPlan ||
                        nativeEngine.immutableFingerprint(candidate) != admitted.immutableFingerprint
                    ) {
                        throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.UNSUPPORTED)
                    }
                    held.candidate = candidate
                }
            }
            override suspend fun commit(): Result<Unit> = runCatching { commitPolicyUpdate(held) }
        }
    }

    private fun requirePolicyUpdateOwner(held: HeldPolicyUpdate, permit: Long) {
        val sessionChanged = heldPolicyUpdate !== held || active?.sessionIdentity !== held.identity
        if (sessionChanged ||
            pendingTransition?.generation != permit || !nativeStartOwnership.isCurrent(permit)
        ) {
            throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.SUPERSEDED)
        }
    }

    private suspend fun commitPolicyUpdate(held: HeldPolicyUpdate) {
        val permit = transitionMutex.withLock {
            held.requireCommitAccess(heldPolicyUpdate, active?.sessionIdentity, pendingTransition != null)
            nativeStartOwnership.open("policy_gate_commit").also {
                pendingTransition = PendingNativeTransition.PolicyGate(it)
            }
        }
        try {
            // Install the exact candidate while blocked, then release only after that ACK.
            listOf(true, false).forEach { blocked ->
                val current = transitionMutex.withLock {
                    requirePolicyUpdateOwner(held, permit)
                    requireNotNull(active)
                }
                val translated = held.candidate.withPolicyGate(blocked, current.policyRevision)
                val outcome = runAbandonableNativeRuntimeCall("policy_gate_commit", 3_000L) {
                    nativeEngine.reloadPolicy(current, translated)
                }
                transitionMutex.withLock {
                    requirePolicyUpdateOwner(held, permit)
                    if (outcome !is PolicyReloadOutcome.Applied) {
                        throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.FAILED)
                    }
                    active = current.copy(translated = translated, policyRevision = outcome.revision)
                }
            }
            transitionMutex.withLock {
                requirePolicyUpdateOwner(held, permit)
                heldPolicyUpdate = null
                pendingTransition = null
                publish(requireNotNull(active), permit)
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable) { rearmPolicyUpdate(held, permit) }
            throw failure
        } finally {
            transitionMutex.withLock {
                if (pendingTransition?.generation == permit) pendingTransition = null
            }
        }
    }

    private suspend fun rearmPolicyUpdate(held: HeldPolicyUpdate, permit: Long) {
        val current = transitionMutex.withLock {
            active?.takeIf {
                heldPolicyUpdate === held && it.sessionIdentity === held.identity &&
                    nativeStartOwnership.isCurrent(permit)
            }
        } ?: return
        // An unacknowledged release may have advanced the revision. This owned
        // emergency block must win whichever JNI call reaches the policy lock first.
        val blocked = held.candidate.withPolicyGate(true, null)
        val outcome = runAbandonableNativeRuntimeCall("policy_gate_rearm", 3_000L) {
            nativeEngine.reloadPolicy(current, blocked)
        }
        transitionMutex.withLock {
            if (heldPolicyUpdate === held && active?.sessionIdentity === held.identity &&
                nativeStartOwnership.isCurrent(permit)
            ) {
                if (outcome is PolicyReloadOutcome.Applied) {
                    active = current.copy(translated = blocked, policyRevision = outcome.revision)
                } else {
                    state = RuntimeState.ERROR
                    diagnosticsLogger.recordFailure("foxcore", "atomic routing gate rearm was not acknowledged")
                }
            }
        }
    }

    override suspend fun start(
        session: VpnSession,
        host: RuntimeServiceHost,
    ): Result<Unit> = startWithNativePermit(session, host, openNativeStartPermit("direct_start"))

    override fun openNativeStartPermit(reason: String): Long =
        nativeStartOwnership.open(reason)

    override fun invalidateNativeStartPermit(
        generation: Long,
        reason: String,
    ): Boolean = nativeStartOwnership.invalidate(generation, reason)

    override suspend fun startWithNativePermit(
        session: VpnSession,
        host: RuntimeServiceHost,
        generation: Long,
    ): Result<Unit> {
        val preparation =
            transitionMutex.withLock {
                preemptSupersededPendingStart(generation)
                when {
                    heldPolicyUpdate != null -> NativeTransitionPreparation.Failed(
                        Result.failure(RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.BUSY)),
                    )
                    forceStopPoison.processPoisoned ->
                        NativeTransitionPreparation.Failed(
                            forceStopPoison.failure("start_prepare") { state = RuntimeState.ERROR },
                        )
                    !nativeStartOwnership.isCurrent(generation) ->
                        NativeTransitionPreparation.Failed(
                            rejectSupersededNativeStart(stage = "before_prepare"),
                        )
                    pendingTransition != null || active != null ->
                        NativeTransitionPreparation.Failed(
                            foxCoreFailure(FoxCoreRuntimeFailure.ALREADY_RUNNING),
                        )
                    else -> {
                        state = RuntimeState.PREPARING
                        val translated = nativeEngine.translate(session, expectedPolicyRevision = null)
                        if (translated == null) {
                            NativeTransitionPreparation.Failed(
                                failStart(FoxCoreRuntimeFailure.CONFIG_REJECTED),
                            )
                        } else {
                            pendingTransition = PendingNativeTransition.Start(generation = generation)
                            NativeTransitionPreparation.Ready(translated)
                        }
                    }
                }
            }
        return when (preparation) {
            is NativeTransitionPreparation.Failed -> preparation.failure
            is NativeTransitionPreparation.Ready ->
                transitionExecutor.finishStart(preparation.value, host, generation)
        }
    }

    private suspend fun finishPreparedStartFailure(
        generation: Long,
        failure: Result<Unit>,
    ): Result<Unit> =
        transitionMutex.withLock {
            val pending = pendingTransition as? PendingNativeTransition.Start
            if (pending?.generation != generation) {
                return@withLock rejectSupersededNativeStart(stage = "after_native")
            }
            discardPendingStartTunIfOwned(generation)
            if (!nativeStartOwnership.isCurrent(generation)) {
                return@withLock rejectSupersededNativeStart(stage = "after_native")
            }
            state = RuntimeState.ERROR
            failure
        }

    private fun ownsPendingStart(generation: Long): Boolean =
        (pendingTransition as? PendingNativeTransition.Start)?.generation == generation &&
            nativeStartOwnership.isCurrent(generation)

    private fun preemptSupersededPendingStart(generation: Long) {
        val pending = pendingTransition as? PendingNativeTransition.Start ?: return
        if (pending.generation == generation || nativeStartOwnership.isCurrent(pending.generation)) {
            return
        }
        pending.tun?.let(tunOwner::close)
        pendingTransition = null
    }

    private fun discardPendingStartTunIfOwned(generation: Long): Boolean {
        val pending = pendingTransition as? PendingNativeTransition.Start ?: return true
        if (pending.generation != generation) return true
        val closed = pending.tun?.let(tunOwner::close) ?: true
        pendingTransition = null
        return closed
    }

    override suspend fun reload(
        session: VpnSession,
        host: RuntimeServiceHost,
    ): Result<Unit> = reloadWithNativePermit(session, host, openNativeStartPermit("direct_reload"))

    override suspend fun reloadWithNativePermit(
        session: VpnSession,
        host: RuntimeServiceHost,
        generation: Long,
    ): Result<Unit> {
        val preparation =
            transitionMutex.withLock {
                val current = active
                when {
                    heldPolicyUpdate != null -> NativeTransitionPreparation.Failed(
                        Result.failure(RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.BUSY)),
                    )
                    forceStopPoison.processPoisoned ->
                        NativeTransitionPreparation.Failed(
                            forceStopPoison.failure("reload_prepare") { state = RuntimeState.ERROR },
                        )
                    !nativeStartOwnership.isCurrent(generation) ->
                        NativeTransitionPreparation.Failed(
                            rejectSupersededNativeStart(stage = "reload_prepare"),
                        )
                    pendingTransition != null ->
                        NativeTransitionPreparation.Failed(
                            foxCoreFailure(FoxCoreRuntimeFailure.ALREADY_RUNNING),
                        )
                    current == null ->
                        NativeTransitionPreparation.Failed(
                            foxCoreFailure(FoxCoreRuntimeFailure.NOT_RUNNING),
                        )
                    else -> {
                        val translated = nativeEngine.translate(session, current.policyRevision)
                        val nextFingerprint =
                            translated?.let { config ->
                                nativeEngine.immutableFingerprint(config)
                            }
                        when {
                            translated == null || nextFingerprint == null ->
                                NativeTransitionPreparation.Failed(
                                    restoreRunningFailure(FoxCoreRuntimeFailure.CONFIG_REJECTED),
                                )
                            translated.tunPlan != current.translated.tunPlan ->
                                NativeTransitionPreparation.Failed(
                                    restoreRunningFailure(FoxCoreRuntimeFailure.TUN_PLAN_CHANGED),
                                )
                            else -> {
                                state = RuntimeState.RELOADING
                                pendingTransition = PendingNativeTransition.Reload(generation, current)
                                NativeTransitionPreparation.Ready(
                                    PreparedNativeReload(current, translated, nextFingerprint),
                                )
                            }
                        }
                    }
                }
            }
        return when (preparation) {
            is NativeTransitionPreparation.Failed -> preparation.failure
            is NativeTransitionPreparation.Ready ->
                transitionExecutor.finishReload(preparation.value, session, host, generation)
        }
    }

    /** JNI transition continuations stay outside the mutex and commit only under generation. */
    private inner class NativeTransitionExecutor {
        suspend fun finishStart(
            translated: FoxCoreSessionConfig,
            host: RuntimeServiceHost,
            generation: Long,
        ): Result<Unit> {
            // ABI/capability probes are JNI too. A wedged load must not retain transitionMutex.
            val preflight = nativeEngine.preflight()
            val underlying = host.currentUnderlyingNetwork()
            return when {
                preflight.isFailure -> finishPreparedStartFailure(generation, preflight)
                underlying == null || underlying.networkHandle <= 0L ->
                    finishPreparedStartFailure(
                        generation,
                        foxCoreFailure(FoxCoreRuntimeFailure.UNDERLYING_NETWORK_UNAVAILABLE),
                    )
                else ->
                    when (val tun = prepareTun(translated, host, underlying, generation)) {
                        is NativeTransitionPreparation.Failed -> tun.failure
                        is NativeTransitionPreparation.Ready ->
                            startWithDnsBootstrapReader(translated, host, underlying, tun.value, generation)
                    }
            }
        }

        private suspend fun prepareTun(
            translated: FoxCoreSessionConfig,
            host: RuntimeServiceHost,
            underlying: android.net.Network,
            generation: Long,
        ): NativeTransitionPreparation<ParcelFileDescriptor> =
            transitionMutex.withLock {
                if (!ownsPendingStart(generation)) {
                    discardPendingStartTunIfOwned(generation)
                    NativeTransitionPreparation.Failed(
                        rejectSupersededNativeStart(stage = "before_tun"),
                    )
                } else {
                    val established = tunOwner.establish(host, underlying, translated.tunPlan)
                    if (established == null) {
                        pendingTransition = null
                        NativeTransitionPreparation.Failed(
                            failStart(FoxCoreRuntimeFailure.TUN_ESTABLISH_FAILED),
                        )
                    } else {
                        pendingTransition = PendingNativeTransition.Start(generation, established)
                        state = RuntimeState.STARTING
                        NativeTransitionPreparation.Ready(established)
                    }
                }
            }

        private suspend fun startWithDnsBootstrapReader(
            translated: FoxCoreSessionConfig,
            host: RuntimeServiceHost,
            underlying: android.net.Network,
            tun: ParcelFileDescriptor,
            generation: Long,
        ): Result<Unit> {
            val bootstrap = translated.dnsRuleSetBootstrap
            val reader = if (bootstrap?.stagedBundleToken != null) {
                host.captureDnsBootstrapReadLease(bootstrap)
                    ?: return finishPreparedStartFailure(generation, foxCoreFailure(FoxCoreRuntimeFailure.NATIVE_START_FAILED))
            } else {
                null
            }
            return runWithDnsBootstrapReader(reader, {
                diagnosticsLogger.recordFailure("dns", "DNS bootstrap reader cleanup pending")
            }) { startAndCommit(translated, host, underlying, tun, generation) }
        }

        private suspend fun startAndCommit(
            translated: FoxCoreSessionConfig,
            host: RuntimeServiceHost,
            underlying: android.net.Network,
            tun: ParcelFileDescriptor,
            generation: Long,
        ): Result<Unit> {
            val started = try {
                nativeEngine.start(tun, underlying, host, translated)
            } catch (error: FoxCoreRuntimeException) {
                return finishPreparedStartFailure(generation, Result.failure(error))
            }
                ?: return finishPreparedStartFailure(
                    generation,
                    foxCoreFailure(FoxCoreRuntimeFailure.NATIVE_START_FAILED),
                )
            val next = started.copy(dnsServers = translated.tunPlan.advertisedDnsServers)
            val committed =
                transitionMutex.withLock {
                    val poisonedOutcome = forceStopPoison.poisonedOutcome
                    when {
                        poisonedOutcome != null -> {
                            if ((pendingTransition as? PendingNativeTransition.Start)?.generation == generation) {
                                pendingTransition = null
                            }
                            false
                        }
                        !ownsPendingStart(generation) -> false
                        else -> {
                            pendingTransition = null
                            nativeStartOwnership.commitIfCurrent(generation) {
                                publishState(next, generation)
                            }
                        }
                    }
                }
            return if (committed) {
                recordPublished(next)
                announceVerifiedDnsBootstrap(translated, host)
                Result.success(Unit)
            } else {
                discardSupersededNativeStart(next, generation)
            }
        }

        private fun commitReloadOutcome(
            prepared: PreparedNativeReload,
            outcome: NativeReloadOutcome,
            generation: Long,
        ): Result<Unit> =
            when (outcome) {
                is NativeReloadOutcome.PolicyApplied -> {
                    publish(
                        prepared.current.copy(
                            translated = outcome.translated,
                            policyRevision = outcome.revision,
                        ),
                        generation,
                    )
                    Result.success(Unit)
                }
                is NativeReloadOutcome.Replaced -> {
                    publish(outcome.session, generation)
                    Result.success(Unit)
                }
                is NativeReloadOutcome.RestoredFailure -> {
                    outcome.restored?.let { restored -> publish(restored, generation) }
                    restoreRunningFailure(outcome.failure)
                }
                NativeReloadOutcome.PolicyCallFailed ->
                    restoreRunningFailure(FoxCoreRuntimeFailure.POLICY_RELOAD_FAILED)
                is NativeReloadOutcome.PolicyRefused ->
                    restoreRunningFailure(policyReloadFailure(outcome.code))
                NativeReloadOutcome.StopFailed -> {
                    clearActive(reason = "replace_stop_failed")
                    state = RuntimeState.ERROR
                    foxCoreFailure(FoxCoreRuntimeFailure.NATIVE_STOP_FAILED)
                }
                NativeReloadOutcome.Superseded ->
                    rejectSupersededNativeStart(stage = "reload_native")
            }

        suspend fun finishReload(
            prepared: PreparedNativeReload,
            session: VpnSession,
            host: RuntimeServiceHost,
            generation: Long,
        ): Result<Unit> {
            // Both paths cross JNI without transitionMutex; stop can fence the generation.
            val outcome =
                if (prepared.nextFingerprint == prepared.current.immutableFingerprint) {
                    executePolicyReload(prepared, session, generation)
                } else {
                    executeReplacementReload(prepared, host, generation)
                }
            var poisonedOutcome: NativeForceStopOutcome? = null
            val committed =
                transitionMutex.withLock {
                    poisonedOutcome = forceStopPoison.poisonedOutcome
                    when {
                        poisonedOutcome != null -> {
                            if ((pendingTransition as? PendingNativeTransition.Reload)?.generation == generation) {
                                pendingTransition = null
                            }
                            null
                        }
                        !ownsPendingReload(generation, prepared.current) -> null
                        else -> {
                            pendingTransition = null
                            commitReloadOutcome(prepared, outcome, generation)
                        }
                    }
                }
            if (committed != null) return committed
            val discarded =
                outcome.startedSessionOrNull()?.let { late ->
                    discardSupersededNativeStart(late, generation)
                }
            return poisonedOutcome
                ?.let { poison -> nativeForceStopPoisonedFailure(poison, "reload_commit") }
                ?: discarded
                ?: rejectSupersededNativeStart(stage = "reload_commit")
        }

        suspend fun stopLocked(
            policy: RuntimeStopPolicy,
            nativeCallTimeoutMs: Long = nativeStopCallTimeoutMs(policy),
        ): RuntimeStopResult {
            val startedAt = System.nanoTime()
            val pendingTunClosed = cancelPendingTransition("stop")
            val current = active
            if (current == null) {
                state = RuntimeState.IDLE
                return RuntimeStopResult(
                    closeServiceOk = true,
                    closeServerOk = true,
                    tunClosed = pendingTunClosed,
                    escalatedToKill = false,
                    elapsedMs = elapsedMillis(startedAt),
                    forceStopOutcome = forceStopPoison.current,
                )
            }
            state = RuntimeState.STOPPING
            cleanupDraining = true
            val wasQuiesced = handoverQuiesced
            val stop =
                when {
                    forceStopPoison.processPoisoned ->
                        NativeStopOutcome(
                            stopped = false,
                            escalated = false,
                            forceStopOutcome = forceStopPoison.current,
                        )
                    wasQuiesced -> NativeStopOutcome(stopped = true, escalated = false)
                    else -> nativeEngine.stop(current.handle, policy, nativeCallTimeoutMs)
                }
            val forceStopOutcome = forceStopPoison.remember(stop.forceStopOutcome, current.host)
            val nativeStopped = stop.stopped
            val nativeTunProbe =
                if (wasQuiesced) NativeTunDescriptorProbe.CLOSED else probeTunDescriptor(current.nativeTunFd)
            val tunClosed =
                if (shouldCloseMasterTun(nativeTunProbe)) {
                    tunOwner.close(current.tun)
                } else {
                    false
                }
            applyTeardownSettlement(nativeReleased = nativeStopped, tunClosed = tunClosed, reason = "stop")
            tunOwner.recordOwnershipAfterClose(
                session = current,
                nativeTunProbe = nativeTunProbe,
                masterTunClosed = tunClosed,
                reason = "stop",
            )
            cleanupDraining = false
            return RuntimeStopResult(
                closeServiceOk = nativeStopped,
                closeServerOk = nativeStopped,
                tunClosed = tunClosed,
                escalatedToKill = stop.escalated,
                elapsedMs = elapsedMillis(startedAt),
                forceStopOutcome = forceStopOutcome,
            )
        }
    }

    private fun ownsPendingReload(
        generation: Long,
        current: ActiveFoxCoreSession,
    ): Boolean {
        val pending = pendingTransition as? PendingNativeTransition.Reload
        return pending?.generation == generation && pending.session === current &&
            active?.sessionIdentity === current.sessionIdentity && nativeStartOwnership.isCurrent(generation)
    }

    private fun executePolicyReload(
        prepared: PreparedNativeReload,
        session: VpnSession,
        generation: Long,
    ): NativeReloadOutcome {
        val first = nativeEngine.reloadPolicy(prepared.current, prepared.translated)
        if (first !is PolicyReloadOutcome.Refused ||
            policyReloadFailure(first.code) != FoxCoreRuntimeFailure.POLICY_REVISION_CONFLICT
        ) {
            return first.toNativeReloadOutcome(prepared.translated)
        }
        if (!nativeStartOwnership.isCurrent(generation)) {
            return NativeReloadOutcome.Superseded
        }
        val unconditional = nativeEngine.translate(session, expectedPolicyRevision = null)
            ?: return NativeReloadOutcome.RestoredFailure(
                restored = prepared.current,
                failure = FoxCoreRuntimeFailure.CONFIG_REJECTED,
            )
        return nativeEngine.reloadPolicy(prepared.current, unconditional).toNativeReloadOutcome(unconditional)
    }

    private suspend fun executeReplacementReload(
        prepared: PreparedNativeReload,
        host: RuntimeServiceHost,
        generation: Long,
    ): NativeReloadOutcome {
        if (transitionMutex.withLock { forceStopPoison.processPoisoned }) {
            return NativeReloadOutcome.StopFailed
        }
        val replacement = try {
            nativeEngine.withDnsContinuation(
                handle = prepared.current.handle,
                isCurrent = { nativeStartOwnership.isCurrent(generation) },
                stop = { nativeEngine.stop(prepared.current.handle, REPLACEMENT_STOP_POLICY) },
            ) { token, stopped ->
                val forceStopOutcome =
                    transitionMutex.withLock {
                        forceStopPoison.remember(stopped.forceStopOutcome, prepared.current.host)
                    }
                val network = host.currentUnderlyingNetwork()
                when {
                    !stopped.stopped || forceStopOutcome.processPoisoned -> NativeReloadOutcome.StopFailed
                    !nativeStartOwnership.isCurrent(generation) -> NativeReloadOutcome.Superseded
                    network == null || network.networkHandle <= 0L ->
                        NativeReloadOutcome.RestoredFailure(
                            restored = restorePreviousNativeSession(prepared.current, generation, token),
                            failure = FoxCoreRuntimeFailure.UNDERLYING_NETWORK_UNAVAILABLE,
                        )
                    else -> {
                        val next = try {
                            nativeEngine.start(prepared.current.tun, network, host, prepared.translated, token)
                                ?.copy(
                                    immutableFingerprint = prepared.nextFingerprint,
                                    dnsServers = prepared.current.dnsServers,
                                )
                        } catch (error: FoxCoreRuntimeException) {
                            return@withDnsContinuation NativeReloadOutcome.RestoredFailure(
                                restored = restorePreviousNativeSession(prepared.current, generation, token),
                                failure = error.failure,
                            )
                        }
                        next?.let(NativeReloadOutcome::Replaced)
                            ?: NativeReloadOutcome.RestoredFailure(
                                restored = restorePreviousNativeSession(prepared.current, generation, token),
                                failure = FoxCoreRuntimeFailure.NATIVE_START_FAILED,
                            )
                    }
                }
            }
        } catch (poisoned: NativeForceStopPoisonedException) {
            transitionMutex.withLock {
                forceStopPoison.remember(poisoned.forceStopOutcome, prepared.current.host)
                state = RuntimeState.ERROR
            }
            return NativeReloadOutcome.StopFailed
        }
        return when (replacement) {
            is FoxCoreDnsContinuation.Completed -> replacement.value
            FoxCoreDnsContinuation.Unavailable -> NativeReloadOutcome.RestoredFailure(
                restored = prepared.current,
                failure = FoxCoreRuntimeFailure.DNS_CONTINUATION_UNAVAILABLE,
            )
            FoxCoreDnsContinuation.Superseded -> NativeReloadOutcome.Superseded
        }
    }

    private fun restorePreviousNativeSession(
        previous: ActiveFoxCoreSession,
        generation: Long,
        dnsContinuation: Long,
    ): ActiveFoxCoreSession? {
        if (!nativeStartOwnership.isCurrent(generation)) return null
        val network = previous.host.currentUnderlyingNetwork() ?: return null
        val restored = try {
            nativeEngine.start(
                tun = previous.tun,
                network = network,
                host = previous.host,
                translated = previous.translated,
                dnsContinuation = dnsContinuation,
            )
        } catch (_: FoxCoreRuntimeException) {
            null
        }
        return restored?.copy(
            policyRevision = previous.policyRevision,
            dnsServers = previous.dnsServers,
        )
    }

    override suspend fun quiesceForInterfaceHandover(): Boolean =
        transitionMutex.withLock {
            val current = active ?: return@withLock true
            if (heldPolicyUpdate != null) return@withLock false
            if (handoverQuiesced) {
                return@withLock true
            }
            if (forceStopPoison.processPoisoned) {
                state = RuntimeState.ERROR
                return@withLock false
            }
            state = RuntimeState.STOPPING
            cleanupDraining = true
            val stopped = nativeEngine.stop(current.handle, REPLACEMENT_STOP_POLICY)
            val forceStopOutcome = forceStopPoison.remember(stopped.forceStopOutcome, current.host)
            val nativeTunProbe = probeTunDescriptor(current.nativeTunFd)
            if (forceStopOutcome.processPoisoned ||
                !stopped.stopped ||
                nativeTunProbe != NativeTunDescriptorProbe.CLOSED
            ) {
                cleanupDraining = false
                state = RuntimeState.ERROR
                return@withLock false
            }
            handoverQuiesced = true
            shareRuntime.detach()
            lanProxy.onSessionGone()
            localProxy.sync(handle = null, request = null)
            torProbeProxy.sync(handle = null, requestedOwner = null)
            i2pdEgressProxy.reset()
            synchronized(stateLock) {
                generation += 1L
                lastStopReason = "interface_handover"
            }
            cleanupDraining = false
            diagnosticsLogger.recordStructured(
                "foxcore",
                "native runtime quiesced for interface handover",
                "generation=$generation",
                "master_tun_held=${current.tun.fileDescriptor.valid()}",
                "native_tun_released=true",
                "escalated=${stopped.escalated}",
            )
            true
        }

    override suspend fun stop(policy: RuntimeStopPolicy): RuntimeStopResult =
        transitionMutex.withLock { transitionExecutor.stopLocked(policy) }

    override suspend fun forceKill(reason: String): RuntimeKillResult =
        transitionMutex.withLock {
            forceKillLocked(reason)
        }

    override suspend fun abortNativeTransition(
        generation: Long,
        reason: String,
    ): RuntimeKillResult? =
        transitionMutex.withLock {
            val ownsPending = pendingTransition?.generation == generation
            val ownsActive = activeTransitionGeneration == generation
            if (!ownsPending && !ownsActive) return@withLock null
            nativeStartOwnership.invalidate(generation, reason)
            forceKillLocked(reason)
        }

    override suspend fun abortSettledNativeTransition(
        generation: Long,
        reason: String,
        deadlineNanos: Long,
    ): RuntimeKillResult? {
        while (!transitionMutex.tryLock()) {
            val remaining = remainingRuntimeCancellationMillis(deadlineNanos)
            if (remaining == 0L) return abortNativeTransition(generation, reason)
            delay(minOf(remaining, 10L))
        }
        var requireForceAbort = false
        val result = try {
            val ownsPending = pendingTransition?.generation == generation
            val ownsActive = activeTransitionGeneration == generation
            if (!ownsPending && !ownsActive) return null
            nativeStartOwnership.invalidate(generation, reason)
            val remaining = remainingRuntimeCancellationMillis(deadlineNanos)
            if (remaining == 0L) {
                requireForceAbort = true
                null
            } else {
                val stopped = transitionExecutor.stopLocked(RuntimeStopPolicy(), nativeCallTimeoutMs = remaining)
                RuntimeKillResult(
                    reason = safeReason(reason),
                    tunClosed = stopped.tunClosed,
                    serverDetached = stopped.closeServerOk,
                    closeDetached = !stopped.closeServerOk || !stopped.tunClosed,
                    forceStopOutcome = stopped.forceStopOutcome,
                )
            }
        } finally {
            transitionMutex.unlock()
        }
        return if (requireForceAbort) abortNativeTransition(generation, reason) else result
    }

    private suspend fun forceKillLocked(reason: String): RuntimeKillResult {
        val pendingTunClosed = cancelPendingTransition("force_kill:$reason")
        val current = active
        if (current == null) {
            activeTransitionGeneration = null
            lastStopReason = safeReason(reason)
            state = RuntimeState.IDLE
            return RuntimeKillResult(
                reason = safeReason(reason),
                tunClosed = pendingTunClosed,
                serverDetached = true,
                forceStopOutcome = forceStopPoison.current,
            )
        }
        state = RuntimeState.KILLING
        cleanupDraining = true
        val wasQuiesced = handoverQuiesced
        val nativeForceStopOutcome =
            when {
                forceStopPoison.processPoisoned -> forceStopPoison.current
                wasQuiesced -> NativeForceStopOutcome.NOT_ATTEMPTED
                else -> nativeEngine.forceKill(current.handle)
            }
        val forceStopOutcome = forceStopPoison.remember(nativeForceStopOutcome, current.host)
        val killed = wasQuiesced || nativeForceStopOutcome.handleReleased
        val nativeTunProbe =
            if (wasQuiesced) NativeTunDescriptorProbe.CLOSED else probeTunDescriptor(current.nativeTunFd)
        val tunClosed =
            if (shouldCloseMasterTun(nativeTunProbe)) {
                tunOwner.close(current.tun)
            } else {
                false
            }
        applyTeardownSettlement(nativeReleased = killed, tunClosed = tunClosed, reason = reason)
        tunOwner.recordOwnershipAfterClose(
            session = current,
            nativeTunProbe = nativeTunProbe,
            masterTunClosed = tunClosed,
            reason = "force_kill",
        )
        cleanupDraining = false
        return RuntimeKillResult(
            reason = safeReason(reason),
            tunClosed = tunClosed,
            serverDetached = killed,
            closeDetached = !killed || !tunClosed,
            forceStopOutcome = forceStopOutcome,
        )
    }

    /** Fences the JNI frame before releasing any Android-owned pending TUN. Mutex-only. */
    private fun cancelPendingTransition(reason: String): Boolean {
        heldPolicyUpdate = null
        val pending = pendingTransition ?: return true
        nativeStartOwnership.invalidate(pending.generation, reason)
        pendingTransition = null
        return when (pending) {
            is PendingNativeTransition.Start -> pending.tun?.let(tunOwner::close) ?: true
            is PendingNativeTransition.Reload -> true
            is PendingNativeTransition.PolicyGate -> true
        }
    }

    override fun nativeSnapshot(): NativeRuntimeSnapshot {
        val current = active
        return NativeRuntimeSnapshot(
            hasEngineHandle = current != null && !handoverQuiesced,
            hasTunFileDescriptor = current?.tun?.fileDescriptor?.valid() == true,
            hasHost = current != null && !handoverQuiesced,
            hasConfig = current != null,
            dnsServerAddress = current?.dnsServers?.firstOrNull(),
            nativeGeneration = generation,
            nativeState = state,
            cleanupDraining = cleanupDraining,
            lastStopReason = lastStopReason,
            lastCloseDetached = false,
            masterTunFd = tunOwner.masterTunFd,
        )
    }

    override fun currentDnsServerAddress(): String? = active?.dnsServers?.firstOrNull()

    override fun matchesCurrentTunNetwork(interfaceName: String?, dnsServers: List<InetAddress>): Boolean? {
        val current = active
        val masterFd = tunOwner.masterTunFd
        if (current == null && masterFd == null) return null
        if (current == null || masterFd != current.masterTunFd) return false
        val ownerGeneration = generation
        return matchesOwnedTunNetwork(
            tunFd = current.masterTunFd,
            advertisedDnsServers = current.dnsServers,
            networkInterfaceName = interfaceName,
            networkDnsServers = dnsServers,
            readFdInfo = { fd ->
                File("/proc/self/fdinfo/$fd").bufferedReader().use { reader ->
                    val buffer = CharArray(4096)
                    val count = reader.read(buffer)
                    if (count > 0) String(buffer, 0, count) else ""
                }
            },
            isCurrent = {
                active === current && generation == ownerGeneration &&
                    tunOwner.masterTunFd == current.masterTunFd && current.tun.fileDescriptor.valid()
            },
        )
    }

    override fun onDefaultNetworkAvailable() {
        val owner = synchronized(stateLock) { networkChanges.runningNetworkOwner()?.let { it to generation } } ?: return
        val network = owner.first.host.currentUnderlyingNetwork() ?: return
        networkChanges.submitCompatibilityNetworkChange(network.networkHandle, owner)
    }

    override fun onDefaultNetworkLost() {
        val owner = synchronized(stateLock) { networkChanges.runningNetworkOwner()?.let { it to generation } } ?: return
        networkChanges.submitCompatibilityNetworkChange(null, owner)
    }

    override fun captureNetworkChangeLease(
        networkHandle: Long?,
        isServiceOwnerCurrent: () -> Boolean,
    ): RuntimeNetworkChangeLease? {
        val request = networkChanges.captureNativeNetworkChange(networkHandle, isServiceOwnerCurrent) ?: return null
        return object : RuntimeNetworkChangeLease {
            override suspend fun submit(): RuntimeNetworkChangeOutcome {
                try {
                    return withContext(Dispatchers.IO) {
                        transitionMutex.withLock {
                            val callerContext = currentCoroutineContext()
                            callerContext.ensureActive()
                            networkChanges.submitNativeNetworkChange(request) { callerContext.ensureActive() }
                        }
                    }
                } finally {
                    networkChanges.failIncompleteNetworkChange(request)
                }
            }

            override fun abandon() = networkChanges.abandon(request)
        }
    }

    private inner class NetworkChangeController {
        private var networkChangeRevision = 0L
        private var lastNetworkChange: NativeNetworkChangeRequest? = null
        private var latestNetworkLossRevision = 0L
        private var completedNetworkLossRevision = 0L
        fun captureNativeNetworkChange(
            networkHandle: Long?,
            isServiceOwnerCurrent: () -> Boolean,
            expectedOwner: Pair<ActiveFoxCoreSession, Long>? = null,
        ): NativeNetworkChangeRequest? {
            if (networkHandle != null && networkHandle <= 0L) return null
            return synchronized(stateLock) {
                val current = runningNetworkOwner() ?: return@synchronized null
                if (expectedOwner != null && !networkOwnerMatches(expectedOwner, current)) return@synchronized null
                val previous = lastNetworkChange
                val sameOwner = previous?.matches(current, generation) == true
                if (previous != null && duplicateNetworkChange(previous, current, networkHandle)) {
                    return@synchronized null
                }
                if (!sameOwner) {
                    latestNetworkLossRevision = 0L
                    completedNetworkLossRevision = 0L
                }
                val revision = ++networkChangeRevision
                if (networkHandle == null) latestNetworkLossRevision = revision
                NativeNetworkChangeRequest(
                    current.sessionIdentity,
                    current.handle,
                    generation,
                    networkHandle,
                    latestNetworkLossRevision,
                    isServiceOwnerCurrent,
                ).also { lastNetworkChange = it }
            }
        }

        private fun duplicateNetworkChange(
            request: NativeNetworkChangeRequest,
            current: ActiveFoxCoreSession,
            networkHandle: Long?,
        ): Boolean {
            val live = request.phase == NetworkChangePhase.PENDING || request.phase == NetworkChangePhase.SUCCEEDED
            return request.matches(current, generation) && request.networkHandle == networkHandle &&
                live && request.isServiceOwnerCurrent()
        }

        private fun networkOwnerMatches(owner: Pair<ActiveFoxCoreSession, Long>, current: ActiveFoxCoreSession): Boolean =
            owner.first.sessionIdentity === current.sessionIdentity && owner.first.handle == current.handle &&
                owner.second == generation

        fun submitCompatibilityNetworkChange(networkHandle: Long?, owner: Pair<ActiveFoxCoreSession, Long>) {
            val request = captureNativeNetworkChange(networkHandle, { true }, owner) ?: return
            if (!transitionMutex.tryLock()) {
                failIncompleteNetworkChange(request)
                return
            }
            try {
                submitNativeNetworkChange(request) {}
            } finally {
                transitionMutex.unlock()
                failIncompleteNetworkChange(request)
            }
        }

        fun submitNativeNetworkChange(
            request: NativeNetworkChangeRequest,
            beforeNative: () -> Unit,
        ): RuntimeNetworkChangeOutcome {
            if (!request.isServiceOwnerCurrent()) return RuntimeNetworkChangeOutcome.SUPERSEDED
            val preparation = synchronized(stateLock) { prepareNetworkChange(request) }
            if (preparation != null) return preparation
            if (!request.isServiceOwnerCurrent()) return RuntimeNetworkChangeOutcome.SUPERSEDED
            beforeNative()
            try {
                if (request.networkHandle == null) {
                    native.networkChanged(request.handle)
                } else {
                    native.networkChangedWithHandle(request.handle, request.networkHandle)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                diagnosticsLogger.record("network", "foxcore network handoff failed")
                return RuntimeNetworkChangeOutcome.FAILED
            }
            return synchronized(stateLock) { commitNetworkChange(request) }
        }

        private fun prepareNetworkChange(request: NativeNetworkChangeRequest): RuntimeNetworkChangeOutcome? {
            if (request.phase == NetworkChangePhase.ABANDONED) return RuntimeNetworkChangeOutcome.SUPERSEDED
            val owner = runningNetworkOwner() ?: return RuntimeNetworkChangeOutcome.UNAVAILABLE
            if (lastNetworkChange !== request || !request.matches(owner, generation)) {
                return RuntimeNetworkChangeOutcome.SUPERSEDED
            }
            val needsRebind = request.networkHandle == null || request.networkHandle != owner.networkHandle ||
                latestNetworkLossRevision > completedNetworkLossRevision
            return if (needsRebind) {
                null
            } else {
                request.phase = NetworkChangePhase.SUCCEEDED
                RuntimeNetworkChangeOutcome.UNCHANGED
            }
        }

        private fun commitNetworkChange(request: NativeNetworkChangeRequest): RuntimeNetworkChangeOutcome {
            val owner = runningNetworkOwner() ?: return RuntimeNetworkChangeOutcome.UNAVAILABLE
            if (!request.matches(owner, generation)) return RuntimeNetworkChangeOutcome.SUPERSEDED
            request.networkHandle?.let { networkHandle ->
                active = owner.copy(networkHandle = networkHandle)
                completedNetworkLossRevision = maxOf(completedNetworkLossRevision, request.lossRevision)
            }
            request.phase = NetworkChangePhase.SUCCEEDED
            return RuntimeNetworkChangeOutcome.SUBMITTED
        }

        fun runningNetworkOwner(): ActiveFoxCoreSession? {
            if (state != RuntimeState.RUNNING || pendingTransition != null || generation <= 0L) return null
            if (cleanupDraining || handoverQuiesced) return null
            return active
        }

        fun abandon(request: NativeNetworkChangeRequest) {
            synchronized(stateLock) {
                if (request.phase != NetworkChangePhase.SUCCEEDED) request.phase = NetworkChangePhase.ABANDONED
            }
        }

        fun failIncompleteNetworkChange(request: NativeNetworkChangeRequest) {
            synchronized(stateLock) {
                if (request.phase == NetworkChangePhase.PENDING) request.phase = NetworkChangePhase.FAILED
            }
        }
    }

    private enum class NetworkChangePhase { PENDING, SUCCEEDED, FAILED, ABANDONED }

    private class NativeNetworkChangeRequest(
        val sessionIdentity: Any,
        val handle: Long,
        val generation: Long,
        val networkHandle: Long?,
        val lossRevision: Long,
        val isServiceOwnerCurrent: () -> Boolean,
    ) {
        var phase = NetworkChangePhase.PENDING

        fun matches(current: ActiveFoxCoreSession, currentGeneration: Long): Boolean =
            current.sessionIdentity === sessionIdentity && current.handle == handle && currentGeneration == generation
    }

    override fun captureStatsReadLease(): RuntimeStatsReadLease? = NativeStatsLeaseReader().capture()

    private inner class NativeStatsLeaseReader {
        fun capture(): RuntimeStatsReadLease? {
            val owner = withRunningOwner { current, epoch -> current to epoch } ?: return null
            return RuntimeStatsReadLease {
                if (!matches(owner)) return@RuntimeStatsReadLease null
                val raw = try {
                    native.stats(owner.first.handle)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@RuntimeStatsReadLease null
                }
                raw.takeIf { matches(owner) }
            }
        }

        private fun matches(owner: Pair<ActiveFoxCoreSession, Long>): Boolean =
            withRunningOwner { current, epoch ->
                current.handle == owner.first.handle &&
                    current.sessionIdentity === owner.first.sessionIdentity && epoch == owner.second
            } == true

        private fun <T> withRunningOwner(read: (ActiveFoxCoreSession, Long) -> T): T? {
            // Preserve transition -> publication lock order without waiting for native work.
            if (!transitionMutex.tryLock()) return null
            return try {
                synchronized(stateLock) {
                    if (state != RuntimeState.RUNNING || pendingTransition != null || generation <= 0L) {
                        return@synchronized null
                    }
                    if (cleanupDraining || handoverQuiesced) {
                        return@synchronized null
                    }
                    val current = active ?: return@synchronized null
                    read(current, generation)
                }
            } finally {
                transitionMutex.unlock()
            }
        }
    }

    override fun runtimeStatsJson(): String? =
        active?.let { current ->
            runCatching { native.stats(current.handle) }.getOrNull()
        }

    override fun runtimeTrafficMapJson(): String? =
        active?.let { current ->
            runCatching { native.trafficMap(current.handle) }.getOrNull()
        }

    override fun drainRuntimeTrafficEventsJson(max: Int): String? =
        active?.let { current ->
            runCatching {
                native.drainTrafficEvents(current.handle, max.coerceIn(1, MAX_TRAFFIC_EVENT_BATCH))
            }.getOrNull()
        }

    override fun drainRuntimeAuditEventsJson(max: Int): String? =
        active?.let { current ->
            runCatching { native.drainEvents(current.handle, max.coerceIn(1, MAX_EVENT_BATCH)) }
                .getOrNull()
        }

    override fun drainRuntimeAuditEventsJson(max: Int, expectedNativeGeneration: Long): String? {
        val handle = synchronized(stateLock) {
            when {
                expectedNativeGeneration <= 0L || generation != expectedNativeGeneration -> null
                state != RuntimeState.RUNNING || pendingTransition != null -> null
                handoverQuiesced || cleanupDraining -> null
                else -> active?.handle
            }
        } ?: return null
        return try {
            native.drainEvents(handle, max.coerceIn(1, MAX_EVENT_BATCH))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun installDnsRuleSet(
        name: String,
        manifest: ByteArray,
        signature: ByteArray,
        artifact: ByteArray,
    ): RuntimeDnsRuleSetInstallOutcome =
        captureDnsRuleSetInstallLease()?.install(name, manifest, signature, artifact)
            ?: RuntimeDnsRuleSetInstallOutcome.Deferred

    override suspend fun captureDnsRuleSetInstallLease(
        isOwnerCurrent: () -> Boolean,
    ): RuntimeDnsRuleSetInstallLease? {
        currentCoroutineContext().ensureActive()
        if (!isOwnerCurrent()) return null
        val captured = transitionMutex.withLock {
            active?.takeIf {
                state == RuntimeState.RUNNING && pendingTransition == null && !cleanupDraining && !handoverQuiesced && !forceStopPoison.processPoisoned
            }?.let { current ->
                CapturedDnsRuleSetOwner(DnsRuleSetInstallTarget(current.handle, generation), current.sessionIdentity, current.host)
            }
        } ?: return null
        if (!isOwnerCurrent()) return null
        return DnsRuleSetOwnerLease(captured, isOwnerCurrent)
    }

    private val dnsOwnerStable: Boolean get() = !cleanupDraining && !handoverQuiesced && !forceStopPoison.processPoisoned

    private data class CapturedDnsRuleSetOwner(
        val target: DnsRuleSetInstallTarget,
        val sessionIdentity: Any,
        val host: RuntimeServiceHost,
    )

    private inner class DnsRuleSetOwnerLease(
        private val captured: CapturedDnsRuleSetOwner,
        private val ownerCurrent: () -> Boolean,
    ) : RuntimeDnsRuleSetInstallLease {
        override fun isCurrent(): Boolean {
            if (!ownerCurrent() || !captured.host.isDnsRuntimeOwnerCurrent()) return false
            val current = synchronized(stateLock) {
                !cleanupDraining && !handoverQuiesced && !forceStopPoison.processPoisoned &&
                    active.forDnsRuleSetCommit(captured.target, generation, state, pendingTransition != null)
                        ?.sessionIdentity === captured.sessionIdentity
            }
            return current && ownerCurrent() && captured.host.isDnsRuntimeOwnerCurrent()
        }

        override suspend fun install(
            name: String,
            manifest: ByteArray,
            signature: ByteArray,
            artifact: ByteArray,
        ): RuntimeDnsRuleSetInstallOutcome {
            currentCoroutineContext().ensureActive()
            if (!isCurrent()) return RuntimeDnsRuleSetInstallOutcome.Superseded
            val manifestBytes = manifest.copyOf()
            val signatureBytes = signature.copyOf()
            val artifactBytes = artifact.copyOf()
            return withContext(Dispatchers.IO) {
                if (!isCurrent()) return@withContext RuntimeDnsRuleSetInstallOutcome.Superseded
                installDnsRuleSetGenerationSafe(
                    target = captured.target,
                    install = { handle ->
                        native.installDnsRuleSet(
                            handle,
                            name,
                            manifestBytes,
                            signatureBytes,
                            artifactBytes
                        )
                    },
                    commit = { installedTarget, revision ->
                        if (!ownerCurrent() || !captured.host.isDnsRuntimeOwnerCurrent()) {
                            false
                        } else {
                            transitionMutex.withLock {
                                synchronized(stateLock) {
                                    val current = active.forDnsRuleSetCommit(
                                        installedTarget,
                                        generation,
                                        state,
                                        pendingTransition != null
                                    )
                                    if (current == null || current.sessionIdentity !== captured.sessionIdentity || !dnsOwnerStable) {
                                        false
                                    } else {
                                        active = current.copy(policyRevision = revision)
                                        true
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
    }

    private suspend fun announceVerifiedDnsBootstrap(translated: FoxCoreSessionConfig, host: RuntimeServiceHost) {
        val bootstrap = translated.dnsRuleSetBootstrap ?: return
        try {
            val owner = captureDnsRuleSetInstallLease(host::isDnsRuntimeOwnerCurrent)
            if (owner != null) host.onDnsBootstrapVerified(bootstrap, owner::isCurrent)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            diagnosticsLogger.recordFailure("dns", "DNS bootstrap promotion pending")
        }
    }

    private fun publish(
        next: ActiveFoxCoreSession,
        ownerGeneration: Long,
    ) {
        publishState(next, ownerGeneration)
        recordPublished(next)
    }

    /** State-only half used by the generation guard's atomic check-and-commit section. */
    private fun publishState(
        next: ActiveFoxCoreSession,
        ownerGeneration: Long,
    ) {
        synchronized(stateLock) {
            generation += 1L
            // A policy completion must retain handoff metadata published after preparation.
            active = active?.takeIf { it.sessionIdentity === next.sessionIdentity }
                ?.let { next.copy(networkHandle = it.networkHandle) } ?: next
            activeTransitionGeneration = ownerGeneration
            shareRuntime.attach(next.handle)
            state = RuntimeState.RUNNING
            lastStopReason = null
        }
    }

    private fun recordPublished(next: ActiveFoxCoreSession) {
        diagnosticsLogger.recordStructured(
            "foxcore",
            "native runtime active",
            "generation=$generation",
            "policy_revision=${next.policyRevision}",
        )
        nativeEngine.recordUnavailableOutbounds(next.handle)
    }

    private suspend fun discardSupersededNativeStart(
        next: ActiveFoxCoreSession,
        ownerGeneration: Long,
    ): Result<Unit> {
        cleanupDraining = true
        val discarded = nativeStartOwnership.discardLateSession(
            session = next,
            releaseNative = { handle ->
                val alreadyPoisoned = transitionMutex.withLock { forceStopPoison.processPoisoned }
                if (alreadyPoisoned) {
                    false
                } else {
                    val outcome = nativeEngine.forceKill(handle)
                    transitionMutex.withLock {
                        forceStopPoison.remember(outcome, next.host)
                    }.handleReleased
                }
            },
        )
        transitionMutex.withLock {
            val pendingGeneration = pendingTransition?.generation
            if (pendingGeneration == ownerGeneration) {
                pendingTransition = null
            }
            cleanupDraining = false

            if (active == null && pendingTransition == null) {
                synchronized(stateLock) {
                    state =
                        if (discarded.nativeReleased && discarded.tunClosed) {
                            RuntimeState.IDLE
                        } else {
                            RuntimeState.ERROR
                        }
                    lastStopReason = "superseded_start"
                }
            }
        }
        return forceStopPoison.poisonedOutcome
            ?.let { outcome -> nativeForceStopPoisonedFailure(outcome, "late_start_discard") }
            ?: foxCoreFailure(FoxCoreRuntimeFailure.NATIVE_START_FAILED)
    }

    private fun rejectSupersededNativeStart(stage: String): Result<Unit> =
        nativeStartOwnership.rejectBeforeNative(stage) {
            synchronized(stateLock) {
                state = RuntimeState.IDLE
                lastStopReason = "superseded_start"
            }
        }

    override fun syncLanProxy(
        request: LanProxyRequest?,
        blocked: LanProxyUnavailableReason?,
    ): LanProxyStatusSnapshot =
        lanProxy.sync(
            handle = active?.handle,
            request = request,
            blocked = blocked,
        )

    override fun lanProxyStatus(): LanProxyStatusSnapshot = lanProxy.status()

    override fun syncLocalProxy(request: LocalProxyRequest?): LocalProxyStatusSnapshot =
        localProxy.sync(handle = active?.handle, request = request)

    override fun localProxyStatus(): LocalProxyStatusSnapshot = localProxy.status()

    override suspend fun acquireI2pdEgressProxy(
        upstream: LocalProxyUpstream,
        isOwnerCurrent: () -> Boolean,
    ): I2pdEgressLease? = withContext(Dispatchers.IO) {
        transitionMutex.withLock {
            val current = active ?: return@withLock null
            if (!isOwnerCurrent() || pendingTransition != null || !i2pdEgressOwnerCurrent(current)) return@withLock null
            i2pdEgressProxy.acquire(current.handle, current.sessionIdentity, upstream) {
                i2pdEgressOwnerCurrent(current)
            }?.takeIf { isOwnerCurrent() }
        }
    }

    private fun i2pdEgressOwnerCurrent(owner: ActiveFoxCoreSession): Boolean =
        state == RuntimeState.RUNNING && !cleanupDraining && !handoverQuiesced &&
            active?.sessionIdentity === owner.sessionIdentity && owner.tun.fileDescriptor.valid()

    override suspend fun releaseI2pdEgressProxy(expected: I2pdEgressLease) = withContext(Dispatchers.IO) {
        transitionMutex.withLock { i2pdEgressProxy.release(active?.handle, expected) }
    }

    override fun syncTorProbeProxy(owner: TorProbeProxyOwner?): Result<TorProbeProxyLease?> =
        torProbeProxy.sync(handle = active?.handle, requestedOwner = owner)

    override fun torProbeProxyLease(): TorProbeProxyLease? = torProbeProxy.currentLease()

    override fun torProbeProxyIssue(): TorProbeProxyIssue? = torProbeProxy.currentIssue()

    override fun releaseTorProbeProxy(owner: TorProbeProxyOwner): Result<Boolean> =
        torProbeProxy.release(handle = active?.handle, expectedOwner = owner)

    override fun revokeFlows(target: RevokeTarget): RevokeOutcome {
        val handle = active?.handle ?: return RevokeOutcome.NotRunning
        val outcome = revokeOutcomeForCode(native.revokeFlows(handle, target.toTargetJson()))
        diagnosticsLogger.recordStructured(
            "foxcore",
            "live flows revoked",
            "target=${target::class.simpleName?.lowercase().orEmpty()}",
            "outcome=$outcome",
        )
        return outcome
    }

    private fun applyTeardownSettlement(
        nativeReleased: Boolean,
        tunClosed: Boolean,
        reason: String,
    ) {
        when (settleTeardown(nativeReleased = nativeReleased, masterTunClosed = tunClosed)) {
            TeardownSettlement.NOT_RELEASED -> state = RuntimeState.ERROR
            TeardownSettlement.RELEASED -> clearActive(reason)
            TeardownSettlement.RELEASED_WITH_TUN_OPEN -> {
                clearActive(reason)
                state = RuntimeState.ERROR
            }
        }
    }

    private fun clearActive(reason: String) {
        synchronized(stateLock) {
            active = null
            heldPolicyUpdate = null
            activeTransitionGeneration = null
            handoverQuiesced = false
            shareRuntime.detach()
            generation += 1L
            state = RuntimeState.IDLE
            lastStopReason = safeReason(reason)
        }

        lanProxy.onSessionGone()
        localProxy.sync(handle = null, request = null)
        torProbeProxy.sync(handle = null, requestedOwner = null)
        i2pdEgressProxy.reset()
    }

    private fun failStart(failure: FoxCoreRuntimeFailure): Result<Unit> {
        state = RuntimeState.ERROR
        return foxCoreFailure(failure)
    }

    private fun restoreRunningFailure(failure: FoxCoreRuntimeFailure): Result<Unit> {
        if (active != null) {
            state = RuntimeState.RUNNING
        } else {
            state = RuntimeState.ERROR
        }
        return foxCoreFailure(failure)
    }

    private data class PreparedNativeReload(
        val current: ActiveFoxCoreSession,
        val translated: FoxCoreSessionConfig,
        val nextFingerprint: String,
    )

    private sealed interface PendingNativeTransition {
        val generation: Long

        data class Start(
            override val generation: Long,
            val tun: ParcelFileDescriptor? = null,
        ) : PendingNativeTransition

        data class Reload(
            override val generation: Long,
            val session: ActiveFoxCoreSession,
        ) : PendingNativeTransition

        data class PolicyGate(override val generation: Long) : PendingNativeTransition
    }

    private companion object {
        const val MAX_EVENT_BATCH = 512
        const val MAX_TRAFFIC_EVENT_BATCH = 4_096

        val REPLACEMENT_STOP_POLICY =
            RuntimeStopPolicy(
                closeTunFdImmediately = false,
                closeServiceTimeoutMs = 1_500L,
                closeServerTimeoutMs = 1_500L,
                totalGracefulTimeoutMs = 3_000L,
                forceKillAfterTimeout = true,
            )
    }
}

private sealed interface NativeTransitionPreparation<out Value> {
    data class Ready<Value>(val value: Value) : NativeTransitionPreparation<Value>

    data class Failed(val failure: Result<Unit>) : NativeTransitionPreparation<Nothing>
}

internal data class DnsRuleSetInstallTarget(
    val handle: Long,
    val generation: Long,
)

private fun ActiveFoxCoreSession?.forDnsRuleSetCommit(
    target: DnsRuleSetInstallTarget,
    currentGeneration: Long,
    currentState: RuntimeState,
    transitionPending: Boolean,
): ActiveFoxCoreSession? {
    val current = this ?: return null
    if (current.handle != target.handle) return null
    if (currentGeneration != target.generation) return null
    if (currentState != RuntimeState.RUNNING) return null
    if (transitionPending) return null
    return current
}

internal suspend fun installDnsRuleSetGenerationSafe(
    target: DnsRuleSetInstallTarget?,
    install: (handle: Long) -> Long,
    commit: suspend (target: DnsRuleSetInstallTarget, revision: Long) -> Boolean,
): RuntimeDnsRuleSetInstallOutcome {
    target ?: return RuntimeDnsRuleSetInstallOutcome.Deferred
    val revision =
        try {
            install(target.handle)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
            ?.takeIf { value -> value > 0L }
            ?: return RuntimeDnsRuleSetInstallOutcome.Rejected
    return if (commit(target, revision)) {
        RuntimeDnsRuleSetInstallOutcome.Installed(revision)
    } else {
        RuntimeDnsRuleSetInstallOutcome.Superseded
    }
}

private sealed interface NativeReloadOutcome {
    data class PolicyApplied(
        val translated: FoxCoreSessionConfig,
        val revision: Long,
    ) : NativeReloadOutcome

    data class Replaced(val session: ActiveFoxCoreSession) : NativeReloadOutcome

    data class RestoredFailure(
        val restored: ActiveFoxCoreSession?,
        val failure: FoxCoreRuntimeFailure,
    ) : NativeReloadOutcome

    data object PolicyCallFailed : NativeReloadOutcome
    data class PolicyRefused(val code: Long) : NativeReloadOutcome
    data object StopFailed : NativeReloadOutcome
    data object Superseded : NativeReloadOutcome

    fun startedSessionOrNull(): ActiveFoxCoreSession? =
        when (this) {
            is Replaced -> session
            is RestoredFailure -> restored
            else -> null
        }
}

private fun PolicyReloadOutcome.toNativeReloadOutcome(
    translated: FoxCoreSessionConfig,
): NativeReloadOutcome =
    when (this) {
        is PolicyReloadOutcome.Applied -> NativeReloadOutcome.PolicyApplied(translated, revision)
        PolicyReloadOutcome.CallFailed -> NativeReloadOutcome.PolicyCallFailed
        is PolicyReloadOutcome.Refused -> NativeReloadOutcome.PolicyRefused(code)
    }

private const val MAX_REASON_LENGTH = 96
private val unsafeStopReasonCharacter = Regex("[^a-z0-9_-]")

private fun safeReason(reason: String): String =
    reason
        .lowercase()
        .replace(unsafeStopReasonCharacter, "_")
        .take(MAX_REASON_LENGTH)
        .ifBlank { "unspecified" }

private fun elapsedMillis(startedAtNanos: Long): Long =
    (System.nanoTime() - startedAtNanos).coerceAtLeast(0L) / 1_000_000L
