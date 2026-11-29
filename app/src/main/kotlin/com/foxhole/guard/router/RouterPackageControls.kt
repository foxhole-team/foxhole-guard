package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import java.io.IOException

internal class RouterPackageControls(
    private val operations: RouterConnectedOperations,
    private val hasConnection: () -> Boolean,
    private val reopenReadOnly: suspend (RouterControlPreferences) -> Unit,
    private val clearConnection: () -> Unit,
    private val rememberAuthenticatedVersion: suspend (String?) -> Unit,
    private val rememberPackageUpdateAvailability: (RouterUpdateAvailability) -> Unit,
    private val stageOnPhone: (
        suspend (
            Pair<RouterPanelApi, RouterPanelSession>,
            RouterUpdateStatus,
            RouterUpdateControlState
        ) -> RouterUpdateStatus?
    )?,
) {
    // Recovery only reads status; neither APPLY nor country settings are replayed.
    suspend fun refresh(statusOnly: Boolean = false) = updateOperation(indicateBusy = false) {
        val preferences = operations.state.value.preferences ?: unsupportedRouterAction()
        val recovering = !hasConnection() || operations.state.value.updates.pending != null ||
            operations.state.value.updates.reconnecting || operations.state.value.updates.unreachable
        if (!hasConnection()) {
            if (operations.state.value.stage == RouterControlStage.PAIRING_REQUIRED) {
                throw RouterApiFailure(
                    RouterApiError.PIN
                )
            }
            operations.publish(
                operations.state.value.copy(updates = operations.state.value.updates.copy(reconnecting = true))
            )
            reopenReadOnly(preferences)
        }
        readOwned(preparePlan = !statusOnly && !recovering)
    }

    suspend fun check() = updateOperation {
        val current = operations.state.value.updates
        if (!current.canCheck) throw RouterUpdateFailure(RouterUpdateFailureReason.BUSY)
        val status = current.status ?: throw RouterUpdateFailure(RouterUpdateFailureReason.NOT_CHECKED)
        if (status.deviceDownloadRequired) {
            readOwned()
            return@updateOperation
        }
        val connection = operations.requireConnection(allowUpdates = true)
        operations.publish(
            operations.state.value.copy(
                updates = current.copy(
                    plan = null,
                    failure = null,
                    pending = RouterUpdatePending(
                        RouterUpdateOperation.CHECK,
                        null,
                        status.lastOwnJob?.jobId ?: current.job?.jobId
                    ),
                    pollEpoch = current.pollEpoch + 1
                )
            )
        )
        val job = updateWrite { operations.provisioner.checkUpdates(connection.first, connection.second, status) }
        operations.checkOwner()
        operations.publish(
            operations.state.value.copy(
                updates = operations.state.value.updates.copy(
                    job = job,
                    pending = null,
                    failure = job.progress.failureReason
                )
            )
        )
        if (!job.running) readOwned()
    }

    suspend fun applyPlan(planId: String, planSha256: String) = updateOperation {
        val current = operations.state.value.updates
        val plan = current.plan?.takeIf { current.canApply && it.planId == planId && it.planSha256 == planSha256 }
            ?: throw RouterUpdateFailure(RouterUpdateFailureReason.STALE_PLAN)
        val status = current.status ?: throw RouterUpdateFailure(RouterUpdateFailureReason.STALE_PLAN)
        val connection = operations.requireConnection(allowUpdates = true)
        // Consume confirmation before dispatch. A lost acknowledgement cannot expose this plan again.
        operations.publish(
            operations.state.value.copy(
                updates = current.copy(
                    plan = null,
                    job = null,
                    failure = null,
                    confirmedPlan = plan,
                    expectedInventoryHash = status.installedModules.inventoryHash(plan.expectedModules()),
                    pending = RouterUpdatePending(RouterUpdateOperation.APPLY, plan.planId, current.job?.jobId),
                    pollEpoch = current.pollEpoch + 1
                )
            )
        )
        val job = updateWrite { operations.provisioner.applyUpdate(connection.first, connection.second, status, plan) }
        operations.checkOwner()
        operations.publish(
            operations.state.value.copy(
                updates = operations.state.value.updates.copy(
                    job = job,
                    pending = null,
                    failure = job.progress.failureReason
                )
            )
        )
        if (!job.running) readOwned()
    }

    suspend fun setAuto(enabled: Boolean) = updateOperation {
        val current = operations.state.value.updates
        if (!current.canSetAuto) throw RouterUpdateFailure(RouterUpdateFailureReason.BUSY)
        val status = current.status ?: throw RouterUpdateFailure(RouterUpdateFailureReason.NOT_CHECKED)
        if (enabled == status.autoUpdate.enabled) return@updateOperation
        val connection = operations.requireConnection(allowUpdates = true)
        val updated = operations.provisioner.setUpdateAuto(connection.first, connection.second, status, enabled)
        operations.checkOwner()
        operations.publish(
            operations.state.value.copy(updates = current.copy(status = updated, plan = null, failure = null))
        )
        readOwned()
    }

    suspend fun readOwned(preparePlan: Boolean = true) {
        val connection = operations.requireConnection(allowUpdates = true)
        val current = operations.state.value.updates
        if (!updatesSupported(connection, current)) return
        var status = operations.provisioner.updateStatus(connection.first, connection.second)
        operations.checkOwner()
        if (current.status != null && (current.status.routerId != status.routerId || status.revision < current.status.revision)) invalidEngineResponse()
        rememberAuthenticatedVersion(status.currentVersion)
        val observed = observeJob(connection, current, status)
        status = observed.status
        val job = observed.job
        val matches = observed.matches
        val pending = current.pending.takeUnless { matches }
        val discovered = current.pending == null && job != null && current.job?.jobId != job.jobId ||
            status.activeAutomaticJob?.running == true && current.status?.activeAutomaticJob?.running != true
        val jobFailure = job?.progress?.failureReason.takeUnless {
            it == RouterUpdateFailureReason.LEGACY_CONNECTION_ACTIVE && status.failureReason != it &&
                status.autoUpdate.suspendedReason != it && operations.state.value.snapshot?.desiredServerId == null
        }
        val refreshed = RouterUpdateControlState(
            status.supported,
            status,
            job = job,
            pending = pending,
            failure = jobFailure ?: status.failureReason,
            confirmedPlan = current.confirmedPlan,
            expectedInventoryHash = current.expectedInventoryHash,
            pollEpoch = current.pollEpoch + if (discovered) 1 else 0
        )
        rememberPackageUpdateAvailability(status.availability)
        operations.publish(operations.state.value.copy(updates = refreshed))
        prepareUpdatePlan(connection, preparePlan, status, refreshed)
    }

    private suspend fun prepareUpdatePlan(
        connection: Pair<RouterPanelApi, RouterPanelSession>,
        preparePlan: Boolean,
        observedStatus: RouterUpdateStatus,
        observedControl: RouterUpdateControlState,
    ) {
        var status = observedStatus
        var refreshed = observedControl
        val canPrepare = preparePlan && refreshed.canCheck && !refreshed.requiresVpnStop
        val relay = stageOnPhone
        if (canPrepare && status.deviceDownloadRequired && relay != null) {
            val uploaded = relay(connection, status, refreshed)
            operations.checkOwner()
            if (uploaded == null) {
                if (status.deviceDownloadKind == RouterUpdateCohortKind.CORE) invalidEngineResponse()
                rememberPackageUpdateAvailability(RouterUpdateAvailability.CURRENT)
                operations.publish(
                    operations.state.value.copy(
                        updates = refreshed.copy(failure = null, job = null, deviceCheckedCurrent = true)
                    )
                )
                return
            }
            status = uploaded
            rememberPackageUpdateAvailability(status.availability)
            refreshed = refreshed.copy(status = uploaded, failure = null, job = null)
            operations.publish(operations.state.value.copy(updates = refreshed))
        }
        if (canPrepare && status.availability == RouterUpdateAvailability.AVAILABLE) {
            val plan = operations.provisioner.updatePlan(connection.first, connection.second, status)
            operations.checkOwner()
            operations.publish(operations.state.value.copy(updates = refreshed.copy(plan = plan)))
        }
    }

    private class JobObservation(val status: RouterUpdateStatus, val job: RouterUpdateJob?, val matches: Boolean)

    private suspend fun observeJob(
        connection: Pair<RouterPanelApi, RouterPanelSession>,
        current: RouterUpdateControlState,
        initial: RouterUpdateStatus,
    ): JobObservation {
        var status = initial
        val own = status.activeOwnJob ?: status.lastOwnJob
        val matches = own != null && (current.pending == null || current.pending.matches(own))
        val job = if (matches) {
            operations.provisioner.updateJob(connection.first, connection.second, status, requireNotNull(own))
        } else {
            current.job?.takeIf { it.routerId == status.routerId }
        }
        operations.checkOwner()
        if (matches && job?.running == false) {
            val verified = operations.provisioner.updateStatus(connection.first, connection.second)
            operations.checkOwner()
            if (verified.routerId != status.routerId || verified.revision < status.revision) invalidEngineResponse()
            status = verified
        }
        if (job?.running == false && (current.job?.jobId != job.jobId || current.job?.running == true)) {
            val snapshot = operations.provisioner.snapshot(connection.first, connection.second)
            operations.checkOwner()
            operations.publish(operations.state.value.copy(snapshot = snapshot))
        }
        return JobObservation(status, job, matches)
    }

    private suspend fun updatesSupported(
        connection: Pair<RouterPanelApi, RouterPanelSession>,
        current: RouterUpdateControlState,
    ): Boolean {
        if (current.supported == null) {
            val capability = try {
                operations.provisioner.capabilities(
                    connection.first,
                    connection.second
                ).packageUpdates
            } catch (failure: RouterUpdateFailure) {
                throw failure
            } catch (failure: RouterApiFailure) {
                if (failure.kind in setOf(RouterApiError.UNSUPPORTED, RouterApiError.UNAVAILABLE)) {
                    false
                } else {
                    throw failure
                }
            }
            operations.checkOwner()
            if (!capability) {
                rememberPackageUpdateAvailability(RouterUpdateAvailability.UNSUPPORTED)
                operations.publish(operations.state.value.copy(updates = RouterUpdateControlState(supported = false)))
                return false
            }
        }
        return current.supported != false
    }

    private suspend fun updateWrite(block: suspend () -> RouterUpdateJob): RouterUpdateJob = try {
        block()
    } catch (failure: RouterUpdateFailure) {
        operations.checkOwner()
        // Only a definite server rejection of this dispatch can clear its pending acknowledgement.
        if (failure.reason !in setOf(RouterUpdateFailureReason.STALE_SESSION, RouterUpdateFailureReason.ROUTER_UNAVAILABLE)) {
            operations.publish(
                operations.state.value.copy(updates = operations.state.value.updates.copy(pending = null))
            )
        }
        throw failure
    }

    private suspend fun updateOperation(indicateBusy: Boolean = true, block: suspend () -> Unit) = operations.owned(
        indicateBusy
    ) {
        try { block() } catch (
            cancelled: CancellationException
        ) { throw cancelled } catch (failure: RouterUpdateFailure) {
            operations.checkOwner()
            val reauth = failure.reason == RouterUpdateFailureReason.STALE_SESSION
            val unavailable = failure.reason == RouterUpdateFailureReason.ROUTER_UNAVAILABLE
            val auth = failure.reason == RouterUpdateFailureReason.AUTHENTICATION_FAILED
            if (reauth || unavailable || auth) clearConnection()
            publishUpdateFailure(auth, reauth, unavailable, failure)
        } catch (failure: RouterApiFailure) {
            operations.checkOwner()
            if (failure.kind == RouterApiError.NETWORK) {
                updateTransportLost()
            } else {
                val auth = failure.kind in setOf(RouterApiError.PIN, RouterApiError.CHANGE_PIN, RouterApiError.LOCKED, RouterApiError.IDENTITY)
                if (auth) clearConnection()
                operations.publish(
                    operations.state.value.copy(
                        stage = if (auth) RouterControlStage.PAIRING_REQUIRED else operations.state.value.stage,
                        snapshot = if (auth) null else operations.state.value.snapshot,
                        updates = operations.state.value.updates.copy(
                            plan = null,
                            reconnecting = false,
                            unreachable = false,
                            failure = if (auth) RouterUpdateFailureReason.AUTHENTICATION_FAILED else RouterUpdateFailureReason.INVALID_REQUEST
                        )
                    )
                )
            }
        } catch (_: IOException) {
            operations.checkOwner()
            updateTransportLost()
        }
    }

    private fun publishUpdateFailure(auth: Boolean, reauth: Boolean, unavailable: Boolean, failure: RouterUpdateFailure): Unit =
        operations.publish(
            operations.state.value.copy(
                stage = if (auth) RouterControlStage.PAIRING_REQUIRED else if (reauth || unavailable) RouterControlStage.OFFLINE else operations.state.value.stage,
                snapshot = if (reauth || unavailable || auth) null else operations.state.value.snapshot,
                updates = operations.state.value.updates.copy(
                    plan = null,
                    failure = failure.reason,
                    reconnecting = reauth || unavailable,
                    unreachable = unavailable
                )
            )
        )

    private fun updateTransportLost() {
        clearConnection()
        operations.publish(
            operations.state.value.copy(
                stage = RouterControlStage.OFFLINE,
                snapshot = null,
                updates = operations.state.value.updates.copy(plan = null, reconnecting = true, unreachable = true)
            )
        )
    }
}
