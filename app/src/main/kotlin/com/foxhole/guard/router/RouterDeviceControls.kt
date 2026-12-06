package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

internal class RouterDeviceControls(
    private val operations: RouterConnectedOperations,
    private val operationOwner: () -> Long,
    private val generation: () -> Long,
) {
    suspend fun refreshDevices(indicateBusy: Boolean = true) = operations.owned(indicateBusy) {
        val ticket = operationOwner()
        publish(
            state.value.copy(
                lanDevices = emptyList(),
                lanDevicesLoading = true,
                lanDevicesLoaded = false,
                lanDevicesFailed = false
            )
        )
        try {
            val connection = requireConnection()
            val snapshot = requireNotNull(state.value.snapshot)
            val devices = withTimeoutOrNull(15_000) { provisioner.devices(connection.first, connection.second, snapshot) }
                ?: throw RouterApiTimeout()
            checkOwner()
            publish(state.value.copy(lanDevices = devices, lanDevicesLoaded = true, lanDevicesFailed = false))
        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
            checkOwner()
            publish(state.value.copy(lanDevicesLoaded = false, lanDevicesFailed = true))
            throw failure
        } finally {
            if (ticket == generation()) publish(state.value.copy(lanDevicesLoading = false))
        }
    }

    suspend fun refreshClientStatus(indicateBusy: Boolean = true) = operations.owned(indicateBusy) {
        val connection = requireConnection()
        val snapshot = requireNotNull(state.value.snapshot)
        publish(state.value.copy(remoteClients = unknownRouterClientStatuses(snapshot)))
        val observed = provisioner.clientStatuses(connection.first, connection.second, snapshot)
        checkOwner()
        publish(state.value.copy(remoteClients = observed))
    }

    suspend fun setLanClient(id: String, enabled: Boolean) = operations.owned {
        val connection = requireConnection()
        val result = provisioner.setLanClientVpn(
            connection.first,
            connection.second,
            id,
            enabled,
            state.value.lanDevices.singleOrNull { it.id == id }
        )
        checkOwner()
        if (result.devices.mapNotNull {
                it as? JsonObject
            }.singleOrNull { it.routerControlText("id") == id }?.routerControlText("route") !=
            (if (enabled) "vpn" else "direct")
        ) {
            invalidRouterResponse()
        }
        publish(
            state.value.copy(
                snapshot = result,
                lanDevices = state.value.lanDevices.map {
                    if (it.id == id) it.copy(route = if (enabled) "vpn" else "direct") else it
                }
            )
        )
    }
}
