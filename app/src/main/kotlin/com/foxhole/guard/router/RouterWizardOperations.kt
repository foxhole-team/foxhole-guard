package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal class RouterWizardOperations(private val mutableState: MutableStateFlow<RouterWizardState>, private val pinClock: () -> Long) {
    private val mutex = Mutex()
    private val generation = AtomicLong()
    private val licenseGeneration = AtomicLong()
    private val progressGeneration = AtomicLong()
    private var operationOwner = -1L
    private val activeOperation = AtomicReference<Job?>()
    var recovery: RouterWizardState? = null

    fun currentGeneration(): Long = generation.get()
    fun nextLicenseGeneration(): Long = licenseGeneration.incrementAndGet()
    fun currentLicenseGeneration(): Long = licenseGeneration.get()
    fun cancel() {
        generation.incrementAndGet()
        licenseGeneration.incrementAndGet()
        progressGeneration.incrementAndGet()
        activeOperation.getAndSet(null)?.cancel()
    }

    suspend fun operation(block: suspend () -> Unit) = mutex.withLock {
        val owner = generation.get()
        operationOwner = owner
        progressGeneration.incrementAndGet()
        recovery = null
        val job = currentCoroutineContext()[Job]
        activeOperation.set(job)
        val start = mutableState.value.copy(autoUpdateFailure = null)
        mutableState.value = start.copy(busy = true, error = null)
        fun recover(transform: (RouterWizardState) -> RouterWizardState) {
            if (owner == generation.get()) mutableState.value = transform(recovery ?: start)
        }
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Failure) {
            recover { it.copy(error = failure.kind) }
        } catch (failure: IOException) {
            recover { it.afterSetupFailure(failure, pinClock) }
        } catch (_: IllegalArgumentException) {
            recover { it.copy(error = RouterWizardError.UNSUPPORTED) }
        } catch (_: IllegalStateException) {
            recover { it.copy(error = RouterWizardError.UNAVAILABLE) }
        } finally {
            activeOperation.compareAndSet(job, null)
            if (owner == generation.get()) mutableState.value = mutableState.value.copy(busy = false, installProgress = null)
        }
    }

    suspend fun progressReporter(): (RouterInstallProgress) -> Unit {
        val token = generation.get()
        val epoch = progressGeneration.get()
        val job = currentCoroutineContext()[Job]
        return { progress ->
            mutableState.update { current ->
                if (progressActive(token, epoch, job)) current.copy(installProgress = progress) else current
            }
        }
    }

    private fun progressActive(token: Long, epoch: Long, job: Job?): Boolean {
        if (token != generation.get() || epoch != progressGeneration.get()) return false
        if (job == null || job !== activeOperation.get()) return false
        return job.isActive
    }

    suspend fun ensureOwner() {
        currentCoroutineContext().ensureActive()
        if (operationOwner != generation.get()) throw CancellationException("router_wizard_closed")
    }

    fun publish(value: RouterWizardState) {
        if (operationOwner != generation.get()) throw CancellationException("router_wizard_closed")
        mutableState.value = value
    }

    fun fail(kind: RouterWizardError): Nothing = throw Failure(kind)
    class Failure(val kind: RouterWizardError) : IOException()

    suspend fun awaitInitialManagementReady(client: RouterPanelApi) {
        // Enrollment restarts RPCD; probe readiness before sending the one-time PIN.
        val ready = kotlinx.coroutines.withTimeoutOrNull(5000) {
            var available = false
            while (!available) {
                ensureOwner()
                try {
                    client.packageStatus()
                    ensureOwner()
                    available = true
                } catch (failure: RouterApiFailure) {
                    if (failure.kind != RouterApiError.UNAVAILABLE || failure.httpStatus != 503) throw failure
                    kotlinx.coroutines.delay(100)
                }
            }
            true
        }
        if (ready != true) throw RouterApiFailure(RouterApiError.UNAVAILABLE, 503)
    }
}
