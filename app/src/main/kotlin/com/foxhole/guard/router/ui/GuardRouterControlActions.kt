package com.foxhole.guard.router.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.routerControlText as text

private fun RouterControlState.canRepeatVpnAction(previous: RouterControlState, stop: Boolean): Boolean =
    selectedRouterId == previous.selectedRouterId && routerVpnStopAction == stop &&
        (stop || selectedServerId == previous.selectedServerId)

internal fun RouterControlInteractions.returnToRouterDashboard(
    settledLandingState: MutableState<ControlPage?>,
    pageState: MutableState<ControlPage>,
    targetState: MutableState<RouterActionTarget?>,
    clientNameState: MutableState<String>,
    qrProfileState: MutableState<String?>,
) {
    val settledLanding by settledLandingState
    var page by pageState
    var target by targetState
    var clientName by clientNameState
    var qrProfile by qrProfileState
    val latest = coordinator.state.value
    page = if (latest.preferences != null || latest.savedRouters.isNotEmpty()) {
        ControlPage.HUB
    } else {
        settledLanding ?: ControlPage.LOADING
    }
    target = null
    qrProfile = null
    clientName = ""
}

internal fun RouterControlInteractions.showPhoneProfilePicker(
    requestAccess: ((() -> Unit) -> Unit),
    phoneProfileRequests: List<com.foxhole.guard.router.RouterPhoneTransferRequest>,
    exportPhoneProfile: (
        suspend (
            com.foxhole.guard.router.RouterPhoneTransferRequest
        ) -> com.foxhole.guard.router.RouterProfileSelection?
    )?,
    phonePicker: RouterPhonePickerState,
    pageState: MutableState<ControlPage>,
    phoneProfilesParentState: MutableState<ControlPage>,
) {
    var page by pageState
    var phoneProfilesParent by phoneProfilesParentState
    val export = exportPhoneProfile ?: return
    if (!current || !coordinator.state.value.controlsAvailable || coordinator.state.value.engines.running) return
    if (page != ControlPage.PHONE_PROFILES) phoneProfilesParent = page
    page = ControlPage.PHONE_PROFILES
    phonePicker.load(phoneProfileRequests, export, requestAccess)
}

internal fun RouterControlInteractions.navigateBackFromRouterPage(
    phonePicker: RouterPhonePickerState,
    landing: ControlPage,
    pageState: MutableState<ControlPage>,
    settingsRouterRequestedState: MutableState<String?>,
    qrProfileState: MutableState<String?>,
    phoneProfilesParentState: MutableState<ControlPage>,
) {
    var page by pageState
    var settingsRouterRequested by settingsRouterRequestedState
    var qrProfile by qrProfileState
    val phoneProfilesParent by phoneProfilesParentState
    if (page == ControlPage.PHONE_PROFILES) phonePicker.cancel()
    settingsRouterRequested = null
    if (page == ControlPage.ENGINE_PLAN) coordinator.engines.discardPlan()
    page = when (page) {
        ControlPage.DEVICE -> ControlPage.ROUTER_VPN
        ControlPage.PHONE_PROFILES -> phoneProfilesParent
        ControlPage.HOME_SERVER, ControlPage.ABOUT -> ControlPage.SETTINGS
        ControlPage.SETTINGS -> landing
        ControlPage.PROTOCOLS -> ControlPage.SETTINGS
        ControlPage.UPDATES -> ControlPage.SETTINGS
        ControlPage.ENGINE_PLAN, ControlPage.ENGINE_JOB -> ControlPage.PROTOCOLS
        ControlPage.CREATE, ControlPage.PROFILE -> ControlPage.CLIENTS
        ControlPage.ACTIONS -> ControlPage.ROUTER_VPN
        else -> landing
    }
    if (page != ControlPage.PROFILE) qrProfile = null
}

internal fun RouterControlInteractions.showRouterClients(
    pageState: MutableState<ControlPage>,
    canAct: Boolean,
) {
    var page by pageState
    val owner = coordinator.state.value.selectedRouterId
    if (canAct) {
        networkAction {
            if (current && coordinator.state.value.selectedRouterId == owner) page = ControlPage.CLIENTS
        }
    } else if (current) page = ControlPage.CLIENTS
}

internal fun RouterControlInteractions.showRouterProfilePicker(
    serverDialogs: RouterServerDialogs,
) {
    val latest = coordinator.state.value
    if (!current || !latest.controlsAvailable) return
    serverDialogs.profileChoice = latest.snapshot?.desiredServerId ?: latest.selectedServerId ?: latest.snapshot?.servers?.firstOrNull()?.text("id")
    serverDialogs.profileChoiceRevision = latest.snapshot?.revision
    serverDialogs.profileChooserOpen = true
}

internal fun RouterControlInteractions.toggleSelectedRouterVpn(
    pageState: MutableState<ControlPage>,
    chooseRouterProfile: () -> Unit,
) {
    val page by pageState
    val latest = coordinator.state.value
    if (!page.isHubPage || latest.busy || latest.routerVpnStopPending) return
    val stop = latest.routerVpnStopAction
    if (!stop && latest.selectedServerId == null) {
        chooseRouterProfile()
        return
    }
    networkAction {
        val live = coordinator.state.value
        if (page.isHubPage && live.canRepeatVpnAction(latest, stop)
        ) {
            coordinator.tunnel.setVpn(!stop)
        }
    }
}
