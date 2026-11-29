package com.foxhole.core.runtime

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.TimeUnit

internal suspend fun runRuntimeProbeProcess(
    command: List<String>,
    timeoutMs: Long,
    failureLabel: String,
    onWaitFinished: () -> Unit,
): String {
    val coroutine = currentCoroutineContext()
    val deadline = RuntimeLaunchDeadline(timeoutMs.coerceAtLeast(1L))
    var spawned: Process? = null
    val result = try {
        val process = startRuntimeProcess(
            ProcessBuilder(command).redirectErrorStream(true),
            RuntimeProcessLaunchControl(
                deadline = deadline,
                checkActive = { coroutine.ensureActive() },
                authorizeExec = { acknowledge ->
                    coroutine.ensureActive()
                    acknowledge()
                },
                onSpawn = { spawned = it },
            ),
        )
        val finished = if (process is OwnedLegacyProcess) {
            process.waitForCompat(deadline.remainingNanos(), TimeUnit.NANOSECONDS, 24)
        } else {
            process.waitForCompat(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        }
        onWaitFinished()
        if (!finished) {
            process.destroyForciblyCompat()
            error("$failureLabel timed out")
        }
        if (process is OwnedLegacyProcess) coroutine.ensureActive()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (process.exitValue() != 0) error("$failureLabel failed")
        output
    } catch (failure: Throwable) {
        val cleanup = finishRuntimeProbe(spawned)
        if (cleanup != null && cleanup !== failure) failure.addSuppressed(cleanup)
        throw failure
    }
    finishRuntimeProbe(spawned)?.let { throw it }
    return result
}

private fun finishRuntimeProbe(process: Process?): Throwable? {
    val owned = process as? OwnedLegacyProcess ?: return null
    return try {
        if (owned.isAliveCompat(24)) owned.forceOwned()
        if (owned.isAliveCompat(24)) LegacyProcessRecovery.retain(owned) else owned.closeStreams()
        null
    } catch (failure: Throwable) {
        LegacyProcessRecovery.retain(owned)
        failure
    }
}
