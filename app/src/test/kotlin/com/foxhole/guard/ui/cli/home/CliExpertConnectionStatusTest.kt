package com.foxhole.guard.ui.cli.home

import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.I2pNetworkPhase
import com.foxhole.core.model.I2pPhaseSnapshot
import com.foxhole.core.model.LOCAL_GUARD_PROFILE_ID
import com.foxhole.core.model.TOR_ONLY_PROFILE_ID
import com.foxhole.core.model.TorNetworkPhase
import com.foxhole.core.model.TorPhaseSnapshot
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeRouteUiState
import com.foxhole.guard.ui.HomeTorOperationKind
import com.foxhole.guard.ui.HomeTorOperationUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CliExpertConnectionStatusTest {
    private val ready = HomeRouteUiState(profilesLoaded = true, settingsHydrated = true)
    private val live = ConnectionSnapshot(state = ConnectionState.CONNECTED, profileId = 42L)
    private val i2p = ready.settings.copy(i2p = ready.settings.i2p.copy(enabled = true, engaged = true))

    @Test fun reportsOnlyRunningNetworksInStableOrder() {
        fun networks(home: HomeRouteUiState) = cliExpertConnectionStatus(home).networks
        assertEquals(listOf("VPN"), networks(ready.copy(connection = live, settings = i2p)))
        assertEquals(listOf("TOR"), networks(ready.copy(torPhase = TorPhaseSnapshot(TorNetworkPhase.CONNECTED))))
        assertEquals(listOf("TOR"), networks(ready.copy(connection = live.copy(profileId = TOR_ONLY_PROFILE_ID))))
        assertEquals(
            listOf("I2P"),
            networks(ready.copy(settings = i2p, i2pPhase = I2pPhaseSnapshot(I2pNetworkPhase.CONNECTED)))
        )
        assertEquals(
            listOf("VPN", "TOR", "I2P"),
            networks(
                ready.copy(
                    connection = live.copy(torActive = true),
                    settings = i2p,
                    i2pPhase = I2pPhaseSnapshot(I2pNetworkPhase.CONNECTED)
                )
            )
        )
        assertEquals(
            listOf("VPN"),
            networks(
                ready.copy(
                    connection = live.copy(torActive = true),
                    torPhase = TorPhaseSnapshot(TorNetworkPhase.BUILDING_CIRCUITS)
                )
            )
        )
    }

    @Test fun offlineEngagedI2pReportsStartupOnlyDuringARealCarrierTransition() {
        val previous = ready.copy(settings = i2p.copy(i2p = i2p.i2p.copy(allowOutsideTunnel = false)))
        for (carrier in listOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING)) {
            assertTrue(i2pConnecting(previous.copy(connection = live.copy(state = carrier))))
        }
        assertTrue(i2pConnecting(previous.copy(connection = live.copy(inPlaceRuntimeReload = true))))
        assertFalse(i2pConnecting(previous.copy(connection = live)))
        assertFalse(i2pConnecting(previous))

        val childStillStopping = I2pPhaseSnapshot(I2pNetworkPhase.BUILDING_TUNNELS)
        assertFalse(i2pConnecting(previous.copy(i2pPhase = childStillStopping)))
        for (carrier in listOf(ConnectionState.DISCONNECTING, ConnectionState.ERROR)) {
            val stopped = previous.copy(
                connection = live.copy(state = carrier, inPlaceRuntimeReload = true),
                i2pPhase = childStillStopping
            )
            assertFalse(i2pConnecting(stopped))
            assertEquals(I2pNetworkPhase.OFFLINE, visibleI2pPhase(stopped))
        }
        val error = previous.copy(connection = live.copy(state = ConnectionState.ERROR))
        assertEquals(R.string.notification_status_error, cliExpertConnectionStatus(error).label)
        assertTrue(error.settings.i2p.engaged)
    }

    @Test fun localGuardOfflineAndStaleOrStartingTransportsNeverBecomeConnected() {
        assertEquals(
            R.string.guard_expert_disconnected,
            cliExpertConnectionStatus(ready.copy(connection = live.copy(profileId = LOCAL_GUARD_PROFILE_ID))).label
        )
        assertEquals(R.string.guard_expert_disconnected, cliExpertConnectionStatus(ready.copy(settings = i2p)).label)
        assertTrue(
            cliExpertConnectionStatus(
                ready.copy(settings = i2p, i2pPhase = I2pPhaseSnapshot(I2pNetworkPhase.BUILDING_TUNNELS))
            ).pending
        )
        assertEquals(
            R.string.status_reconnecting,
            cliExpertConnectionStatus(ready.copy(connection = live, reconnectInProgress = true)).label
        )
        assertEquals(
            R.string.status_reconnecting,
            cliExpertConnectionStatus(
                ready.copy(
                    torPhase = TorPhaseSnapshot(TorNetworkPhase.CONNECTED),
                    torOperation = HomeTorOperationUiState(HomeTorOperationKind.CHANGING_LOCATION)
                )
            ).label
        )
        assertEquals(
            R.string.notification_status_error,
            cliExpertConnectionStatus(
                ready.copy(
                    connection = live.copy(state = ConnectionState.ERROR),
                    torPhase = TorPhaseSnapshot(TorNetworkPhase.CONNECTED)
                )
            ).label
        )
        assertEquals(R.string.cli_common_loading_data, cliExpertConnectionStatus(HomeRouteUiState()).label)
    }
}
