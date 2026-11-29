package com.foxhole.guard.router.ui

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlCoordinator
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.RouterEngineJobState
import com.foxhole.guard.router.RouterInstallProtocol
import com.foxhole.guard.router.RouterUpdatePollBudget
import com.foxhole.guard.router.RouterWizardError
import com.foxhole.guard.router.routerVpnServerEnabled
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

private val RouterControlState.hasNoPairedRouters: Boolean
    get() = !busy && stage == RouterControlStage.UNPAIRED && savedRouters.isEmpty()

private val RouterControlState.waitingForTunnel: Boolean
    get() = snapshot?.connected != true && stage == RouterControlStage.CONNECTED

@Composable
internal fun RecordRouterUpdateNotice(
    stateState: State<RouterControlState>,
    context: Context,
) {
    val state by stateState
    LaunchedEffect(state.selectedRouterId, state.updates.status) {
        val id = state.selectedRouterId ?: return@LaunchedEffect
        val status = state.updates.status ?: return@LaunchedEffect
        if (state.preferences?.enabled == true && state.stage == RouterControlStage.CONNECTED) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.foxhole.guard.router.RouterUpdateNotices(context).observe(id, status)
            }
        }
    }
}

@Composable
internal fun rememberRouterAboutLoading(
    coordinator: RouterControlCoordinator,
    stateState: State<RouterControlState>,
    pageState: MutableState<ControlPage>,
    enabled: Boolean,
): MutableState<Boolean> {
    val state by stateState
    val page by pageState
    val waitingForAbout = page == ControlPage.ABOUT && enabled &&
        state.stage in setOf(RouterControlStage.CONNECTING, RouterControlStage.CONNECTED)
    val aboutLoadingState = remember(page, state.selectedRouterId, state.stage, waitingForAbout) {
        mutableStateOf(waitingForAbout)
    }
    var aboutLoading by aboutLoadingState
    LaunchedEffect(page, state.selectedRouterId, state.stage, waitingForAbout) {
        if (waitingForAbout && state.stage == RouterControlStage.CONNECTED) {
            try { coordinator.refreshRouterAbout() } finally { aboutLoading = false }
        }
    }
    return aboutLoadingState
}

@Composable
internal fun PollRouterServerJob(
    coordinator: RouterControlCoordinator,
    stateState: State<RouterControlState>,
    currentState: State<Boolean>,
) {
    val state by stateState
    val current by currentState
    LaunchedEffect(state.vpnServer.job?.jobId, state.stage) {
        val id = state.vpnServer.job?.jobId ?: return@LaunchedEffect
        while (currentCoroutineContext().isActive && current) {
            val latest = coordinator.state.value
            if (latest.vpnServer.job?.jobId != id || latest.vpnServer.job?.running != true || latest.stage != RouterControlStage.CONNECTED) break
            kotlinx.coroutines.delay(1000)
            coordinator.vpnServer.refreshJob()
        }
    }
}

@Composable
internal fun LeaveUnavailableClientPage(
    stateState: State<RouterControlState>,
    pageState: MutableState<ControlPage>,
    targetState: MutableState<RouterActionTarget?>,
) {
    val state by stateState
    var page by pageState
    var target by targetState
    LaunchedEffect(state.snapshot, page) {
        val showsRemoteClient = page == ControlPage.CLIENTS || page == ControlPage.PROFILE && target?.remote == true
        if (routerVpnServerEnabled(state.snapshot) == false && showsRemoteClient) {
            page = ControlPage.HUB
            target = null
        }
    }
}

@Composable
internal fun RouterControlInteractions.DiscoverSelectedRouter(
    requestAccess: ((() -> Unit) -> Unit),
    enabled: Boolean,
    networkGenerationState: State<Long>,
    scope: CoroutineScope,
    lifecycle: Lifecycle,
    openedState: MutableState<Boolean>,
    discoveryPendingState: MutableState<Boolean>,
    discoveryAttemptState: MutableState<Int>,
    discoveryTokenState: MutableState<Long>,
    consumedDiscoveryAttemptState: MutableState<Int>,
) {
    val networkGeneration by networkGenerationState
    var opened by openedState
    var discoveryPending by discoveryPendingState
    val discoveryAttempt by discoveryAttemptState
    var discoveryToken by discoveryTokenState
    var consumedDiscoveryAttempt by consumedDiscoveryAttemptState
    LaunchedEffect(coordinator, enabled, discoveryAttempt, networkGeneration) {
        val token = ++discoveryToken
        if (!enabled) {
            discoveryPending = false
            coordinator.close()
            return@LaunchedEffect
        }
        discoveryPending = true
        val forceLocal = discoveryAttempt > consumedDiscoveryAttempt
        consumedDiscoveryAttempt = discoveryAttempt
        val access = coordinator.prepareDiscovery(forceLocal)
        if (!access.canDiscover) {
            discoveryPending = false
            opened = true
            return@LaunchedEffect
        }
        discoveryPending = true
        val settled = CompletableDeferred<Unit>()
        var task: Job? = null
        var live = true
        try {
            requestAccess {
                val acceptsAccess = live && current && scope.isActive
                if (acceptsAccess && token == discoveryToken && task == null) {
                    task = scope.launch {
                        try {
                            coordinator.openUserManagement {
                                current && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                            }
                        } finally { settled.complete(Unit) }
                    }
                }
            }
            val completed = withTimeoutOrNull(45_000) {
                settled.await()
                true
            } == true
            if (token == discoveryToken && current) {
                if (!completed) coordinator.close()
                opened = true
            }
        } finally {
            live = false
            task?.cancel()
            settled.cancel()
            if (token == discoveryToken) discoveryPending = false
        }
    }
}

@Composable
internal fun RouterControlInteractions.LoadRouterDevices(
    requestAccess: ((() -> Unit) -> Unit),
    enabled: Boolean,
    scope: CoroutineScope,
    pageState: MutableState<ControlPage>,
    deviceList: RouterDeviceListState,
) {
    val page by pageState
    val devicesExpanded by deviceList.expanded
    var devicesPending by deviceList.pending
    var devicesFailed by deviceList.failed
    val devicesAttempt by deviceList.attempt
    val devicesOwner by deviceList.owner
    var devicesToken by deviceList.token
    LaunchedEffect(coordinator, enabled, devicesAttempt, state.selectedRouterId, devicesExpanded, page) {
        val token = ++devicesToken
        val selected = devicesOwner
        if (!enabled || page != ControlPage.ROUTER_VPN || !devicesExpanded) return@LaunchedEffect
        if (devicesAttempt == 0 || selected == null || selected != state.selectedRouterId) return@LaunchedEffect
        devicesPending = true
        devicesFailed = false
        refreshSelectedDevices(requestAccess, scope, selected, token, deviceList)
    }
}

@Composable
internal fun RouterControlInteractions.ResetSelectedRouterPages(
    pageState: MutableState<ControlPage>,
    settingsRouterRequestedState: MutableState<String?>,
    deviceList: RouterDeviceListState,
    profilesExpandedState: MutableState<Boolean>,
    clientsListState: LazyListState,
    enginesListState: LazyListState,
    engineSelectionState: MutableState<Set<RouterInstallProtocol>>,
    notifiedEngineJobState: MutableState<String?>,
    dashboard: () -> Unit,
) {
    var page by pageState
    val settingsRouterRequested by settingsRouterRequestedState
    var devicesExpanded by deviceList.expanded
    var profilesExpanded by profilesExpandedState
    var engineSelection by engineSelectionState
    var notifiedEngineJob by notifiedEngineJobState
    var devicesPending by deviceList.pending
    var devicesFailed by deviceList.failed
    var devicesOwner by deviceList.owner
    LaunchedEffect(state.selectedRouterId) {
        val openSettings = settingsRouterRequested == state.selectedRouterId && state.selectedRouterId != null
        dashboard()
        if (openSettings) page = ControlPage.SETTINGS
        devicesExpanded = false
        devicesPending = false
        devicesFailed = false
        devicesOwner = null
        profilesExpanded = false
        clientsListState.scrollToItem(0)
        enginesListState.scrollToItem(0)
        engineSelection = emptySet()
        notifiedEngineJob = null
    }
}

@Composable
internal fun RouterControlInteractions.ShowRouterAccessFailure(
    resources: Resources,
    notices: GuardRouterNotices,
) {
    LaunchedEffect(state.error, state.entryAccess) {
        val cause = if (state.entryAccess == com.foxhole.guard.router.RouterManagementAccess.VPN_ACTIVE) "VPN_ACTIVE" else state.error?.name
        if (!coordinator.uiNotices.claim("connection", cause)) return@LaunchedEffect
        if (state.error == RouterWizardError.VPN_ACTIVE ||
            state.entryAccess == com.foxhole.guard.router.RouterManagementAccess.VPN_ACTIVE
        ) {
            notices.show(resources.getString(R.string.router_management_disconnect_vpn), error = false)
        } else {
            state.error?.let {
                notices.show(
                    resources.getString(
                        if (state.stage == RouterControlStage.PAIRING_REQUIRED) {
                            R.string.guard_router_router_control_pairing_required
                        } else {
                            routerWizardErrorLabel(it)
                        },
                    ),
                    error = true
                )
            }
        }
    }
}

@Composable
internal fun RouterControlInteractions.ResolveRouterLandingPage(
    pageState: MutableState<ControlPage>,
    dashboard: () -> Unit,
) {
    val page by pageState
    LaunchedEffect(state.entryAccess, state.selectedRouterId, page) {
        if (state.preferences != null && state.managementAccessUnavailable &&
            page !in setOf(ControlPage.HUB, ControlPage.LOADING, ControlPage.UPDATES)
        ) {
            dashboard()
        }
    }
}

@Composable
internal fun RouterControlInteractions.ObserveRouterConnectionStage(
    pageState: MutableState<ControlPage>,
    dashboard: () -> Unit,
) {
    val page by pageState
    LaunchedEffect(state.stage) {
        if (state.stage in setOf(RouterControlStage.UNPAIRED, RouterControlStage.PAIRING_REQUIRED) &&
            page !in setOf(ControlPage.UPDATES)
        ) {
            dashboard()
        }
    }
}

@Composable
internal fun RouterControlInteractions.ReconcileRouterClientSelection(
    settledLandingState: MutableState<ControlPage?>,
    landingResolvedState: MutableState<Boolean>,
    pageState: MutableState<ControlPage>,
    dashboard: () -> Unit,
) {
    var settledLanding by settledLandingState
    var landingResolved by landingResolvedState
    val page by pageState
    LaunchedEffect(state.hasConfirmedDirectIp, state.snapshot != null, state.selectedRouterId) {
        if (state.snapshot != null || state.preferences?.publicIpConfirmed == true) {
            settledLanding = ControlPage.HUB
            if (!landingResolved && page == ControlPage.LOADING) {
                dashboard()
                landingResolved = true
            }
        }
    }
}

@Composable
internal fun RouterControlInteractions.OpenDiscoveredRouter(
    onUnpaired: () -> Unit,
    enabled: Boolean,
    unpairIdState: MutableState<String?>,
    openedState: MutableState<Boolean>,
    discoveryPendingState: MutableState<Boolean>,
) {
    var unpairId by unpairIdState
    val opened by openedState
    val discoveryPending by discoveryPendingState
    LaunchedEffect(coordinator, opened, enabled, state.stage, state.busy) {
        if (!opened || !enabled) return@LaunchedEffect
        if (!discoveryPending && state.hasNoPairedRouters) {
            val latest = coordinator.state.value
            if (latest.hasNoPairedRouters) {
                unpairId = null
                onUnpaired()
            }
        }
    }
}

@Composable
internal fun RouterControlInteractions.RefreshSelectedRouter(
    enabled: Boolean,
    openedState: MutableState<Boolean>,
) {
    val opened by openedState
    LaunchedEffect(coordinator, opened, enabled, state.selectedRouterId, state.stage) {
        if (!opened || !enabled || state.stage != RouterControlStage.CONNECTED) return@LaunchedEffect
        if (state.engines.supported == null && !state.updates.running) coordinator.engines.refresh()
    }
}

@Composable
internal fun RouterControlInteractions.RefreshVisibleRouterPage(
    enabled: Boolean,
    pageState: MutableState<ControlPage>,
    openedState: MutableState<Boolean>,
) {
    val page by pageState
    val opened by openedState
    LaunchedEffect(coordinator, opened, enabled, state.selectedRouterId, page) {
        if (!opened || !enabled || page != ControlPage.SETTINGS) return@LaunchedEffect
        if (coordinator.state.value.updates.supported == null && coordinator.state.value.stage == RouterControlStage.CONNECTED
        ) {
            coordinator.packageUpdates.refresh(statusOnly = true)
        }
    }
}

@Composable
internal fun RouterControlInteractions.ObserveRouterRuntime(
    enabled: Boolean,
    pageState: MutableState<ControlPage>,
    lifecycle: Lifecycle,
    desiredRuntimeProfile: String?,
) {
    val page by pageState
    LaunchedEffect(
        coordinator,
        enabled,
        state.selectedRouterId,
        page,
        desiredRuntimeProfile,
        state.snapshot?.connected,
        state.stage
    ) {
        val routerId = state.selectedRouterId
        if (!enabled || !page.isHubPage || routerId == null) return@LaunchedEffect
        if (desiredRuntimeProfile == null || !state.waitingForTunnel
        ) {
            return@LaunchedEffect
        }
        var attempts = 0
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (attempts < 15 && currentCoroutineContext().isActive) {
                delay(1000)
                val latest = coordinator.state.value
                if (latest.selectedRouterId != routerId || latest.snapshot?.desiredServerId != desiredRuntimeProfile ||
                    !latest.waitingForTunnel
                ) {
                    return@repeatOnLifecycle
                }
                attempts++
                if (!latest.busy) coordinator.tunnel.refreshRuntimeStatus()
            }
        }
    }
}

@Composable
internal fun RouterControlInteractions.PollRouterPackageUpdates(
    enabled: Boolean,
    pageState: MutableState<ControlPage>,
    lifecycle: Lifecycle,
    updatePollBudget: RouterUpdatePollBudget,
) {
    val page by pageState
    LaunchedEffect(coordinator, page, enabled, state.selectedRouterId, state.updates.pollEpoch) {
        if (enabled && page == ControlPage.UPDATES && state.updates.pollEpoch > 0) {
            val started = updatePollBudget.begin(android.os.SystemClock.elapsedRealtime())
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (currentCoroutineContext().isActive && android.os.SystemClock.elapsedRealtime() - started < 300_000L) {
                    if (!refreshWithinPollBudget(updatePollBudget)) break
                }
            }
        }
    }
}

@Composable
internal fun RouterControlInteractions.ShowEngineJobFailure(
    resources: Resources,
    notices: GuardRouterNotices,
) {
    LaunchedEffect(state.engines.failure, state.engines.job?.jobId) {
        state.engines.failure?.let { notices.show(resources.getString(routerEngineFailureLabel(it)), error = true) }
    }
}

@Composable
internal fun RouterControlInteractions.PollRouterEngineJob(
    enabled: Boolean,
    pageState: MutableState<ControlPage>,
    lifecycle: Lifecycle,
) {
    val page by pageState
    LaunchedEffect(page, state.engines.job?.jobId, enabled) {
        val id = state.engines.job?.jobId
        if (enabled && page == ControlPage.ENGINE_JOB && id != null) {
            lifecycle.repeatOnLifecycle(
                Lifecycle.State.STARTED
            ) {
                val started = android.os.SystemClock.elapsedRealtime()
                while (currentCoroutineContext().isActive && coordinator.state.value.engines.job?.takeIf {
                        it.jobId == id
                    }?.running == true &&
                    android.os.SystemClock.elapsedRealtime() - started < 300_000L
                ) {
                    delay(1500)
                    coordinator.engines.refreshJob(id)
                }
            }
        }
    }
}

@Composable
internal fun RouterControlInteractions.ShowRouterEngineResult(
    resources: Resources,
    notices: GuardRouterNotices,
    pageState: MutableState<ControlPage>,
    notifiedEngineJobState: MutableState<String?>,
) {
    val page by pageState
    var notifiedEngineJob by notifiedEngineJobState
    LaunchedEffect(page, state.engines.job?.jobId, state.engines.job?.state) {
        val job = state.engines.job
        if (page == ControlPage.ENGINE_JOB && job?.state == RouterEngineJobState.SUCCEEDED && notifiedEngineJob != job.jobId) {
            notifiedEngineJob = job.jobId
            notices.show(resources.getString(R.string.guard_router_router_engines_done))
        }
    }
}

@Composable
internal fun RouterControlInteractions.ClearStalePhonePicker(
    phonePicker: RouterPhonePickerState,
    pageState: MutableState<ControlPage>,
) {
    var page by pageState
    LaunchedEffect(state.selectedRouterId) {
        val pairing = phonePicker.catalog?.pairingId
        if (pairing != null && pairing != state.selectedRouterId) {
            phonePicker.cancel()
            if (page == ControlPage.PHONE_PROFILES) page = ControlPage.ROUTER_VPN
        }
    }
}

@Composable
internal fun RouterControlInteractions.VerifyRouterActionTarget(
    requestAccess: ((() -> Unit) -> Unit),
    enabled: Boolean,
    pageState: MutableState<ControlPage>,
    targetState: MutableState<RouterActionTarget?>,
    qrPendingState: MutableState<Boolean>,
    qrProfileState: MutableState<String?>,
) {
    val page by pageState
    val target by targetState
    var qrPending by qrPendingState
    var qrProfile by qrProfileState
    LaunchedEffect(coordinator, enabled, page, target, state.selectedRouterId) {
        val selected = target ?: return@LaunchedEffect
        val owner = state.selectedRouterId ?: return@LaunchedEffect
        if (!enabled || page != ControlPage.PROFILE || !selected.remote) return@LaunchedEffect
        val permission = CompletableDeferred<Unit>()
        qrPending = true
        try {
            requestAccess { permission.complete(Unit) }
            fun selectedProfileStillOpen(): Boolean =
                current && page == ControlPage.PROFILE && target == selected && coordinator.state.value.selectedRouterId == owner
            showAuthorizedProfile(selected.id, permission, ::selectedProfileStillOpen) { qrProfile = it }
        } finally {
            permission.cancel()
            if (page == ControlPage.PROFILE && target == selected && coordinator.state.value.selectedRouterId == owner) {
                qrPending = false
            }
        }
    }
}

private suspend fun RouterControlInteractions.refreshWithinPollBudget(updatePollBudget: RouterUpdatePollBudget): Boolean {
    if (coordinator.state.value.busy) {
        delay(250)
        return true
    }
    val next = updatePollBudget.next(coordinator.state.value, android.os.SystemClock.elapsedRealtime()) ?: return false
    delay(next.delayMs)
    try {
        withTimeout(
            next.timeoutMs
        ) {
            coordinator.packageUpdates.refresh(
                statusOnly = next.statusOnly
            )
        }
    } catch (_: TimeoutCancellationException) { return false }
    return true
}

private suspend fun RouterControlInteractions.refreshSelectedDevices(
    requestAccess: ((() -> Unit) -> Unit),
    scope: CoroutineScope,
    selected: String,
    token: Long,
    deviceList: RouterDeviceListState,
) {
    val settled = CompletableDeferred<Unit>()
    var task: Job? = null
    var live = true
    try {
        requestAccess {
            val acceptsAccess = live && current && scope.isActive && token == deviceList.token.value
            if (acceptsAccess && task == null && coordinator.state.value.selectedRouterId == selected
            ) {
                task = scope.launch {
                    try {
                        if (coordinator.state.value.controlsAvailable) coordinator.devices.refreshDevices()
                    } finally { settled.complete(Unit) }
                }
            }
        }
        val completed = kotlinx.coroutines.coroutineScope {
            launch { delay(1_000L) }
            withTimeoutOrNull(45_000) {
                settled.await()
                true
            } == true
        }
        if (token == deviceList.token.value && coordinator.state.value.selectedRouterId == selected) {
            deviceList.failed.value = !completed || !coordinator.state.value.lanDevicesLoaded
        }
    } finally {
        live = false
        task?.cancel()
        settled.cancel()
        if (token == deviceList.token.value) deviceList.pending.value = false
    }
}

private suspend fun RouterControlInteractions.showAuthorizedProfile(
    id: String,
    permission: CompletableDeferred<Unit>,
    stillOpen: () -> Boolean,
    show: (String) -> Unit,
) {
    withTimeoutOrNull(45_000) {
        permission.await()
        if (stillOpen()) {
            coordinator.profiles.showRemoteClient(id) { profile ->
                if (stillOpen()) {
                    show(profile)
                }
            }
        }
    }
}
