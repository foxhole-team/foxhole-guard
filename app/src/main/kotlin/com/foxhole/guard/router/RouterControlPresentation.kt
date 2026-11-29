package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class RouterControlPresentation(
    private val mutableState: MutableStateFlow<RouterControlState>,
    private val jobs: RouterControlJobs,
    private val panel: RouterControlPanelSession,
    private val savedCatalog: RouterSavedCatalog,
    private val homeActive: () -> Boolean,
) {
    fun fail(ticket: Long, error: RouterWizardError, disconnect: Boolean = true) {
        if (ticket != jobs.generation()) return
        val keepSession = !disconnect && mutableState.value.stage == RouterControlStage.CONNECTED
        if (keepSession && panel.connected) {
            publish(mutableState.value.copy(error = error))
            return
        }
        panel.close()
        publish(
            mutableState.value.copy(
                stage = if (error == RouterWizardError.PIN) {
                    RouterControlStage.PAIRING_REQUIRED
                } else if (mutableState.value.preferences?.enabled == true) RouterControlStage.OFFLINE else RouterControlStage.DISABLED,
                error = error,
                snapshot = null,
                engines = RouterEngineControlState()
            )
        )
    }
    fun publish(value: RouterControlState) {
        if (jobs.owner != jobs.generation()) throw CancellationException("router_control_closed")
        mutableState.update { current ->
            val changed = current.snapshot?.revision != value.snapshot?.revision ||
                current.snapshot?.clients?.map {
                    it.routerControlText("id")
                } != value.snapshot?.clients?.map { it.routerControlText("id") }
            val statuses = if (value.snapshot == null) {
                emptyList()
            } else if (changed) {
                unknownRouterClientStatuses(value.snapshot)
            } else {
                value.remoteClients
            }
            value.copy(
                revision = current.revision + 1, remoteClients = statuses,
                vpnServer = value.vpnServer.takeIf {
                    it.ownerPairingId == null || it.ownerPairingId == value.selectedRouterId
                } ?: RouterVpnServerControlState(),
                about = value.about.takeIf { value.aboutPairingId == value.selectedRouterId },
                entryAccess = value.entryAccess ?: current.entryAccess,
                lanDevices = value.lanDevices.takeIf { value.snapshot != null }.orEmpty(),
                lanDevicesLoaded = value.lanDevicesLoaded && value.snapshot != null,
                lanDevicesLoading = value.lanDevicesLoading && value.snapshot != null,
                savedRouters = savedCatalog.summaries(),
                selectedRouterId = savedCatalog.selectedId,
                routerCountryCode = value.routerCountryCode.takeIf { value.snapshot != null },
                homeAutomationEffective = value.homeAutomationEffective && homeActive()
            )
        }
    }
    fun closed() {
        mutableState.update { current ->
            if (current.preferences == null) {
                current.copy(busy = false)
            } else {
                current.copy(
                    vpnChange = null, vpnStatusUnknown = false, stage = if (current.preferences.enabled) RouterControlStage.OFFLINE else RouterControlStage.DISABLED,
                    snapshot = null, lanDevices = emptyList(), lanDevicesLoading = false, lanDevicesLoaded = false, lanDevicesFailed = false,
                    remoteClients = emptyList(), routerCountryCode = null, busy = false,
                    savedRouters = current.savedRouters.map {
                        it.copy(
                            status = RouterSavedStatus.UNKNOWN
                        )
                    },
                    engines = RouterEngineControlState(), updates = RouterUpdateControlState()
                )
            }
        }
    }
}
