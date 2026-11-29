package com.foxhole.guard.runtime

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

internal data class I2pdReadinessOwner(
    val runtimeGeneration: Long,
    val endpointGeneration: Long,
    val vpnNetworkHandle: Long,
)

internal class OwnedI2pdReadinessProbe(private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private data class Active(val owner: I2pdReadinessOwner, val job: Job)
    private val active = AtomicReference<Active?>(null)
    private val publicationLock = Any()

    private fun Active.blocksReplacement(candidate: I2pdReadinessOwner): Boolean =
        owner == candidate || owner.runtimeGeneration > candidate.runtimeGeneration

    fun start(scope: CoroutineScope, owner: I2pdReadinessOwner, ownsCarrier: () -> Boolean, watch: suspend () -> Unit) {
        val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) { watch() }
        val next = Active(owner, job)
        while (true) {
            val previous = active.get()
            if (!ownsCarrier() || previous?.blocksReplacement(owner) == true) {
                job.cancel()
                return
            }
            if (!active.compareAndSet(previous, next)) continue
            previous?.job?.cancel()
            job.invokeOnCompletion { active.compareAndSet(next, null) }
            job.start()
            return
        }
    }

    fun publishIfOwned(owner: I2pdReadinessOwner, ownsCarrier: () -> Boolean, publish: () -> Boolean): Boolean =
        synchronized(publicationLock) {
            active.get()?.owner == owner && ownsCarrier() && publish()
        }

    fun transition(begin: () -> Long, invalidateCarrier: () -> Unit): Long =
        synchronized(publicationLock) {
            val generation = begin()
            cancelBefore(generation)
            invalidateCarrier()
            generation
        }

    private fun cancelBefore(runtimeGeneration: Long) {
        while (true) {
            val previous = active.get() ?: return
            if (previous.owner.runtimeGeneration >= runtimeGeneration) return
            if (active.compareAndSet(previous, null)) {
                previous.job.cancel()
                return
            }
        }
    }
}

internal suspend fun watchI2pdReadiness(
    clock: () -> Long,
    owned: () -> Boolean,
    alreadyDelayed: Boolean = false,
    onDelayed: () -> Unit,
    probe: suspend (Long) -> Boolean?,
    confirm: () -> Boolean,
) {
    val deadline = clock() + I2PD_COLD_READY_TOTAL_BUDGET_MS
    var delayed = alreadyDelayed
    while (owned()) {
        currentCoroutineContext().ensureActive()
        val remaining = deadline - clock()
        if (!delayed && remaining <= 0) {
            delayed = true
            onDelayed()
        }
        val timeout = if (delayed) {
            delay(I2PD_DELAYED_RECHECK_INTERVAL_MS)
            if (!owned()) return
            I2PD_DELAYED_ATTEMPT_TIMEOUT_MS
        } else {
            remaining.coerceAtMost(I2PD_READY_ATTEMPT_TIMEOUT_MS)
        }
        val ready = probe(timeout) ?: return
        currentCoroutineContext().ensureActive()
        if (ready && owned() && confirm()) return
        if (!delayed) delay(I2PD_READY_MIN_RECHECK_MS)
    }
}

internal const val I2PD_READY_ATTEMPT_TIMEOUT_MS = 60_000L
internal const val I2PD_COLD_READY_TOTAL_BUDGET_MS = 420_000L
internal const val I2PD_DELAYED_RECHECK_INTERVAL_MS = 15_000L
internal const val I2PD_DELAYED_ATTEMPT_TIMEOUT_MS = 3_000L
private const val I2PD_READY_MIN_RECHECK_MS = 250L
