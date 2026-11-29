package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal class RouterControlJobs(
    private val runChecked: suspend (Long, suspend () -> Unit) -> Unit,
    private val busyChanged: (Boolean) -> Unit,
) {
    private val mutex = Mutex()
    private val generation = AtomicLong()
    private val active = AtomicReference<Job?>()
    var owner = -1L
        private set

    fun generation(): Long = generation.get()
    fun heldBy(job: Job?): Boolean = job === active.get()
    fun cancel() {
        generation.incrementAndGet()
        active.getAndSet(
            null
        )?.cancel()
    }

    suspend fun operation(indicateBusy: Boolean = true, block: suspend () -> Unit) = supervisorScope {
        val epoch = generation.get()
        val child = async(start = CoroutineStart.UNDISPATCHED) { runOperation(epoch, indicateBusy, block) }
        try { child.await() } catch (cancelled: CancellationException) {
            if (!currentCoroutineContext().isActive || epoch == generation.get()) throw cancelled
        }
    }

    private suspend fun runOperation(epoch: Long, indicateBusy: Boolean, block: suspend () -> Unit) = mutex.withLock {
        currentCoroutineContext().ensureActive()
        if (epoch != generation.get()) throw CancellationException("router_control_closed")
        owner = epoch
        val ticket = owner
        val job = currentCoroutineContext()[Job]
        active.set(job)
        if (indicateBusy) busyChanged(true)
        try { runChecked(ticket, block) } finally {
            active.compareAndSet(job, null)
            if (indicateBusy && ticket == generation.get()) busyChanged(false)
        }
    }

    suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        if (owner != generation.get()) {
            throw CancellationException(
                "router_control_closed"
            )
        }
    }
}
