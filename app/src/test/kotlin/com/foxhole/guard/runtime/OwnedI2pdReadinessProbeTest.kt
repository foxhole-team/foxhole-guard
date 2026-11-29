package com.foxhole.guard.runtime

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OwnedI2pdReadinessProbeTest {
    @Test
    fun lateTunnelPairStillGetsVerifiedAfterTheColdBudget() = runTest {
        val attempts = mutableListOf<Pair<Long, Long>>()
        var delayedAt: Long? = null
        var verifiedAt: Long? = null
        watchI2pdReadiness(
            clock = { testScheduler.currentTime },
            owned = { true },
            onDelayed = { delayedAt = testScheduler.currentTime },
            probe = { timeoutMs ->
                attempts += testScheduler.currentTime to timeoutMs
                if (delayedAt != null) {
                    true
                } else {
                    delay(timeoutMs)
                    false
                }
            },
            confirm = {
                verifiedAt = testScheduler.currentTime
                true
            },
        )
        val late = requireNotNull(verifiedAt)
        assertTrue(requireNotNull(delayedAt) >= I2PD_COLD_READY_TOTAL_BUDGET_MS)
        assertTrue(late >= I2PD_COLD_READY_TOTAL_BUDGET_MS + I2PD_DELAYED_RECHECK_INTERVAL_MS)
        assertEquals(late to I2PD_DELAYED_ATTEMPT_TIMEOUT_MS, attempts.last())
        assertTrue(
            attempts.dropLast(1).all { (started, timeout) ->
                started + timeout <= I2PD_COLD_READY_TOTAL_BUDGET_MS
            }
        )
    }

    @Test
    fun aReadyChildWithoutTheBoundCarrierConfirmationIsProbedAgain() = runTest {
        var probes = 0
        var confirmations = 0
        watchI2pdReadiness(
            clock = { testScheduler.currentTime },
            owned = { true },
            onDelayed = { error("the second binding should confirm during cold start") },
            probe = {
                probes++
                true
            },
            confirm = { ++confirmations == 2 },
        )
        assertEquals(2, probes)
        assertEquals(2, confirmations)
    }

    @Test
    fun ownerLossDuringPeriodicBackoffDoesNotProbeOrConfirm() = runTest {
        var owned = true
        var attempts = 0
        val watch = launch {
            watchI2pdReadiness(
                clock = { testScheduler.currentTime },
                owned = { owned },
                alreadyDelayed = true,
                onDelayed = { error("the existing delay must not be republished") },
                probe = {
                    attempts++
                    true
                },
                confirm = { error("an unowned carrier cannot be confirmed") },
            )
        }
        runCurrent()
        owned = false
        advanceTimeBy(I2PD_DELAYED_RECHECK_INTERVAL_MS)
        runCurrent()
        assertTrue(watch.isCompleted)
        assertEquals(0, attempts)
    }

    @Test
    fun duplicateValidationDoesNotResetTheWatchAndTransitionsInvalidateTheOldOwner() = runTest {
        val slot = OwnedI2pdReadinessProbe(StandardTestDispatcher(testScheduler))
        val first = I2pdReadinessOwner(9L, 3L, 12L)
        val next = first.copy(runtimeGeneration = 10L)
        var starts = 0
        var invalidations = 0
        val watch: suspend () -> Unit = {
            starts++
            awaitCancellation()
        }
        slot.start(backgroundScope, first, { true }, watch)
        slot.start(backgroundScope, first, { true }, watch)
        runCurrent()
        assertEquals(1, starts)
        assertTrue(slot.publishIfOwned(first, { true }) { true })
        assertEquals(10L, slot.transition({ 10L }) { invalidations++ })
        assertEquals(1, invalidations)
        assertFalse(slot.publishIfOwned(first, { true }) { error("retired generation") })
        slot.start(backgroundScope, next, { true }, watch)
        runCurrent()
        assertEquals(2, starts)
        assertTrue(slot.publishIfOwned(next, { true }) { true })
    }
}
