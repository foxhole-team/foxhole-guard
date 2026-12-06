package com.foxhole.guard.router.ui

import android.content.res.Resources
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlPreferences
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.RouterCountryDirectConfirmation
import com.foxhole.guard.router.RouterEngineOperation
import com.foxhole.guard.router.RouterInstallProtocol
import com.foxhole.guard.router.RouterLanDevice
import com.foxhole.guard.router.RouterLanDeviceKind
import com.foxhole.guard.router.RouterUpdateAvailability
import com.foxhole.guard.router.RouterWizardError
import com.foxhole.guard.router.routerDisplayCountryCode
import com.foxhole.guard.router.routerLanDeviceKind
import com.foxhole.guard.router.routerVpnServerEnabled
import com.foxhole.guard.router.visibleRouterLanDevices
import com.foxhole.guard.ui.cli.components.CliButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.foxhole.guard.router.routerControlText as text

@Composable
private fun ControlHubFooter(state: RouterControlState, enabled: Boolean, onPair: () -> Unit, onRefresh: () -> Unit) {
    if (state.stage == RouterControlStage.PAIRING_REQUIRED) return
    val pair = state.stage == RouterControlStage.UNPAIRED && state.entryAccess?.canDiscover == true
    if (pair || state.stage != RouterControlStage.CONNECTED) {
        CliButton(
            label = stringResource(
                if (pair) R.string.guard_router_vpn_router_pair else R.string.guard_router_vpn_refresh
            ),
            onClick = if (pair) onPair else onRefresh,
            modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
            enabled = enabled && !state.busy,
            filled = false,
        )
    }
}

private val RouterManagementRowInset = 12.dp

@Composable
private fun RouterLanDeviceIcon(device: RouterLanDevice) {
    Icon(
        painterResource(
            when (routerLanDeviceKind(device.name)) {
                RouterLanDeviceKind.PHONE -> R.drawable.router_device_phone
                RouterLanDeviceKind.TABLET -> R.drawable.router_device_tablet
                RouterLanDeviceKind.COMPUTER -> R.drawable.router_device_computer
                RouterLanDeviceKind.UNKNOWN -> R.drawable.router_device_generic
            }
        ),
        null,
        Modifier.size(20.dp)
    )
}

@Composable
private fun RouterLanDeviceRow(
    state: RouterControlState,
    devicesExpanded: Boolean,
    onDevice: (String) -> Unit,
    device: RouterLanDevice,
    deviceRouteWidth: Dp,
    onDeviceRoute: (String, Boolean) -> Unit,
) {
    GuardRouterTableRow(
        Modifier
            .fillMaxWidth().combinedClickable(
                enabled = state.controlsAvailable && devicesExpanded,
                onClick = { onDevice(device.id) },
                onLongClick = { onDevice(device.id) }
            )
            .padding(horizontal = RouterManagementRowInset),
        compact = true
    ) {
        RouterLanDeviceIcon(device)
        Column(Modifier.weight(1f)) {
            Text(
                device.name.takeIf { it.isNotBlank() } ?: device.address,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                ),
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        Box(Modifier.widthIn(max = deviceRouteWidth)) {
            GuardRouterDeviceRouteDropdown(
                device.route,
                state.controlsAvailable && devicesExpanded
            ) { vpn ->
                onDeviceRoute(device.id, vpn)
            }
        }
    }
}

@Composable
private fun RouterLanDeviceSection(
    state: RouterControlState,
    devicesReady: Boolean,
    onRetryDevices: () -> Unit,
    devices: List<RouterLanDevice>,
    onDevice: (String) -> Unit,
    deviceRouteWidth: Dp,
    onDeviceRoute: (String, Boolean) -> Unit,
) {
    if (!devicesReady) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.guard_router_router_review_unavailable),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall
            )
            CliButton(
                label = stringResource(R.string.guard_router_vpn_refresh),
                onClick = onRetryDevices,
                enabled = !state.busy && !state.updates.running && !state.engines.running,
                filled = false
            )
        }
    } else if (devices.isEmpty()) {
        Text(
            stringResource(
                if (state.preferences?.hideOfflineDevices != false) {
                    R.string.guard_router_router_review_no_online_devices
                } else {
                    R.string.guard_router_router_review_no_devices
                }
            ),
            style = MaterialTheme.typography.bodySmall
        )
    }
    if (devicesReady) {
        devices.forEach { device ->
            androidx.compose.runtime.key(device.id) {
                RouterLanDeviceRow(
                    state,
                    true,
                    onDevice,
                    device,
                    deviceRouteWidth,
                    onDeviceRoute
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun ControlRouterSettings(
    state: RouterControlState,
    supportsHome: Boolean,
    updateAvailable: Boolean,
    onUpdates: () -> Unit,
    onCountry: (String, Boolean) -> Unit,
    onCountryDirect: (Boolean) -> Unit,
    onCountryAuto: () -> Unit,
    onGamesDirect: (String, Long, Boolean) -> Unit,
    onHome: (Boolean) -> Unit,
    onVpnServer: (Boolean) -> Unit,
    onAbout: () -> Unit,
    onUnpair: () -> Unit,
    onHomeVpnManagement: (Boolean) -> Unit,
) {
    val preferences = state.preferences
    var countryEnableRequested by remember(state.selectedRouterId) { mutableStateOf(false) }
    LaunchedEffect(state.controlsAvailable) {
        if (!state.controlsAvailable) countryEnableRequested = false
    }
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        val automatic = preferences?.countryAuto != false
        val directControl = com.foxhole.guard.router.routerCountryDirectControl(
            preferences,
            state.routerCountryCode,
            state.snapshot
        )
        val displayCountry = directControl.displayedCountry(preferences, state)
        com.foxhole.guard.ui.cli.components.CliToggleRow(
            label = stringResource(R.string.guard_router_router_review_local_traffic),
            checked = directControl.checked,
            enabled = state.controlsAvailable && (!directControl.checked || directControl.canChange),
            icon = R.drawable.lin_globe,
            minTouchHeight = 48.dp,
            onToggle = { checked ->
                if (checked && directControl.enableCode == null) {
                    countryEnableRequested = true
                } else {
                    onCountryDirect(checked)
                }
            },
            trailingContent = {
                GuardRouterCountryFlag(
                    displayCountry,
                    state.controlsAvailable,
                    onSelect = { code ->
                        val enable = countryEnableRequested || directControl.checked
                        countryEnableRequested = false
                        onCountry(code, enable)
                    },
                    autoSelected = automatic,
                    onAuto = if (countryEnableRequested) null else onCountryAuto,
                    selectionRequested = countryEnableRequested,
                    onSelectionDismiss = { countryEnableRequested = false }
                )
            },
        )
        HorizontalDivider()
        RouterGamesPolicyRow(state, directControl.checked, onGamesDirect)
        ControlSwitch(
            R.string.router_home_server,
            routerVpnServerEnabled(state.snapshot) == true,
            state.controlsAvailable && routerVpnServerEnabled(state.snapshot) != null,
            onVpnServer
        )
        HorizontalDivider()
        androidx.compose.animation.AnimatedVisibility(
            routerVpnServerEnabled(state.snapshot) == true,
            enter = androidx.compose.animation.expandVertically(GuardRouterSheetMotion.defaultSpatialSpec()) + androidx.compose.animation.fadeIn(GuardRouterSheetMotion.fastEffectsSpec()),
            exit = androidx.compose.animation.shrinkVertically(GuardRouterSheetMotion.defaultSpatialSpec()) + androidx.compose.animation.fadeOut(GuardRouterSheetMotion.fastEffectsSpec())
        ) {
            RouterHomeAccessOptions(preferences, state, onHomeVpnManagement, supportsHome, onHome)
        }
        // Temporarily hidden: router protocol settings. Keep engine management code for later qualification.
        /*
        HorizontalDivider()
        if (state.engines.supported == true) ControlNavigationRow(R.string.guard_router_router_engines_entry,
            R.drawable.lin_power, state.controlsAvailable, onEngines)
         */
        HorizontalDivider()
        ControlNavigationRow(
            R.string.router_package_update_screen,
            R.drawable.lin_restart,
            !state.busy && preferences != null,
            onUpdates,
            updateAvailable
        )
        ControlNavigationRow(R.string.router_about_title, R.drawable.lin_info, !state.busy, onAbout)
        ControlNavigationRow(
            R.string.router_pairing_remove,
            R.drawable.lin_trash,
            !state.busy && state.selectedRouterId != null,
            onUnpair
        )
    }
}

@Composable
private fun RouterHomeAccessOptions(
    preferences: RouterControlPreferences?,
    state: RouterControlState,
    onHomeVpnManagement: (Boolean) -> Unit,
    supportsHome: Boolean,
    onHome: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        ControlSwitch(
            R.string.guard_router_router_control_home_vpn,
            preferences?.homeVpnManagementEnabled == true,
            !state.busy && state.controlsAvailable && routerVpnServerEnabled(state.snapshot) == true && preferences?.publicIpConfirmed == true,
            onHomeVpnManagement
        )
        HorizontalDivider()
        ControlSwitch(
            R.string.router_smart_title,
            state.homeAutomationEffective,
            !state.busy && preferences != null && supportsHome && state.controlsAvailable && routerVpnServerEnabled(state.snapshot) == true &&
                preferences.homeVpnManagementEnabled && preferences.publicIpConfirmed,
            onHome
        )
        HorizontalDivider()
    }
}

@Composable
private fun ControlNavigationRow(
    label: Int,
    icon: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    updateAvailable: Boolean = false
) {
    com.foxhole.guard.ui.cli.components.CliActionRow(
        label = stringResource(label),
        onTap = onClick,
        icon = icon,
        enabled = enabled,
        attention = updateAvailable,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        iconSize = 16.dp,
        labelColor = if (icon == R.drawable.lin_trash) guardRouterDeleteColor() else androidx.compose.material3.LocalContentColor.current
    )
    HorizontalDivider()
}

@Composable
private fun ControlSwitch(label: Int, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val icon = when (label) {
        R.string.guard_router_router_control_vpn -> R.drawable.lin_power
        R.string.guard_router_router_control_enable -> R.drawable.lin_settings
        R.string.router_smart_title, R.string.guard_router_router_control_home_vpn -> R.drawable.lin_router
        R.string.router_home_server -> R.drawable.lin_globe
        R.string.router_games_direct -> R.drawable.lin_apps
        R.string.guard_router_router_control_hide_offline -> R.drawable.lin_eye_off
        else -> null
    }
    com.foxhole.guard.ui.cli.components.CliToggleRow(
        label = stringResource(label),
        checked = checked,
        icon = icon,
        onToggle = onChange,
        enabled = enabled,
        minTouchHeight = 48.dp
    )
}

@Composable
internal fun RouterControlInteractions.RouterOverviewPageContent(
    onPair: () -> Unit,
    enabled: Boolean,
    profileProbe: com.foxhole.guard.router.RouterProfileProbeState?,
    onRetryPairing: () -> Unit,
    pageState: MutableState<ControlPage>,
    retryDiscovery: () -> Unit,
    onRemovePairing: (String) -> Unit,
    management: @Composable (Boolean, Boolean) -> Unit,
    discovering: Boolean,
    discoveryReady: Boolean,
    chooseRouterProfile: () -> Unit,
    toggleRouterVpn: () -> Unit,
) {
    var page by pageState
    GuardRouterHub(
        state,
        enabled,
        discovering,
        chooseRouterProfile,
        toggleRouterVpn,
        scene = { modifier ->
            RouterHardwareDashboard(discovering, enabled && page == ControlPage.HUB, onRemovePairing, modifier)
        }
    ) {
        if (state.stage == RouterControlStage.PAIRING_REQUIRED || profileProbe?.error in setOf(RouterWizardError.PIN, RouterWizardError.IDENTITY)) {
            CliButton(
                label = stringResource(R.string.guard_router_router_profile_retry_pairing),
                onClick = onRetryPairing,
                enabled = enabled && !discovering && !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
                filled = false
            )
        } else if (discoveryReady || discovering) {
            management(state.remoteClientHubAvailable || discovering, enabled && discoveryReady && !state.busy)
        } else {
            ControlHubFooter(state, enabled && !discovering, onPair, retryDiscovery)
        }
    }
}

@Composable
internal fun RouterControlInteractions.RouterPhoneProfilesPageContent(
    enabled: Boolean,
    phonePicker: RouterPhonePickerState,
    pageState: MutableState<ControlPage>,
    openPhoneProfiles: () -> Unit,
    shownPage: ControlPage,
) {
    val page by pageState
    RouterPhoneProfilesContent(
        phonePicker,
        enabled && shownPage == page && state.controlsAvailable,
        openPhoneProfiles
    )
}

@Composable
internal fun RouterControlInteractions.RouterVpnPageContent(
    devicesPending: Boolean,
    devicesFailed: Boolean,
    requestDevices: () -> Unit,
    onDevice: (String) -> Unit,
) {
    val devices = visibleRouterLanDevices(state.lanDevices, state.preferences?.hideOfflineDevices != false)
    val ready = !devicesPending && !devicesFailed && !state.lanDevicesLoading && state.lanDevicesLoaded
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        RouterLanDeviceSection(
            state,
            ready,
            requestDevices,
            devices,
            onDevice,
            minOf(128.dp, LocalConfiguration.current.screenWidthDp.dp * 0.34f),
            onDeviceRoute = { id, vpn -> networkAction { coordinator.devices.setLanClient(id, vpn) } }
        )
    }
}

@Composable
internal fun RouterControlInteractions.RouterProtocolsPageContent(
    pageState: MutableState<ControlPage>,
    enginesListState: LazyListState,
    engineSelectionState: MutableState<Set<RouterInstallProtocol>>,
    canAct: Boolean,
    shownPage: ControlPage,
) {
    var page by pageState
    var engineSelection by engineSelectionState
    GuardRouterProtocolsList(
        state.engines,
        engineSelection,
        enginesListState,
        canAct && shownPage == page,
        onSelect = { engineSelection = it },
        onUpdate = { protocol ->
            networkAction {
                coordinator.engines.plan(RouterEngineOperation.UPDATE, setOf(protocol))
                if (coordinator.state.value.engines.plan != null) page = ControlPage.ENGINE_PLAN
            }
        },
        onRemove = { protocol ->
            networkAction {
                coordinator.engines.plan(RouterEngineOperation.REMOVE, setOf(protocol))
                if (coordinator.state.value.engines.plan != null) page = ControlPage.ENGINE_PLAN
            }
        },
        onShowJob = { page = ControlPage.ENGINE_JOB }
    )
}

@Composable
internal fun RouterControlInteractions.RouterSettingsPageContent(
    requestHomeEnable: ((() -> Unit) -> Unit),
    enabled: Boolean,
    updateAvailable: Boolean,
    scope: CoroutineScope,
    pageState: MutableState<ControlPage>,
    lifecycle: Lifecycle,
    countryConfirmationState: MutableState<RouterCountryDirectConfirmation?>,
    serverDialogs: RouterServerDialogs,
    serverPublicIpAckState: MutableState<Boolean>,
    removeRouter: (String) -> Unit,
    shownPage: ControlPage,
) {
    var page by pageState
    var countryConfirmation by countryConfirmationState
    var serverPublicIpAck by serverPublicIpAckState
    ControlRouterSettings(
        if (enabled && shownPage == page) {
            state
        } else {
            state.copy(
                busy = true
            )
        },
        coordinator.smartHomeAvailable,
        onCountry = { code, direct ->
            proposeRouterCountry(countryConfirmationState, code, direct)
        },
        onCountryDirect = { direct -> countryConfirmation = coordinator.routing.requestCountryDirectChange(direct) },
        onCountryAuto = { networkAction { coordinator.routing.setCountryAuto(true) } },
        onGamesDirect = { routerId, revision, checked ->
            networkAction { coordinator.routing.setGamesDirect(routerId, revision, checked) }
        },
        onHome = { value ->
            changeSmartHome(requestHomeEnable, scope, lifecycle, value)
        },
        onVpnServer = { value ->
            changeRemoteServer(serverDialogs, pageState, serverPublicIpAckState, value)
        },
        updateAvailable = updateAvailable,
        onUpdates = {
            openPairedUpdates(pageState)
        },
        onAbout = { page = ControlPage.ABOUT },
        onUnpair = { state.selectedRouterId?.let(removeRouter) },
        onHomeVpnManagement = { scope.launch { coordinator.home.setHomeVpnManagement(it) } },
    )
}

@Composable
internal fun RouterControlInteractions.RouterDevicePageContent(
    targetState: MutableState<RouterActionTarget?>,
    device: RouterLanDevice?,
    canAct: Boolean,
) {
    val target by targetState
    Text(
        device?.name?.takeIf { it.isNotBlank() } ?: device?.address.orEmpty(),
        style = MaterialTheme.typography.titleMedium
    )
    Text(
        stringResource(R.string.guard_router_router_review_current_route),
        style = MaterialTheme.typography.bodyMedium
    )
    GuardRouterDeviceRouteDropdown(device?.route, canAct && device != null) { vpn ->
        target?.let { selected -> networkAction { coordinator.devices.setLanClient(selected.id, vpn) } }
    }
    state.snapshot?.servers?.singleOrNull { it.text("id") == state.snapshot?.desiredServerId }?.text(
        "name"
    )?.let { name ->
        Text(
            stringResource(R.string.guard_router_router_review_active_profile, name),
            style = MaterialTheme.typography.bodySmall,
            color = LocalGuardRouterColors.current.muted
        )
    }
}

@Composable
internal fun RouterControlInteractions.RouterUpdatesPageContent(
    enabled: Boolean,
    checkingPackageState: MutableState<Boolean>,
    pageState: MutableState<ControlPage>,
    discoveryPendingState: MutableState<Boolean>,
    shownPage: ControlPage,
) {
    val checkingPackage by checkingPackageState
    val page by pageState
    val discoveryPending by discoveryPendingState
    GuardRouterPackageUpdates(
        state.updates,
        enabled && !discoveryPending && !state.busy &&
            state.stage == RouterControlStage.CONNECTED && shownPage == page,
        onAuto = { value -> networkAction { coordinator.packageUpdates.setAuto(value) } },
        checking = checkingPackage
    )
}

@Composable
internal fun RouterCreateClientPageContent(
    pageState: MutableState<ControlPage>,
    clientNameState: MutableState<String>,
    canAct: Boolean,
    shownPage: ControlPage,
) {
    val page by pageState
    var clientName by clientNameState
    Text(stringResource(R.string.guard_router_router_control_create_help))
    OutlinedTextField(
        clientName,
        onValueChange = { if (shownPage == page && it.toByteArray(Charsets.UTF_8).size <= 48) clientName = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        enabled = canAct && shownPage == page,
        label = { Text(stringResource(R.string.guard_router_router_review_profile_name)) }
    )
}

@Composable
internal fun RouterControlInteractions.RouterProfilePageContent(
    resources: Resources,
    notices: GuardRouterNotices,
    pageState: MutableState<ControlPage>,
    targetState: MutableState<RouterActionTarget?>,
    qrPendingState: MutableState<Boolean>,
    qrProfileState: MutableState<String?>,
    item: JsonObject?,
    canAct: Boolean,
    shownPage: ControlPage,
    actionsRow: @Composable () -> Unit,
) {
    val page by pageState
    val target by targetState
    val qrPending by qrPendingState
    val qrProfile by qrProfileState
    val owner = state.selectedRouterId
    val importing = remember(owner, target?.id) { mutableStateOf(false) }
    GuardRouterProfileManagementContent(
        item?.text("name").orEmpty(),
        "Hysteria2",
        qrProfile,
        qrPending,
        item?.get("provisioned") == JsonPrimitive(true),
        canAct && item != null && shownPage == page,
        importing = importing.value,
        actionsRow = actionsRow,
        onImport = {
            target?.let { selected ->
                networkAction {
                    val ownsProfile = page == ControlPage.PROFILE && selected == target
                    if (importing.value || !ownsProfile || owner != coordinator.state.value.selectedRouterId
                    ) {
                        return@networkAction
                    }
                    importing.value = true
                    try {
                        if (coordinator.profiles.importRemoteClient(selected.id)) {
                            notices.show(
                                resources.getString(
                                    R.string.guard_router_router_control_imported
                                )
                            )
                        }
                    } finally { importing.value = false }
                }
            }
        }
    )
}

private fun RouterControlInteractions.proposeRouterCountry(
    countryConfirmationBinding: MutableState<RouterCountryDirectConfirmation?>,
    code: String,
    direct: Boolean,
) {
    var countryConfirmation by countryConfirmationBinding
    val latest = coordinator.state.value
    val actual = com.foxhole.guard.router.routerCountryDirectControl(
        latest.preferences,
        latest.routerCountryCode,
        latest.snapshot
    )
    if (!direct && !actual.checked) {
        networkAction {
            coordinator.routing.setCountry(
                code,
                false
            )
        }
    } else {
        countryConfirmation = coordinator.routing.requestCountryDirectChange(direct, code)
    }
}

private fun RouterControlInteractions.changeSmartHome(
    requestHomeEnable: ((() -> Unit) -> Unit),
    scope: CoroutineScope,
    lifecycle: Lifecycle,
    value: Boolean,
) {
    val expectedRouter = state.selectedRouterId
    if (value) {
        requestHomeEnable {
            if (current && scope.isActive && coordinator.state.value.selectedRouterId == expectedRouter) {
                scope.launch {
                    coordinator.home.setSmartHome(
                        true
                    ) { current && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }
                }
            }
        }
    } else {
        scope.launch { coordinator.home.setSmartHome(false) }
    }
}

private fun RouterControlInteractions.changeRemoteServer(
    serverDialogs: RouterServerDialogs,
    pageBinding: MutableState<ControlPage>,
    serverPublicIpAckBinding: MutableState<Boolean>,
    value: Boolean,
) {
    var page by pageBinding
    var serverPublicIpAck by serverPublicIpAckBinding
    networkAction {
        if (value) {
            coordinator.vpnServer.preparePlan()
            if (current && coordinator.state.value.vpnServer.plan != null) {
                serverPublicIpAck = coordinator.state.value.preferences?.publicIpConfirmed == true
                page = ControlPage.HOME_SERVER
            }
        } else {
            // Disabling an installed server does not depend on a downloadable catalog.
            // The optional plan is needed only for removing its installed component.
            serverDialogs.serverRemoveComponent = false
            serverDialogs.serverDisableRevision = coordinator.state.value.snapshot?.revision
            serverDialogs.serverDisableConfirmation = true
        }
    }
}

private fun RouterControlInteractions.openPairedUpdates(
    pageBinding: MutableState<ControlPage>,
) {
    var page by pageBinding
    page = ControlPage.UPDATES
    networkAction {
        coordinator.packageUpdates.refresh(statusOnly = true)
        val update = coordinator.state.value.updates
        val canRefresh = update.canCheck && !update.requiresVpnStop
        if (canRefresh && update.status?.availability == RouterUpdateAvailability.AVAILABLE && update.status.deviceDownloadRequired == false
        ) {
            coordinator.packageUpdates.refresh()
        }
    }
}

private fun com.foxhole.guard.router.RouterCountryDirectControl.displayedCountry(preferences: RouterControlPreferences?, state: RouterControlState): String =
    if (checked) {
        disableCode.orEmpty()
    } else {
        routerDisplayCountryCode(preferences, state.routerCountryCode, state.snapshot?.countries).orEmpty()
    }

@Composable
private fun RouterGamesPolicyRow(
    state: RouterControlState,
    countryDirect: Boolean,
    onGamesDirect: (String, Long, Boolean) -> Unit
) {
    val gamesDirect = state.snapshot?.gamesDirect
    val routerId = state.selectedRouterId
    if (countryDirect && gamesDirect != null && routerId != null) {
        val revision = requireNotNull(state.snapshot).revision
        ControlSwitch(
            R.string.router_games_direct,
            gamesDirect,
            state.controlsAvailable
        ) { checked -> onGamesDirect(routerId, revision, checked) }
        HorizontalDivider()
    }
}
