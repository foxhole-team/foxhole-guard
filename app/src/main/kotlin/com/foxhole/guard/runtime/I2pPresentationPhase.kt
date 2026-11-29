package com.foxhole.guard.runtime

import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.I2pNetworkPhase

// A stored engagement is an intent. An offline child is starting only during a real carrier transition.
internal fun i2pPresentationPhase(
    child: I2pNetworkPhase,
    carrier: ConnectionState,
    outsideTunnelAllowed: Boolean,
    inPlaceRuntimeReload: Boolean = false,
): I2pNetworkPhase = when {
    carrier == ConnectionState.ERROR || carrier == ConnectionState.DISCONNECTING -> I2pNetworkPhase.OFFLINE
    carrier == ConnectionState.IDLE && !outsideTunnelAllowed -> I2pNetworkPhase.OFFLINE
    child != I2pNetworkPhase.OFFLINE -> child
    carrier == ConnectionState.CONNECTING || carrier == ConnectionState.RECONNECTING -> I2pNetworkPhase.STARTING
    carrier == ConnectionState.CONNECTED && inPlaceRuntimeReload -> I2pNetworkPhase.STARTING
    else -> I2pNetworkPhase.OFFLINE
}
