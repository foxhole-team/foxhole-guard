package com.foxhole.guard.router

import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal suspend fun RouterDeviceUpdateRelay.stageOnPhone(
    jobs: RouterControlJobs,
    mutableState: MutableStateFlow<RouterControlState>,
    publish: (RouterControlState) -> Unit,
    connection: Pair<RouterPanelApi, RouterPanelSession>,
    status: RouterUpdateStatus,
    refreshed: RouterUpdateControlState,
): RouterUpdateStatus? {
    val relayOwner = jobs.owner
    val relayJob = currentCoroutineContext()[Job]
    publish(mutableState.value.copy(updates = refreshed.copy(deviceDownloading = true)))
    return try {
        prepare(connection.first, connection.second, status) { percent ->
            mutableState.update { state ->
                if (relayOwner == jobs.generation() && jobs.heldBy(relayJob) && relayJob?.isActive == true) {
                    state.copy(
                        updates = state.updates.copy(deviceDownloading = true, deviceProgressPercent = percent)
                    )
                } else {
                    state
                }
            }
        }
    } finally {
        if (relayOwner == jobs.generation()) {
            mutableState.update { state ->
                state.copy(
                    updates = state.updates.copy(deviceDownloading = false, deviceProgressPercent = null)
                )
            }
        }
    }
}
