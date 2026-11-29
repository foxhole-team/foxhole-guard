package com.foxhole.guard.router

internal class RouterEngineControls(
    private val operations: RouterConnectedOperations,
    private val clearPlan: () -> Unit,
) {
    suspend fun refresh() = operations.owned(indicateBusy = false) {
        val connection = requireConnection()
        val status = try {
            provisioner.engineStatus(
                connection.first,
                connection.second
            )
        } catch (failure: RouterEngineFailure) {
            throw failure
        } catch (failure: RouterApiFailure) {
            if (failure.kind in setOf(RouterApiError.UNSUPPORTED, RouterApiError.UNAVAILABLE)) {
                checkOwner()
                publish(state.value.copy(engines = RouterEngineControlState(supported = false)))
                return@owned
            }
            throw failure
        }
        checkOwner()
        val current = state.value.engines
        val own = status.activeOwnJob ?: status.lastOwnJob
        val job = if (own != null) {
            provisioner.engineJob(connection.first, connection.second, status, own.jobId, own.planId)
        } else {
            current.job?.takeIf { it.routerId == status.routerId && !it.running }
        }
        checkOwner()
        val verified = if (own != null && job?.running == false) {
            provisioner.engineStatus(
                connection.first,
                connection.second
            )
        } else {
            status
        }
        checkOwner()
        if (verified.routerId != status.routerId) invalidEngineResponse()
        publish(
            state.value.copy(
                engines = RouterEngineControlState(true, verified, job = job, failure = job?.failureReason)
            )
        )
    }

    suspend fun plan(kind: RouterEngineOperation, protocols: Set<RouterInstallProtocol>) = operations.owned {
        val connection = requireConnection()
        val current = state.value.engines
        if (current.running) throw RouterEngineFailure(RouterEngineFailureReason.BUSY)
        val status = current.status ?: throw RouterEngineFailure(RouterEngineFailureReason.STALE_PLAN)
        publish(state.value.copy(engines = state.value.engines.copy(plan = null, failure = null)))
        val plan = provisioner.planEngines(connection.first, connection.second, status, kind, protocols)
        checkOwner()
        if (state.value.engines.status != status) throw RouterEngineFailure(RouterEngineFailureReason.STALE_PLAN)
        publish(state.value.copy(engines = state.value.engines.copy(plan = plan)))
    }

    fun discardPlan() = clearPlan()

    suspend fun applyPlan(planId: String, planSha256: String) = operations.owned {
        val connection = requireConnection()
        val current = state.value.engines
        val plan = current.plan?.takeIf { it.planId == planId && it.planSha256 == planSha256 }
            ?: throw RouterEngineFailure(RouterEngineFailureReason.STALE_PLAN)
        val status = current.status ?: throw RouterEngineFailure(RouterEngineFailureReason.STALE_PLAN)
        publish(state.value.copy(engines = current.copy(plan = null, job = null, failure = null)))
        val job = provisioner.applyEngines(connection.first, connection.second, status, plan)
        checkOwner()
        val refreshed = if (job.running) status else provisioner.engineStatus(connection.first, connection.second)
        checkOwner()
        if (refreshed.routerId != status.routerId) invalidEngineResponse()
        publish(
            state.value.copy(
                engines = current.copy(status = refreshed, plan = null, job = job, failure = job.failureReason)
            )
        )
    }

    suspend fun refreshJob(jobId: String) = operations.owned(indicateBusy = false) {
        val connection = requireConnection()
        val current = state.value.engines
        val job = current.job?.takeIf { it.jobId == jobId && it.running } ?: return@owned
        val status = current.status ?: return@owned
        val updated = provisioner.engineJob(connection.first, connection.second, status, job.jobId, job.planId)
        checkOwner()
        val refreshed = if (updated.running) status else provisioner.engineStatus(connection.first, connection.second)
        checkOwner()
        if (refreshed.routerId != status.routerId) invalidEngineResponse()
        publish(
            state.value.copy(
                engines = current.copy(status = refreshed, job = updated, failure = updated.failureReason)
            )
        )
    }
}
