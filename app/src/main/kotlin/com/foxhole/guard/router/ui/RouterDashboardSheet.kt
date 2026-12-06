package com.foxhole.guard.router.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.router.routerControlText as text

@Composable
internal fun RouterDashboardSheet(
    title: Int,
    icon: Int,
    onDismiss: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    scrollable: Boolean = true,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    com.foxhole.guard.ui.cli.components.CliBottomSheet(
        onDismiss = onDismiss,
        title = stringResource(title),
        icon = icon,
        closeAction = com.foxhole.guard.ui.cli.components.CliSheetCloseAction(visible = false),
        trailing = trailing,
        contentScrollEnabled = scrollable,
        footerContent = footer,
        content = content
    )
}

internal val LocalRouterProfileExpanded = staticCompositionLocalOf { false }
internal val LocalRouterProfilePicker = staticCompositionLocalOf<@Composable (@Composable () -> Unit) -> Unit> {
    {
            anchor ->
        anchor()
    }
}

private fun RouterControlInteractions.canSelectProfile(displayed: RouterControlState): Boolean =
    current && displayed.controlsAvailable && !displayed.routerVpnStopPending

private fun RouterControlInteractions.withCurrentProfile(
    owner: String?,
    revision: Long?,
    dismiss: () -> Unit,
    action: () -> Unit,
) {
    val latest = coordinator.state.value
    if (canSelectProfile(latest) && latest.matchesRouter(owner, revision)) action() else dismiss()
}

@Composable
internal fun RouterControlInteractions.RouterProfilePicker(
    dialogs: RouterServerDialogs,
    enabled: Boolean,
    onAdd: (() -> Unit)?,
    anchor: @Composable () -> Unit,
) {
    val snapshot = state.snapshot
    val owner = state.selectedRouterId
    val revision = snapshot?.revision
    var held by remember(owner, revision) { mutableStateOf<String?>(null) }
    var switching by remember(owner, revision) { mutableStateOf<String?>(null) }
    val servers = snapshot?.servers.orEmpty()
    val ready = enabled && canSelectProfile(state)
    val dismiss = { dialogs.profileChooserOpen = false }
    RouterProfileMenu(
        open = dialogs.profileChooserOpen && held == null && switching == null,
        owner = owner,
        revision = revision,
        ready = ready,
        dismiss = dismiss,
        onAdd = onAdd,
        onHold = { held = it },
        onSwitch = { switching = it },
        anchor = anchor,
    )
    switching?.let { id ->
        SwitchRouterProfileConfirmation(
            id = id,
            owner = owner,
            revision = revision,
            ready = ready,
            dismiss = {
                switching = null
                dialogs.profileChooserOpen = true
            },
            applied = {
                switching = null
                dismiss()
            },
        )
    }
    val id = held ?: return
    val name = servers.firstOrNull { it.text("id") == id }?.text("name") ?: return
    HeldProfileActions(id, name, owner, revision, ready) {
        held = null
        dialogs.profileChooserOpen = true
    }
}

@Composable
private fun RouterControlInteractions.RouterProfileMenu(
    open: Boolean,
    owner: String?,
    revision: Long?,
    ready: Boolean,
    dismiss: () -> Unit,
    onAdd: (() -> Unit)?,
    onHold: (String) -> Unit,
    onSwitch: (String) -> Unit,
    anchor: @Composable () -> Unit,
) {
    val snapshot = state.snapshot
    com.foxhole.guard.ui.cli.components.CliProfileDropdown(open, dismiss, anchor) { afterHidden ->
        fun afterProfileSheet(action: () -> Unit) = afterHidden {
            withCurrentProfile(owner, revision, dismiss, action)
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RouterVpnProfileChoiceContent(
                snapshot?.servers.orEmpty(),
                state.selectedServerId ?: snapshot?.desiredServerId,
                ready,
                onHold = { id -> afterProfileSheet { onHold(id) } }
            ) { id ->
                afterProfileSheet {
                    if (snapshot?.connected == true && id != snapshot.desiredServerId) {
                        onSwitch(id)
                    } else {
                        coordinator.tunnel.selectServer(id)
                        dismiss()
                    }
                }
            }
            if (onAdd != null) {
                com.foxhole.guard.ui.cli.components.CliButton(
                    label = stringResource(R.string.router_transfer_add),
                    icon = R.drawable.lin_add,
                    onClick = { afterProfileSheet(onAdd) },
                    enabled = ready,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun RouterControlInteractions.SwitchRouterProfileConfirmation(
    id: String,
    owner: String?,
    revision: Long?,
    ready: Boolean,
    dismiss: () -> Unit,
    applied: () -> Unit,
) {
    val name = state.snapshot?.servers?.firstOrNull { it.text("id") == id }?.text("name").orEmpty()
    RouterConfirmationModal(
        R.string.router_choose_profile_title,
        R.string.router_switch_profile,
        enabled = ready,
        busy = state.busy,
        destructive = false,
        icon = R.drawable.lin_profiles,
        onDismiss = dismiss,
        onConfirm = {
            networkAction {
                val latest = coordinator.state.value
                if (current && latest.canSwitchProfile(owner, revision, id)) {
                    coordinator.tunnel.selectServer(id)
                    coordinator.tunnel.setVpn(true)
                    if (current && coordinator.state.value.error == null) applied()
                }
            }
        }
    ) { Text(name) }
}

private fun com.foxhole.guard.router.RouterControlState.canSwitchProfile(
    owner: String?,
    revision: Long?,
    id: String,
): Boolean {
    val profileExists = snapshot?.servers?.any { it.text("id") == id } == true
    return controlsAvailable && matchesRouter(owner, revision) && profileExists
}

@Composable
private fun RouterControlInteractions.HeldProfileActions(
    id: String,
    name: String,
    owner: String?,
    revision: Long?,
    ready: Boolean,
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    var removing by remember(id, owner, revision) { mutableStateOf(false) }
    fun ownsSelection() = current && revision != null && coordinator.state.value.matchesRouter(owner, revision)
    RouterDashboardSheet(
        R.string.router_server_profile_actions,
        R.drawable.lin_profiles,
        { dismiss() },
        footer = {
            GuardRouterProfileActionsFooter(
                ready,
                onShare = {
                    networkAction {
                        if (ownsSelection()) {
                            coordinator.profiles.showServer(
                                id
                            ) { shareGuardRouterProfile(context, it) }
                        }
                    }
                },
                onRemove = { removing = true }
            )
        }
    ) {
        Text(name, style = MaterialTheme.typography.titleMedium)
        val shape = CliRadius.shape
        Row(
            Modifier.align(Alignment.CenterHorizontally).clip(shape)
                .clickable(enabled = ready) {
                    networkAction { if (ownsSelection() && coordinator.profiles.importServer(id)) dismiss() }
                }.border(1.dp, MaterialTheme.colorScheme.outline, shape).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(R.drawable.lin_import), null, Modifier.size(15.dp))
            Text(stringResource(R.string.router_save_to_phone), style = MaterialTheme.typography.labelSmall)
        }
    }
    if (removing) {
        RouterConfirmationModal(
            R.string.guard_router_vpn_remove,
            R.string.guard_router_vpn_remove,
            enabled = ready,
            busy = state.busy,
            onDismiss = { removing = false },
            onConfirm = {
                networkAction {
                    if (revision != null && ownsSelection()) {
                        coordinator.profiles.removeServer(id, revision)
                        if (current && coordinator.state.value.error == null) {
                            removing = false
                            dismiss()
                        }
                    }
                }
            }
        ) { Text(stringResource(R.string.guard_router_router_control_remove_body, name)) }
    }
}

private fun com.foxhole.guard.router.RouterControlState.matchesRouter(id: String?, revision: Long?): Boolean =
    selectedRouterId == id && snapshot?.revision == revision
