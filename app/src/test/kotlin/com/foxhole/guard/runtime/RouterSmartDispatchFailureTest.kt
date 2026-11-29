package com.foxhole.guard.runtime

import com.foxhole.core.model.ProtocolHint
import com.foxhole.core.model.Settings
import com.foxhole.core.model.VpnSession
import com.foxhole.guard.router.RouterConnectedProfile
import com.foxhole.guard.router.RouterSmartPause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterSmartDispatchFailureTest {
    private val token = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    private val start = RouterOwnedResume(token, 7, null, 5, 2)
    private fun reservation(): RouterSmartGuardState {
        val pause = RouterSmartPause(RouterConnectedProfile("7", "hash", "generation", 41), "pair", token)
        val stop = RouterOwnedDisconnect(7, null, 3, 41, 4, 29, "192.168.1.1", 443, 30, 2, token)
        val session = VpnSession(
            7,
            "Home",
            ProtocolHint.HYSTERIA2,
            null,
            "{}",
            "session",
            runtimeConfigFingerprint = 17
        )
        return RouterSmartGuardState(pause, stop, Settings(), session, "material", 1).also { it.queued = start }
    }

    @Test fun systemOrPreTunRejectionKeepsOnlyTheReservedGeneration() {
        val state = reservation()
        assertEquals(5L, state.ownedGeneration)
        assertTrue(state.rejectBeforeTun(start, 5))
        assertEquals(5L, state.ownedGeneration)
        assertEquals(5L, state.retryGeneration)
        assertNull(state.queued)
        assertNull(state.establishIfQueued(start) { error("a rejected service attempted to establish") })
        assertFalse(state.rejectBeforeTun(start, 6))
        assertNotEquals(6L, state.ownedGeneration)
    }

    @Test fun aForeignTokenNewerStopOrEstablishedTunNeverCreatesARetry() {
        val state = reservation()
        assertFalse(state.rejectBeforeTun(start.copy(token = "other"), 5))
        assertFalse(state.rejectBeforeTun(start, 6))
        assertNull(state.retryGeneration)
        assertEquals("tun", state.establishIfQueued(start) { "tun" })
        assertNull(state.establishIfQueued(start) { error("duplicate TUN") })
        assertFalse(state.rejectBeforeTun(start, 5))
        assertNull(state.retryGeneration)
    }
}
