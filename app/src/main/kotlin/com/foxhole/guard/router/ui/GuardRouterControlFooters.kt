package com.foxhole.guard.router.ui

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterEngineImpact
import com.foxhole.guard.router.RouterEngineOperation
import com.foxhole.guard.router.RouterInstallProtocol
import com.foxhole.guard.router.routerVpnServerEnabled
import com.foxhole.guard.ui.cli.components.CliButton
import kotlinx.serialization.json.JsonObject

@Composable
private fun ControlCreateFooter(
    enabled: Boolean,
    name: String,
    onCancel: () -> Unit,
    onCreate: () -> Unit,
    showCancel: Boolean = true
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showCancel) {
            CliButton(
                label = stringResource(R.string.guard_router_vpn_cancel),
                onClick = onCancel,
                modifier = Modifier.weight(1f).heightIn(min = GuardRouterActionHeight),
                enabled = enabled,
                filled = false,
            )
        }
        CliButton(
            label = stringResource(R.string.guard_router_router_control_create),
            onClick = onCreate,
            modifier = Modifier.weight(1f).heightIn(min = GuardRouterActionHeight),
            enabled = enabled && name.trim().isNotEmpty() && name.none(Char::isISOControl),
            icon = R.drawable.lin_add,
            filled = false,
        )
    }
}

@Composable
internal fun RouterControlInteractions.RouterHomeServerFooterContent(
    pageState: MutableState<ControlPage>,
    serverPublicIpAckState: MutableState<Boolean>,
) {
    var page by pageState
    val serverPublicIpAck by serverPublicIpAckState
    RouterServerActionFooter(
        state,
        serverPublicIpAck,
        onConfirm = {
            val expected = state.vpnServer.plan?.planSha256
            networkAction {
                val latest = coordinator.state.value
                val onServerPage = current && page == ControlPage.HOME_SERVER
                if (onServerPage && expected != null && latest.vpnServer.plan?.planSha256 == expected) {
                    coordinator.home.setPublicIpConfirmed(true)
                    if (current && page == ControlPage.HOME_SERVER) {
                        coordinator.vpnServer.setEnabled(
                            true
                        )
                    }
                    if (current && coordinator.state.value.vpnServer.job == null && routerVpnServerEnabled(coordinator.state.value.snapshot) == true) {
                        page = ControlPage.SETTINGS
                    }
                }
            }
        },
        onBack = { page = ControlPage.SETTINGS }
    )
}

@Composable
internal fun RouterPhoneProfilesFooterContent(
    requestAccess: ((() -> Unit) -> Unit),
    enabled: Boolean,
    phonePicker: RouterPhonePickerState,
    resources: Resources,
    notices: GuardRouterNotices,
    pageState: MutableState<ControlPage>,
    profilesExpandedState: MutableState<Boolean>,
    back: () -> Unit,
    canAct: Boolean,
) {
    var page by pageState
    var profilesExpanded by profilesExpandedState
    RouterPhoneProfilesFooter(
        enabled = enabled && !phonePicker.busy,
        sending = phonePicker.sending,
        canSave = canAct && phonePicker.current && phonePicker.selected.isNotEmpty(),
        onCancel = back,
        onSave = {
            phonePicker.save(requestAccess) { result ->
                if (result.complete) {
                    notices.show(
                        resources.getString(
                            R.string.router_transfer_done,
                            result.confirmedChoiceIds.size
                        )
                    )
                    profilesExpanded = true
                    page = ControlPage.ROUTER_VPN
                } else if (result.confirmedChoiceIds.isNotEmpty()) {
                    notices.show(
                        resources.getString(
                            R.string.router_transfer_partial,
                            result.confirmedChoiceIds.size,
                            result.requested
                        ),
                        error = true
                    )
                }
            }
        }
    )
}

@Composable
internal fun RouterControlInteractions.RouterClientsFooterContent(
    pageState: MutableState<ControlPage>,
    clientNameState: MutableState<String>,
    canAct: Boolean,
    clientsReady: Boolean,
) {
    var page by pageState
    var clientName by clientNameState
    if (clientsReady && state.hasConfirmedDirectIp) {
        CliButton(
            label = stringResource(R.string.guard_router_router_review_create_profile),
            onClick = {
                if (page == ControlPage.CLIENTS) {
                    clientName = ""
                    page = ControlPage.CREATE
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
            enabled = canAct && !state.clientCreationNeedsSetup,
            icon = R.drawable.lin_add,
            filled = false,
        )
    }
}

@Composable
internal fun RouterControlInteractions.RouterUpdatesFooterContent(
    enabled: Boolean,
    checkingPackageState: MutableState<Boolean>,
    discoveryPendingState: MutableState<Boolean>,
) {
    var checkingPackage by checkingPackageState
    val discoveryPending by discoveryPendingState
    GuardRouterPackageUpdateFooter(
        state.updates,
        enabled && !discoveryPending && !state.busy && state.preferences?.enabled == true && state.stage != RouterControlStage.PAIRING_REQUIRED,
        onCheck = {
            networkAction {
                if (!checkingPackage) {
                    checkingPackage = true
                    try { coordinator.packageUpdates.check() } finally { checkingPackage = false }
                }
            }
        },
        onApply = {
            state.updates.plan?.let { plan ->
                networkAction {
                    coordinator.packageUpdates.applyPlan(
                        plan.planId,
                        plan.planSha256
                    )
                }
            }
        },
        onRefresh = { networkAction { coordinator.packageUpdates.refresh() } },
        checking = checkingPackage
    )
}

@Composable
internal fun RouterControlInteractions.RouterProtocolsFooterContent(
    pageState: MutableState<ControlPage>,
    engineSelectionState: MutableState<Set<RouterInstallProtocol>>,
    canAct: Boolean,
) {
    var page by pageState
    val engineSelection by engineSelectionState
    if (engineSelection.isNotEmpty() && !state.engines.running) {
        CliButton(
            label = stringResource(R.string.guard_router_vpn_continue),
            onClick = {
                networkAction {
                    coordinator.engines.plan(RouterEngineOperation.ADD, engineSelection)
                    if (coordinator.state.value.engines.plan != null) page = ControlPage.ENGINE_PLAN
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
            enabled = canAct,
            filled = false,
        )
    } else {
        CliButton(
            label = stringResource(R.string.guard_router_router_engines_check_status),
            onClick = { networkAction { coordinator.engines.refresh() } },
            modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
            enabled = canAct,
            filled = false,
        )
    }
}

@Composable
internal fun RouterControlInteractions.RouterEnginePlanFooterContent(
    pageState: MutableState<ControlPage>,
    engineSelectionState: MutableState<Set<RouterInstallProtocol>>,
    canAct: Boolean,
) {
    var page by pageState
    var engineSelection by engineSelectionState
    val plan = state.engines.plan
    val apply: () -> Unit = {
        if (plan != null) {
            networkAction {
                coordinator.engines.applyPlan(plan.planId, plan.planSha256)
                if (coordinator.state.value.engines.job?.planId == plan.planId && coordinator.state.value.engines.failure == null && coordinator.state.value.error == null) {
                    engineSelection = emptySet()
                    page = ControlPage.ENGINE_JOB
                }
            }
        }
    }
    if (plan?.operation == RouterEngineOperation.REMOVE) {
        CliButton(
            label = stringResource(R.string.guard_router_vpn_remove),
            onClick = apply,
            modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
            enabled = canAct,
            color = guardRouterDeleteColor(),
            icon = R.drawable.lin_trash,
            filled = false,
        )
    } else {
        CliButton(
            label = stringResource(
                if (plan?.operation == RouterEngineOperation.ADD) {
                    R.string.guard_router_vpn_router_install
                } else if (plan?.impact == RouterEngineImpact.RECONNECT_REQUIRED) R.string.guard_router_router_engines_update_reconnect else R.string.guard_router_router_engines_update
            ),
            onClick = apply,
            modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
            enabled = canAct && plan != null,
            filled = false,
        )
    }
}

@Composable
internal fun RouterControlInteractions.RouterCreateClientFooterContent(
    pageState: MutableState<ControlPage>,
    clientNameState: MutableState<String>,
    back: () -> Unit,
    canAct: Boolean,
) {
    var page by pageState
    val clientName by clientNameState
    ControlCreateFooter(
        canAct && state.hasConfirmedDirectIp,
        clientName,
        showCancel = false,
        onCancel = back,
        onCreate = {
            networkAction {
                coordinator.profiles.createRemoteClient(clientName)
                if (coordinator.state.value.error == null) {
                    page = ControlPage.CLIENTS
                }
            }
        }
    )
}

@Composable
internal fun RouterControlInteractions.RouterClientActionsFooterContent(
    context: Context,
    targetState: MutableState<RouterActionTarget?>,
    removalRevisionState: MutableState<Long?>,
    removalTargetState: MutableState<RouterActionTarget?>,
    item: JsonObject?,
    canAct: Boolean,
) {
    val target by targetState
    var removalRevision by removalRevisionState
    var removalTarget by removalTargetState
    GuardRouterProfileActionsFooter(
        canAct && item != null,
        onShare = {
            target?.let { selected ->
                networkAction {
                    if (selected.remote) {
                        coordinator.profiles.showRemoteClient(
                            selected.id
                        ) { shareGuardRouterProfile(context, it) }
                    } else {
                        coordinator.profiles.showServer(
                            selected.id
                        ) { shareGuardRouterProfile(context, it) }
                    }
                }
            }
        },
        onRemove = {
            removalRevision = state.snapshot?.revision
            removalTarget = target
        }
    )
}
