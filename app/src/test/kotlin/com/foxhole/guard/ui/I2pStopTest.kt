package com.foxhole.guard.ui

import com.foxhole.core.runtime.RuntimePolicyUpdateException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class I2pStopTest {
    @Test fun explicitTunnelStopRetiresOwnerBeforeSavingOff() = runBlocking {
        val events = mutableListOf<String>()
        assertTrue(commitI2pStop(true, { events += "disconnect" }, { events += "save" }, { events += "child" }))
        assertEquals(listOf("disconnect", "save", "child"), events)
    }

    @Test fun separateStopKeepsCompatibleVpnConnected() = runBlocking {
        val events = mutableListOf<String>()
        assertTrue(
            commitI2pStop(false, { error("unrequested disconnect") }, { events += "save" }, { events += "child" })
        )
        assertEquals(listOf("save", "child"), events)
    }

    @Test fun unsupportedLiveChangeLeavesOwnerAndChildUntilConfirmed() = runBlocking {
        assertFalse(
            commitI2pStop(false, { error("unconfirmed disconnect") }, {
                throw RuntimePolicyUpdateException(RuntimePolicyUpdateException.Reason.UNSUPPORTED)
            }, { error("old endpoint still owned") })
        )
    }
}
