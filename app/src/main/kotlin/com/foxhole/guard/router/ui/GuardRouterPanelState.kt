package com.foxhole.guard.router.ui

import android.content.res.Resources
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import com.foxhole.guard.router.RouterControlCoordinator
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.RouterCountryDirectConfirmation
import com.foxhole.guard.router.RouterInstallProtocol
import com.foxhole.guard.router.RouterLanDevice
import com.foxhole.guard.router.RouterUpdatePollBudget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import com.foxhole.guard.router.routerControlText as text

private fun RouterControlState.hasEnabledSession(routerId: String?): Boolean =
    selectedRouterId == routerId && stage == RouterControlStage.CONNECTED && snapshot != null && preferences?.enabled == true

internal class RouterPanelMemory(initialPage: ControlPage) {
    val navigation = RouterNavigationMemory(initialPage)
    val profiles = RouterProfilePageMemory()
    val devices = RouterDeviceListState()
    val engines = RouterEnginePageMemory()
    val discovery = RouterDiscoveryAttempts()
}

internal class RouterNavigationMemory(initialPage: ControlPage) {
    val page = mutableStateOf(initialPage)
    val settingsRouter = mutableStateOf<String?>(null)
}

internal class RouterProfilePageMemory {
    val target = mutableStateOf<RouterActionTarget?>(null)
    val removalRevision = mutableStateOf<Long?>(null)
    val deletePackage = mutableStateOf(false)
    val clientName = mutableStateOf("")
    val qrPending = mutableStateOf(false)
    val qrProfile = mutableStateOf<String?>(null)
    val expanded = mutableStateOf(false)
}

internal class RouterEnginePageMemory {
    val selection = mutableStateOf<Set<RouterInstallProtocol>>(emptySet())
    val notifiedJob = mutableStateOf<String?>(null)
}

internal class RouterDiscoveryAttempts {
    val attempt = mutableStateOf(0)
    val token = mutableStateOf(0L)
    val consumedAttempt = mutableStateOf(0)
}

internal class SelectedRouterMemory {
    val checkingPackage = mutableStateOf(false)
    val landing = mutableStateOf<ControlPage?>(null)
    val landingResolved = mutableStateOf(false)
    val unpairId = mutableStateOf<String?>(null)
    val removalTarget = mutableStateOf<RouterActionTarget?>(null)
    val serverDialogs = RouterServerDialogs()
    val countryConfirmation = mutableStateOf<com.foxhole.guard.router.RouterCountryDirectConfirmation?>(null)
}

internal class RouterDiscoveryVisibility(enabled: Boolean) {
    val opened = mutableStateOf(false)
    val pending = mutableStateOf(enabled)
}

internal fun routerControlInteractions(coordinator: RouterControlCoordinator, state: State<RouterControlState>, visible: State<Boolean>, scope: CoroutineScope, requestAccess: (() -> Unit) -> Unit): RouterControlInteractions =
    RouterControlInteractions(coordinator, state, visible) { action ->
        requestAccess { if (visible.value && scope.isActive) scope.launch { action() } }
    }

internal class RouterPageActions(
    private val controlInteractions: RouterControlInteractions,
    private val localMemory: RouterPanelMemory,
    private val selectionMemory: SelectedRouterMemory,
    private val scope: CoroutineScope,
) {
    private val coordinator get() = controlInteractions.coordinator
    private val state get() = controlInteractions.state
    private val current get() = controlInteractions.current
    private val networkAction get() = controlInteractions.networkAction
    private var discoveryAttempt by localMemory.discovery.attempt
    private var settingsRouterRequested by localMemory.navigation.settingsRouter
    private var page by localMemory.navigation.page
    private var target by localMemory.profiles.target
    private var qrProfile by localMemory.profiles.qrProfile
    private var qrPending by localMemory.profiles.qrPending
    private var deletePackage by localMemory.profiles.deletePackage
    private var unpairId by selectionMemory.unpairId

    fun retryDiscovery() { discoveryAttempt++ }
    fun requestDevices() { localMemory.devices.request(coordinator.state.value.selectedRouterId) }
    fun dashboard() {
        controlInteractions.returnToRouterDashboard(
            selectionMemory.landing,
            localMemory.navigation.page,
            localMemory.profiles.target,
            localMemory.profiles.clientName,
            localMemory.profiles.qrProfile
        )
    }
    fun openClient(id: String) {
        target = RouterActionTarget(id, remote = true)
        qrProfile = null
        qrPending = true
        page = ControlPage.PROFILE
    }
    fun selectRouter(
        id: String
    ) {
        settingsRouterRequested = null
        if (id != state.selectedRouterId) {
            networkAction {
                coordinator.selectRouter(
                    id
                )
            }
        }
    }
    fun routerSettings(id: String) {
        settingsRouterRequested = id
        if (id == state.selectedRouterId) {
            page = ControlPage.SETTINGS
        } else {
            networkAction {
                coordinator.selectRouter(id)
                if (current && settingsRouterRequested == id && coordinator.state.value.selectedRouterId == id) page = ControlPage.SETTINGS
            }
        }
    }
    fun removeRouter(id: String) {
        settingsRouterRequested = null
        deletePackage = false
        unpairId = id
    }
    fun renameRouter(id: String, label: String) {
        scope.launch { if (current) coordinator.renameRouter(id, label) }
    }
    fun chooseRouterProfile() { controlInteractions.showRouterProfilePicker(selectionMemory.serverDialogs) }
    fun toggleRouterVpn() {
        controlInteractions.toggleSelectedRouterVpn(
            localMemory.navigation.page,
            ::chooseRouterProfile
        )
    }
}

internal class RouterPaneHistory(
    private val controlInteractions: RouterControlInteractions,
    private val localMemory: RouterPanelMemory,
    private val phonePicker: RouterPhonePickerState,
    private val requestAccess: (() -> Unit) -> Unit,
    private val phoneProfileRequests: List<com.foxhole.guard.router.RouterPhoneTransferRequest>,
    private val exportPhoneProfile: (
        suspend (
            com.foxhole.guard.router.RouterPhoneTransferRequest
        ) -> com.foxhole.guard.router.RouterProfileSelection?
    )?,
    private val landing: ControlPage,
    private val phoneProfilesParentState: MutableState<ControlPage>,
) {
    fun openPhoneProfiles() {
        controlInteractions.showPhoneProfilePicker(
            requestAccess,
            phoneProfileRequests,
            exportPhoneProfile,
            phonePicker,
            localMemory.navigation.page,
            phoneProfilesParentState
        )
    }
    fun back() {
        controlInteractions.navigateBackFromRouterPage(
            phonePicker,
            landing,
            localMemory.navigation.page,
            localMemory.navigation.settingsRouter,
            localMemory.profiles.qrProfile,
            phoneProfilesParentState
        )
    }
}

@Composable
internal fun RouterControlInteractions.ObserveRouterSelection(
    enabled: Boolean,
    requestAccess: (() -> Unit) -> Unit,
    onUnpaired: () -> Unit,
    localMemory: RouterPanelMemory,
    selectionMemory: SelectedRouterMemory,
    activationMemory: RouterDiscoveryVisibility,
    networkGenerationState: State<Long>,
    scope: CoroutineScope,
    lifecycle: Lifecycle,
    clientsListState: LazyListState,
    enginesListState: LazyListState,
    resources: Resources,
    notices: GuardRouterNotices,
    dashboard: () -> Unit,
) {
    DiscoverSelectedRouter(requestAccess, enabled, networkGenerationState, scope, lifecycle, activationMemory.opened, activationMemory.pending, localMemory.discovery.attempt, localMemory.discovery.token, localMemory.discovery.consumedAttempt)
    LoadRouterDevices(requestAccess, enabled, scope, localMemory.navigation.page, localMemory.devices)
    ResetSelectedRouterPages(localMemory.navigation.page, localMemory.navigation.settingsRouter, localMemory.devices, localMemory.profiles.expanded, clientsListState, enginesListState, localMemory.engines.selection, localMemory.engines.notifiedJob, dashboard)
    DisposableEffect(coordinator) { onDispose { coordinator.close() } }
    DisposableEffect(Unit) { onDispose { localMemory.profiles.qrProfile.value = null } }
    ShowRouterAccessFailure(resources, notices)
    ResolveRouterLandingPage(localMemory.navigation.page, dashboard)
    ObserveRouterConnectionStage(localMemory.navigation.page, dashboard)
    ReconcileRouterClientSelection(
        selectionMemory.landing,
        selectionMemory.landingResolved,
        localMemory.navigation.page,
        dashboard
    )
    OpenDiscoveredRouter(
        onUnpaired,
        enabled,
        selectionMemory.unpairId,
        activationMemory.opened,
        activationMemory.pending
    )
    RefreshSelectedRouter(enabled, activationMemory.opened)
    RefreshVisibleRouterPage(enabled, localMemory.navigation.page, activationMemory.opened)
}

@Composable
internal fun RouterControlInteractions.ObserveRouterJobs(
    enabled: Boolean,
    localMemory: RouterPanelMemory,
    lifecycle: Lifecycle,
    resources: Resources,
    notices: GuardRouterNotices,
) {
    val desiredRuntimeProfile = state.snapshot?.desiredServerId?.takeIf {
        state.vpnChange == null && !state.vpnStatusUnknown
    }
    ObserveRouterRuntime(enabled, localMemory.navigation.page, lifecycle, desiredRuntimeProfile)
    val updatePollBudget = remember(coordinator, state.selectedRouterId, state.updates.pollEpoch) {
        RouterUpdatePollBudget(selectedRouterId = state.selectedRouterId)
    }
    PollRouterPackageUpdates(enabled, localMemory.navigation.page, lifecycle, updatePollBudget)
    LaunchedEffect(state.engines.status?.catalogSha256, state.engines.status?.revision) {
        val available = state.engines.status?.entries.orEmpty().filter { it.canAdd }.map { it.protocol }.toSet()
        localMemory.engines.selection.value = localMemory.engines.selection.value.intersect(available)
    }
    ShowEngineJobFailure(resources, notices)
    PollRouterEngineJob(enabled, localMemory.navigation.page, lifecycle)
    ShowRouterEngineResult(resources, notices, localMemory.navigation.page, localMemory.engines.notifiedJob)
}

internal class RouterPageFacts(val item: JsonObject?, val device: RouterLanDevice?, val canAct: Boolean, val clientsReady: Boolean, val discovering: Boolean, val discoveryReady: Boolean)

@Composable
internal fun RouterControlInteractions.rememberRouterPageFacts(
    enabled: Boolean,
    localMemory: RouterPanelMemory,
    activationMemory: RouterDiscoveryVisibility
): RouterPageFacts {
    val target by localMemory.profiles.target
    val page by localMemory.navigation.page
    val discoveryPending by activationMemory.pending
    val item = target?.let { selected ->
        (if (selected.remote) state.snapshot?.clients else state.snapshot?.servers)?.singleOrNull {
            it.text("id") == selected.id
        }
    }
    val device = target?.takeIf { it.device }?.let { selected -> state.lanDevices.singleOrNull { it.id == selected.id } }
    val canAct = enabled && !discoveryPending && state.controlsAvailable
    val clientsReady = rememberRouterClientsReady(page == ControlPage.CLIENTS && current, state.selectedRouterId) {
        refreshOwnedClientList()
    }
    val discovering = discoveryPending
    val discoveryReady = !discoveryPending && state.stage == RouterControlStage.CONNECTED && state.snapshot != null
    return RouterPageFacts(item, device, canAct, clientsReady, discovering, discoveryReady)
}

private suspend fun RouterControlInteractions.refreshOwnedClientList() {
    val expected = state.selectedRouterId
    val live = coordinator.state.first {
        it.selectedRouterId != expected || (
            it.stage !in setOf(RouterControlStage.LOADING, RouterControlStage.CONNECTING) &&
                (it.stage != RouterControlStage.CONNECTED || it.error != null || (it.snapshot != null && !it.busy))
            )
    }
    if (live.hasEnabledSession(expected)
    ) {
        coordinator.devices.refreshClientStatus()
    }
}
