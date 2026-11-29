package com.foxhole.guard.router

internal class RouterVpnServerControls(
    private val operations: RouterConnectedOperations,
    private val observeSmartServer: suspend (RouterControlSnapshot?) -> Unit,
) {
    suspend fun preparePlan() = operations.owned {
        val connection = requireConnection()
        publish(state.value.copy(vpnServer = RouterVpnServerControlState()))
        val plan = provisioner.vpnServerPlan(connection.first, connection.second)
        checkOwner()
        publish(
            state.value.copy(
                vpnServer = RouterVpnServerControlState(
                    plan = plan.copy(ownerPairingId = state.value.selectedRouterId),
                    ownerPairingId = state.value.selectedRouterId
                )
            )
        )
    }

    suspend fun setEnabled(enabled: Boolean, removeComponent: Boolean = false) = operations.owned {
        val connection = requireConnection()
        val current = state.value
        val plan = current.vpnServer.plan
        val needsPlan = enabled || removeComponent
        if (removeComponent && (enabled || plan?.removalAvailable != true)) {
            conflictingRouterState()
        }
        if (needsPlan && (plan?.available != true || plan.ownerPairingId != current.selectedRouterId)) {
            conflictingRouterState()
        }
        val revision = if (needsPlan) {
            requireNotNull(
                plan
            ).revision
        } else {
            requireNotNull(current.snapshot).revision
        }
        val job = provisioner.vpnServerSet(
            connection.first,
            connection.second,
            revision,
            enabled,
            plan,
            removeComponent
        )
        checkOwner()
        val snapshot = if (job == null) provisioner.snapshot(connection.first, connection.second) else current.snapshot
        if (job == null && routerVpnServerEnabled(snapshot) != enabled) {
            invalidRouterResponse()
        }
        checkOwner()
        observeSmartServer(snapshot)
        publish(
            state.value.copy(
                snapshot = snapshot,
                vpnServer = RouterVpnServerControlState(
                    job = job,
                    ownerPairingId = current.selectedRouterId,
                    requestedEnabled = enabled
                )
            )
        )
    }

    suspend fun refreshJob() = operations.owned(indicateBusy = false) {
        val server = state.value.vpnServer
        if (server.ownerPairingId != state.value.selectedRouterId) return@owned
        val current = server.job ?: return@owned
        val connection = requireConnection(allowUpdates = true)
        val job = provisioner.vpnServerJob(connection.first, connection.second, current.jobId)
        checkOwner()
        val snapshot = if (!job.running) {
            provisioner.snapshot(
                connection.first,
                connection.second
            )
        } else {
            state.value.snapshot
        }
        if (job.succeeded && server.requestedEnabled != null && routerVpnServerEnabled(snapshot) != server.requestedEnabled) {
            invalidRouterResponse()
        }
        checkOwner()
        observeSmartServer(snapshot)
        publish(state.value.copy(snapshot = snapshot, vpnServer = state.value.vpnServer.copy(job = job)))
    }
}
