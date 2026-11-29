package com.foxhole.guard.router

import kotlinx.coroutines.flow.StateFlow

/** Commands run under the selected router's operation lock and recheck ownership after I/O. */
internal class RouterConnectedOperations(
    val state: StateFlow<RouterControlState>,
    val provisioner: RouterHttpProvisioner,
    val checkOwner: suspend () -> Unit,
    val publish: (RouterControlState) -> Unit,
    private val authenticate: (Boolean) -> Pair<RouterPanelApi, RouterPanelSession>,
    private val serialize: suspend (Boolean, suspend () -> Unit) -> Unit,
) {
    fun requireConnection(allowUpdates: Boolean = false): Pair<RouterPanelApi, RouterPanelSession> = authenticate(
        allowUpdates
    )

    suspend fun owned(indicateBusy: Boolean = true, block: suspend RouterConnectedOperations.() -> Unit) {
        serialize(indicateBusy) { block() }
    }
}
