package com.foxhole.guard.router

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

internal class RouterHardwareControls(
    private val operations: RouterConnectedOperations,
    private val connected: () -> Boolean,
    private val close: () -> Unit,
) {
    suspend fun sceneSample(id: String): JsonObject? {
        var sample: JsonObject? = null
        operations.owned(indicateBusy = false) {
            val value = state.value
            if (value.selectedRouterId != id || !value.controlsAvailable || !connected()) return@owned
            val (api, session) = requireConnection(allowUpdates = true)
            val response = try {
                withTimeoutOrNull(3000) { api.telemetry(session, currentOnly = true) }
            } catch (failure: RouterApiFailure) {
                if (failure.kind in setOf(
                        RouterApiError.UNSUPPORTED, RouterApiError.UNAVAILABLE,
                        RouterApiError.NETWORK, RouterApiError.INVALID_RESPONSE
                    )
                ) {
                    null
                } else {
                    throw failure
                }
            }
            checkOwner()
            if (state.value.selectedRouterId == id) sample = response?.withVpnDuration(value.snapshot)
        }
        return sample
    }

    suspend fun reboot(id: String, revision: Long) = operations.owned {
        if (state.value.selectedRouterId != id || state.value.snapshot?.revision != revision) conflictingRouterState()
        val (api, session) = requireConnection()
        if (!api.packageStatus().rebootSupported) unsupportedRouterAction()
        checkOwner()
        api.reboot(session, revision)
        checkOwner()
        close()
        publish(state.value.copy(stage = RouterControlStage.OFFLINE, snapshot = null))
    }
}

// The authenticated state and the metric sample must refer to the same running tunnel.
private fun JsonObject.withVpnDuration(snapshot: RouterControlSnapshot?): JsonObject {
    val start = snapshot?.vpnSessionSince ?: return this
    val server = snapshot.activeServerId ?: return this
    val sample = get("sample") as? JsonObject ?: return this
    val latency = sample["latency"] as? JsonObject ?: return this
    val sampledServer = (latency["serverId"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    if (!snapshot.connected || sampledServer != server) return this
    val now = (sample["time"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return this
    val uptime = (sample["uptime"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return this
    val seconds = now / 1000 - start
    return if (uptime.isFinite() && seconds >= 0 && seconds <= uptime + 1) {
        JsonObject(this + ("sample" to JsonObject(sample + ("vpnUptimeSeconds" to JsonPrimitive(seconds)))))
    } else {
        this
    }
}
