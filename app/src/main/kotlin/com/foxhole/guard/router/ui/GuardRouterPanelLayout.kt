package com.foxhole.guard.router.ui

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlCoordinator
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.RouterWizardError
import com.foxhole.guard.ui.cli.components.CliButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import com.foxhole.guard.router.routerControlText as text
import com.foxhole.guard.ui.motion.SheetIconButton as IconButton

private fun RouterControlState.needsPairingRecovery(error: RouterWizardError?): Boolean =
    stage != RouterControlStage.CONNECTED &&
        (stage == RouterControlStage.PAIRING_REQUIRED || error == RouterWizardError.PIN || error == RouterWizardError.IDENTITY)

@Composable
private fun ControlClientDetails(item: JsonObject?) {
    Text(item?.text("name").orEmpty(), style = MaterialTheme.typography.titleMedium)
    Text(item?.text("endpoint").orEmpty(), style = MaterialTheme.typography.bodyMedium)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ControlClients(
    state: RouterControlState,
    enabled: Boolean,
    listState: LazyListState,
    onViewClient: (String) -> Unit,
    onClientActions: (String) -> Unit
) {
    val clients = state.snapshot?.clients.orEmpty()
    val stackedStatus = LocalConfiguration.current.screenWidthDp <= 360 || LocalDensity.current.fontScale > 1.3f
    LazyColumn(Modifier.fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(0.dp)) {
        item {
            if (!state.controlsAvailable && !state.busy) {
                Text(
                    stringResource(
                        if (state.stage == RouterControlStage.DISABLED) R.string.guard_router_router_review_control_disabled else R.string.guard_router_router_review_unavailable
                    )
                )
            }
            if (state.clientCreationNeedsSetup) {
                Text(
                    stringResource(R.string.guard_router_router_control_client_template),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (clients.isEmpty() && state.stage == RouterControlStage.CONNECTED && state.snapshot != null) {
            item {
                Text(
                    stringResource(R.string.guard_router_router_review_no_clients),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        items(clients, key = { "remote:" + it.text("id") }) { client ->
            val id = client.text("id").orEmpty()
            val online = state.remoteClients.singleOrNull { it.id == id }?.online
            GuardRouterTableRow(
                Modifier.animateItem(
                    fadeInSpec = null,
                    fadeOutSpec = null,
                    placementSpec = GuardRouterSheetMotion.defaultSpatialSpec()
                )
                    .fillMaxWidth().heightIn(min = 60.dp).combinedClickable(
                        enabled = enabled,
                        onClick = { onViewClient(id) },
                        onLongClick = { onClientActions(id) }
                    )
            ) {
                Icon(painterResource(R.drawable.lin_profiles), null, Modifier.size(20.dp))
                val status = stringResource(
                    when (online) {
                        true -> R.string.guard_router_router_review_online
                        false -> R.string.guard_router_router_review_offline
                        null -> R.string.guard_router_router_review_status_unknown
                    }
                )
                Column(Modifier.weight(1f)) {
                    Text(client.text("name").orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    if (stackedStatus) {
                        Text(
                            status,
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalGuardRouterColors.current.muted
                        )
                    }
                }
                if (!stackedStatus) {
                    Text(
                        status,
                        Modifier.widthIn(max = 112.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalGuardRouterColors.current.muted,
                        textAlign = TextAlign.End
                    )
                }
                Icon(painterResource(R.drawable.lin_arrow_right), null, Modifier.size(20.dp))
            }
            HorizontalDivider()
        }
    }
}

internal class RouterManagementEntry(
    val onPair: () -> Unit,
    val requestAccess: ((() -> Unit) -> Unit),
    val requestHomeEnable: ((() -> Unit) -> Unit),
    val enabled: Boolean,
    val onAddRouter: () -> Unit,
    val profileProbe: com.foxhole.guard.router.RouterProfileProbeState?,
    val canInstallRouter: Boolean,
    val canInspectRouter: Boolean,
    val onRetryPairing: () -> Unit,
)

internal class RouterPanelEnvironment(
    val stateState: State<RouterControlState>,
    val scope: CoroutineScope,
    val resources: Resources,
    val context: Context,
    val notices: GuardRouterNotices,
    val currentState: State<Boolean>,
    val lifecycle: Lifecycle,
    val controlInteractions: RouterControlInteractions,
)

internal class RouterPaneNavigation(
    val rootPage: Boolean,
    val hubHeader: Boolean,
    val localSettings: Boolean,
    val compactMessage: Int?,
    val title: Int,
)

internal class RouterPaneProfiles(
    val phoneProfileRequests: List<com.foxhole.guard.router.RouterPhoneTransferRequest>,
    val exportPhoneProfile: (
        suspend (
            com.foxhole.guard.router.RouterPhoneTransferRequest
        ) -> com.foxhole.guard.router.RouterProfileSelection?
    )?,
    val phonePicker: RouterPhonePickerState,
    val clientsListState: LazyListState,
)

internal class RouterPaneUpdates(
    val updateAvailable: Boolean,
    val enginesListState: LazyListState,
    val serverPublicIpAckState: MutableState<Boolean>,
    val aboutLoadingState: MutableState<Boolean>,
)

internal class RouterPagePresentation(
    val pageActions: RouterPageActions,
    val history: RouterPaneHistory,
    val facts: RouterPageFacts,
    val mobileNetwork: Boolean,
    val localMemory: RouterPanelMemory,
    val selectionMemory: SelectedRouterMemory,
    val activationMemory: RouterDiscoveryVisibility,
    val entry: RouterManagementEntry,
    val panel: RouterPanelEnvironment,
    val navigation: RouterPaneNavigation,
    val profiles: RouterPaneProfiles,
    val updates: RouterPaneUpdates,
)

@Composable
private fun RouterPagePresentation.RouterHeaderNavigation() {
    val coordinator = panel.controlInteractions.coordinator
    val enabled = entry.enabled
    val state by panel.stateState
    val updateAvailable = updates.updateAvailable
    val current by panel.currentState
    var page by localMemory.navigation.page
    val discoveryPending by activationMemory.pending
    val rootPage = navigation.rootPage
    val hubHeader = navigation.hubHeader
    val localSettings = navigation.localSettings
    if (rootPage || hubHeader || localSettings) {
        GuardRouterAddonSettingsButton(
            enabled = enabled && (localSettings || state.canOpenHeaderRouterSettings(discoveryPending)),
            updateAvailable = updateAvailable,
            onRouterSettings = if (localSettings) {
                null
            } else {
                (
                    {
                        if (current && coordinator.state.value.canOpenHeaderRouterSettings(discoveryPending)) page = ControlPage.SETTINGS
                    }
                    )
            },
        )
    }
}

@Composable
private fun RouterPagePresentation.RouterHeaderProfileTransfer(
    shownPage: ControlPage,
) {
    val enabled = entry.enabled
    val phoneProfileRequests = profiles.phoneProfileRequests
    val exportPhoneProfile = profiles.exportPhoneProfile
    val state by panel.stateState
    val openPhoneProfiles = history::openPhoneProfiles
    val rootPage = navigation.rootPage
    if (shownPage == ControlPage.ROUTER_VPN && exportPhoneProfile != null && phoneProfileRequests.isNotEmpty()) {
        IconButton(
            onClick = openPhoneProfiles,
            enabled = enabled && state.controlsAvailable && !state.engines.running,
            modifier = Modifier.size(48.dp).testTag("router-add-phone-profiles")
        ) {
            Icon(
                painterResource(if (rootPage) R.drawable.lin_profiles else R.drawable.lin_add),
                stringResource(R.string.router_transfer_add),
                Modifier.size(GuardRouterHeaderIconSize)
            )
        }
    }
}

@Composable
private fun RouterPagePresentation.RouterFooterPairingRecovery(
    shownPage: ControlPage,
) {
    val enabled = entry.enabled
    val profileProbe = entry.profileProbe
    val onRetryPairing = entry.onRetryPairing
    val state by panel.stateState
    val discoveryPending by activationMemory.pending
    if (!shownPage.isHubPage && !discoveryPending && state.needsPairingRecovery(profileProbe?.error)
    ) {
        Text(
            stringResource(R.string.guard_router_router_profile_probe_failed),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        CliButton(
            label = stringResource(R.string.guard_router_router_profile_retry_pairing),
            onClick = onRetryPairing,
            modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
            enabled = enabled && !discoveryPending && !state.busy,
            filled = false,
        )
    }
}

@Composable
private fun RouterPagePresentation.RouterHeaderSettings(
    shownPage: ControlPage,
) {
    val canInstallRouter = entry.canInstallRouter
    val canInspectRouter = entry.canInspectRouter
    val state by panel.stateState
    val target by localMemory.profiles.target
    val rootPage = navigation.rootPage
    val title = navigation.title
    if (rootPage && !state.managementAccessUnavailable) {
        if (shownPage != ControlPage.ROUTER_VPN) {
            GuardRouterHelpButton(
                R.string.help_router_title,
                R.string.guard_router_router_help_setup_pair,
                canInstallRouter = canInstallRouter,
                canInspectRouter = canInspectRouter,
                iconSize = GuardRouterHeaderIconSize
            )
        }
    } else if (!(shownPage == ControlPage.PROFILE && target?.remote == true) && shownPage !in setOf(ControlPage.ROUTER_VPN, ControlPage.CLIENTS, ControlPage.HOME_SERVER, ControlPage.ABOUT)) {
        GuardRouterHelpButton(
            title,
            if (shownPage in setOf(ControlPage.PROTOCOLS, ControlPage.ENGINE_PLAN, ControlPage.ENGINE_JOB)) {
                R.string.guard_router_router_engines_help
            } else if (shownPage == ControlPage.UPDATES) {
                R.string.guard_router_router_updates_scope
            } else if (shownPage == ControlPage.SETTINGS) {
                R.string.guard_router_router_review_settings_help
            } else if (shownPage == ControlPage.CREATE) {
                R.string.guard_router_router_control_create_help
            } else if (target?.remote == true) R.string.guard_router_router_control_clients_help else R.string.guard_router_router_control_vpn_help,
            iconSize = GuardRouterHeaderIconSize,
            helpContent = if (shownPage == ControlPage.SETTINGS) ({ RouterSettingsCombinedHelp() }) else null
        )
    }
}

@Composable
private fun RouterPagePresentation.RouterPageContent(
    shownPage: ControlPage,
) {
    if (navigation.compactMessage != null) {
        val local = panel.stateState.value.entryAccess == com.foxhole.guard.router.RouterManagementAccess.LOCAL
        RouterCompactNotice(
            paired = true,
            message = navigation.compactMessage,
            onRetry = if (local && entry.enabled && !panel.stateState.value.busy) pageActions::retryDiscovery else null
        ) { }
        return
    }
    RouterPageDetails(shownPage)
}

@Composable
private fun RouterPagePresentation.RouterPageHeaderActions(
    shownPage: ControlPage,
) {
    val enabled = entry.enabled
    val onAddRouter = entry.onAddRouter
    val state by panel.stateState
    val onMobile = mobileNetwork
    val phonePicker = profiles.phonePicker
    val discoveryPending by activationMemory.pending
    val openPhoneProfiles = history::openPhoneProfiles
    val rootPage = navigation.rootPage
    val localSettings = navigation.localSettings
    if (!localSettings) {
        RouterHeaderProfileTransfer(shownPage)
        if (shownPage == ControlPage.PHONE_PROFILES) {
            IconButton(
                onClick = openPhoneProfiles,
                enabled = enabled && !phonePicker.busy && state.controlsAvailable
            ) {
                Icon(
                    painterResource(R.drawable.lin_refresh),
                    stringResource(R.string.router_transfer_retry),
                    Modifier.size(GuardRouterHeaderIconSize)
                )
            }
        }
        if (shownPage == ControlPage.ROUTER_VPN) {
            GuardRouterHelpButton(
                R.string.guard_router_router_review_router_vpn,
                R.string.guard_router_router_control_vpn_help,
                iconSize = GuardRouterHeaderIconSize,
                helpContent = { RouterVpnCombinedHelp() }
            )
        }
        RouterHeaderSettings(shownPage)
    }
    if (rootPage && state.showAddRouter(onMobile)) {
        AddRouterHeaderButton(enabled && state.canAddRouter && !discoveryPending, onAddRouter)
    }
    if (shownPage.isHubPage && !onMobile) {
        RouterSavedPairingsAction(
            state,
            enabled && state.pairingsAvailable(discoveryPending)
        ) {
            localMemory.navigation.page.value = ControlPage.PAIRINGS
        }
    }
    RouterHeaderNavigation()
}

@Composable
private fun AddRouterHeaderButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = com.foxhole.guard.ui.cli.LocalCliColors.current
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp), enabled = enabled) {
        Icon(
            painterResource(R.drawable.lin_add),
            stringResource(R.string.guard_router_router_review_add_router),
            Modifier.size(GuardRouterHeaderIconSize),
            tint = if (enabled) colors.accent else colors.dim,
        )
    }
}

@Composable
private fun RouterPagePresentation.RouterPageFooter(
    shownPage: ControlPage,
) {
    // Transient recovery actions stay above the permanent dock-aligned navigation row.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RouterFooterPairingRecovery(shownPage)
        RouterFooterCommands(shownPage)
    }
}

@Composable
private fun RouterPagePresentation.RouterHomeNetworkSheet(devicePage: Boolean) {
    val state by panel.stateState
    val enabled = entry.enabled
    val close = { if (devicePage) localMemory.navigation.page.value = ControlPage.ROUTER_VPN else pageActions.dashboard() }
    androidx.compose.runtime.LaunchedEffect(panel.stateState.value.selectedRouterId, devicePage) {
        if (!devicePage) {
            localMemory.devices.expanded.value = true
            if (localMemory.devices.owner.value != state.selectedRouterId) pageActions.requestDevices()
        }
    }
    RouterDashboardSheet(
        title = if (devicePage) R.string.guard_router_router_review_device_routing else R.string.router_home_devices_sheet,
        icon = R.drawable.lin_router,
        onDismiss = close,
        scrollable = devicePage,
        trailing = if (devicePage) {
            null
        } else {
            (
                {
                    RouterOfflineFilter(state, enabled) { hidden ->
                        panel.scope.launch {
                            panel.controlInteractions.coordinator.home.setHideOfflineDevices(
                                hidden
                            )
                        }
                    }
                }
                )
        }
    ) {
        if (devicePage) {
            panel.controlInteractions.RouterDevicePageContent(
                localMemory.profiles.target,
                facts.device,
                facts.canAct
            )
        } else {
            panel.controlInteractions.RouterVpnPageContent(
                localMemory.devices.pending.value,
                localMemory.devices.failed.value,
                pageActions::requestDevices
            ) { id ->
                localMemory.profiles.target.value = RouterActionTarget(id, device = true)
                localMemory.navigation.page.value = ControlPage.DEVICE
            }
        }
    }
}

private val ROUTER_SETTINGS_SHEETS = setOf(
    ControlPage.SETTINGS,
    ControlPage.CLIENTS,
    ControlPage.ABOUT,
    ControlPage.UPDATES
)

@Composable
internal fun RouterPagePresentation.RouterManagementPageFrame() {
    val state by panel.stateState
    val page by localMemory.navigation.page
    val discovering = facts.discovering
    val rootPage = navigation.rootPage
    val compactMessage = navigation.compactMessage
    val title = navigation.title
    val homeNetwork = page == ControlPage.ROUTER_VPN || page == ControlPage.DEVICE
    val settingsOrClients = page in ROUTER_SETTINGS_SHEETS
    val sheetOpen = homeNetwork || settingsOrClients
    if (settingsOrClients) RouterSettingsOrClientsSheet(page, title)
    if (homeNetwork) RouterHomeNetworkSheet(page == ControlPage.DEVICE)
    GuardRouterPageFrame(
        if (sheetOpen || page == ControlPage.LOADING) ControlPage.HUB else page
    ) { shownPage ->
        GuardRouterSheetContent(
            if (sheetOpen) R.string.guard_router_router_review_management else title,
            R.drawable.lin_router,
            busy = rootPage && shownPage != ControlPage.CLIENTS && state.busy && !discovering,
            actions = {
                RouterPageHeaderActions(shownPage)
            },
            scrollable = compactMessage != null,
            footerTopPadding = if (shownPage.isHubPage) 0.dp else 16.dp,

            titleMaxLines = if (shownPage == ControlPage.UPDATES) 2 else 1,

            footer = if (compactMessage != null) {
                null
            } else {
                (
                    {
                        RouterPageFooter(shownPage)
                    }
                    )
            },
        ) {
            RouterPageContent(shownPage)
        }
    }
}

private suspend fun RouterControlCoordinator.refreshDisplayedEngineJob() {
    val job = state.value.engines.job
    if (job?.running == true) {
        engines.refreshJob(
            job.jobId
        )
    } else {
        engines.refresh()
    }
}

@Composable
private fun RouterPagePresentation.RouterFooterCommands(shownPage: ControlPage) {
    when (shownPage) {
        ControlPage.ABOUT, ControlPage.PAIRINGS -> Unit
        ControlPage.HOME_SERVER -> panel.controlInteractions.RouterHomeServerFooterContent(
            localMemory.navigation.page,
            updates.serverPublicIpAckState
        )

        ControlPage.LOADING, ControlPage.HUB -> Unit
        ControlPage.PHONE_PROFILES -> RouterPhoneProfilesFooterContent(entry.requestAccess, entry.enabled, profiles.phonePicker, panel.resources, panel.notices, localMemory.navigation.page, localMemory.profiles.expanded, history::back, facts.canAct)
        ControlPage.ROUTER_VPN -> Unit
        ControlPage.CLIENTS -> panel.controlInteractions.RouterClientsFooterContent(
            localMemory.navigation.page,
            localMemory.profiles.clientName,
            facts.canAct,
            facts.clientsReady
        )
        ControlPage.SETTINGS -> Unit
        ControlPage.DEVICE -> Unit
        ControlPage.UPDATES -> panel.controlInteractions.RouterUpdatesFooterContent(
            entry.enabled,
            selectionMemory.checkingPackage,
            activationMemory.pending
        )
        ControlPage.PROTOCOLS -> panel.controlInteractions.RouterProtocolsFooterContent(
            localMemory.navigation.page,
            localMemory.engines.selection,
            facts.canAct
        )
        ControlPage.ENGINE_PLAN -> panel.controlInteractions.RouterEnginePlanFooterContent(
            localMemory.navigation.page,
            localMemory.engines.selection,
            facts.canAct
        )
        ControlPage.ENGINE_JOB -> CliButton(
            label = stringResource(R.string.guard_router_router_engines_check_status),
            onClick = {
                panel.controlInteractions.networkAction {
                    panel.controlInteractions.coordinator.refreshDisplayedEngineJob()
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
            enabled = facts.canAct,
            filled = false,
        )
        ControlPage.CREATE -> panel.controlInteractions.RouterCreateClientFooterContent(
            localMemory.navigation.page,
            localMemory.profiles.clientName,
            history::back,
            facts.canAct
        )
        ControlPage.PROFILE -> Unit
        ControlPage.ACTIONS -> panel.controlInteractions.RouterClientActionsFooterContent(
            panel.context,
            localMemory.profiles.target,
            localMemory.profiles.removalRevision,
            selectionMemory.removalTarget,
            facts.item,
            facts.canAct
        )
    }
}

@Composable
private fun RouterPagePresentation.RouterPageDetails(shownPage: ControlPage) {
    when (shownPage) {
        ControlPage.PAIRINGS -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            RouterSavedPairingsList(panel.stateState.value, entry.enabled, { id ->
                pageActions.dashboard()
                pageActions.selectRouter(id)
            }, pageActions::removeRouter)
        }
        ControlPage.ABOUT -> RouterAboutContent(panel.stateState.value, loading = updates.aboutLoadingState.value)
        ControlPage.HOME_SERVER -> RouterServerActionContent(
            panel.stateState.value,
            updates.serverPublicIpAckState.value,
            onPublicIpAck = { updates.serverPublicIpAckState.value = it },
            onReadStatus = {
                panel.controlInteractions.networkAction { panel.controlInteractions.coordinator.vpnServer.refreshJob() }
            }
        )

        ControlPage.LOADING, ControlPage.HUB -> panel.controlInteractions.RouterOverviewPageContent(
            entry.onPair,
            entry.enabled,
            entry.profileProbe,
            entry.onRetryPairing,
            localMemory.navigation.page,
            pageActions::retryDiscovery,
            pageActions::removeRouter,
            { show, available -> RouterHubListButtons(show, available) },
            facts.discovering,
            facts.discoveryReady,
            pageActions::chooseRouterProfile,
            pageActions::toggleRouterVpn,
        )
        ControlPage.PHONE_PROFILES -> panel.controlInteractions.RouterPhoneProfilesPageContent(
            entry.enabled,
            profiles.phonePicker,
            localMemory.navigation.page,
            history::openPhoneProfiles,
            shownPage
        )
        ControlPage.ROUTER_VPN -> Unit
        ControlPage.PROTOCOLS -> panel.controlInteractions.RouterProtocolsPageContent(
            localMemory.navigation.page,
            updates.enginesListState,
            localMemory.engines.selection,
            facts.canAct,
            shownPage
        )
        ControlPage.CLIENTS -> ControlClients(
            panel.stateState.value,
            facts.canAct && shownPage == localMemory.navigation.page.value,
            profiles.clientsListState,
            onViewClient = pageActions::openClient,
            onClientActions = pageActions::openClient
        )
        else -> Column(
            (if (shownPage == ControlPage.SETTINGS || shownPage == ControlPage.UPDATES) Modifier.fillMaxWidth() else Modifier.fillMaxSize()).verticalScroll(
                rememberScrollState()
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (shownPage) {
                ControlPage.SETTINGS -> panel.controlInteractions.RouterSettingsPageContent(entry.requestHomeEnable, entry.enabled, updates.updateAvailable, panel.scope, localMemory.navigation.page, panel.lifecycle, selectionMemory.countryConfirmation, selectionMemory.serverDialogs, updates.serverPublicIpAckState, pageActions::removeRouter, shownPage)
                ControlPage.DEVICE -> panel.controlInteractions.RouterDevicePageContent(
                    localMemory.profiles.target,
                    facts.device,
                    facts.canAct
                )
                ControlPage.UPDATES -> panel.controlInteractions.RouterUpdatesPageContent(
                    entry.enabled,
                    selectionMemory.checkingPackage,
                    localMemory.navigation.page,
                    activationMemory.pending,
                    shownPage
                )
                ControlPage.ENGINE_PLAN -> GuardRouterProtocolPlan(panel.stateState.value.engines.plan)
                ControlPage.ENGINE_JOB -> GuardRouterProtocolJob(panel.stateState.value.engines.job)
                ControlPage.CREATE -> RouterCreateClientPageContent(
                    localMemory.navigation.page,
                    localMemory.profiles.clientName,
                    facts.canAct,
                    shownPage
                )
                ControlPage.PROFILE -> panel.controlInteractions.RouterProfilePageContent(panel.resources, panel.notices, localMemory.navigation.page, localMemory.profiles.target, localMemory.profiles.qrPending, localMemory.profiles.qrProfile, facts.item, facts.canAct, shownPage) {
                    panel.controlInteractions.RouterClientActionsFooterContent(
                        panel.context,
                        localMemory.profiles.target,
                        localMemory.profiles.removalRevision,
                        selectionMemory.removalTarget,
                        facts.item,
                        facts.canAct
                    )
                }
                ControlPage.ACTIONS -> ControlClientDetails(facts.item)
                ControlPage.LOADING, ControlPage.HUB, ControlPage.PAIRINGS, ControlPage.ROUTER_VPN, ControlPage.CLIENTS, ControlPage.PROTOCOLS -> Unit
            }
        }
    }
}

@Composable
private fun RouterPagePresentation.RouterSettingsOrClientsSheet(page: ControlPage, title: Int) {
    val unpairId = selectionMemory.unpairId.value.takeIf { page == ControlPage.SETTINGS }
    val nested = unpairId != null || page in setOf(ControlPage.ABOUT, ControlPage.UPDATES)
    val busy = unpairId != null && panel.stateState.value.busy
    val back = {
        if (unpairId != null) selectionMemory.unpairId.value = null else history.back()
    }
    com.foxhole.guard.ui.cli.components.CliBottomSheet(
        onDismiss = {
            selectionMemory.unpairId.value = null
            pageActions.dashboard()
        },
        sheetGesturesEnabled = !busy,
        title = stringResource(if (unpairId != null) R.string.router_pairing_remove else title),
        icon = routerSettingsPageIcon(page, unpairId),
        contentScrollEnabled = false,
        trailing = {
            if (unpairId != null) {
                IconButton(onClick = back, enabled = !busy) {
                    Icon(
                        painterResource(R.drawable.lin_arrow_right),
                        stringResource(R.string.guard_router_router_review_back),
                        Modifier.size(GuardRouterHeaderIconSize).rotate(180f)
                    )
                }
            } else if (page != ControlPage.ABOUT) {
                RouterPageHeaderActions(page)
            }
        },
        footerContent = when {
            unpairId != null -> ({ UnpairSettingsAction(unpairId) })
            page == ControlPage.UPDATES || page == ControlPage.CLIENTS -> ({ RouterPageFooter(page) })
            else -> null
        }
    ) {
        androidx.activity.compose.BackHandler(enabled = nested) { if (!busy) back() }
        SettingsPageTransition(page, unpairId) {
            if (unpairId != null) {
                panel.controlInteractions.RouterUnpairDetails(unpairId, localMemory.profiles.deletePackage)
            } else {
                RouterPageDetails(page)
            }
        }
    }
}

@Composable
private fun SettingsPageTransition(page: ControlPage, unpairId: String?, content: @Composable () -> Unit) {
    androidx.compose.runtime.key(page, unpairId) {
        val opacity = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            opacity.animateTo(1f, GuardRouterSheetMotion.fastEffectsSpec())
        }
        Column(Modifier.fillMaxWidth().graphicsLayer { alpha = opacity.value }) { content() }
    }
}

private fun routerSettingsPageIcon(page: ControlPage, unpairId: String?): Int = when {
    unpairId != null -> R.drawable.lin_trash
    page == ControlPage.CLIENTS -> R.drawable.router_device_phone
    page == ControlPage.ABOUT -> R.drawable.lin_info
    page == ControlPage.UPDATES -> R.drawable.lin_update
    else -> R.drawable.lin_settings
}

@Composable
private fun RouterPagePresentation.UnpairSettingsAction(id: String) {
    val state = panel.stateState.value
    val deletePackage = localMemory.profiles.deletePackage
    CliButton(
        label = stringResource(R.string.router_pairing_remove),
        onClick = {
            panel.controlInteractions.unpairSelectedRouter(id, panel.scope, deletePackage) {
                selectionMemory.unpairId.value = null
                pageActions.dashboard()
            }
        },
        enabled = entry.enabled && !state.busy && state.savedRouters.any {
            it.id == id
        } && state.canRemovePairing(id, deletePackage.value),
        color = guardRouterDeleteColor(),
        filled = false,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    )
}
