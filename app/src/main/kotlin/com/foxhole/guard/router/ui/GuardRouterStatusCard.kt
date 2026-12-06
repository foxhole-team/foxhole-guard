package com.foxhole.guard.router.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.routerStatusPresentation
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.components.CliFlagIcon
import com.foxhole.guard.router.routerControlText as text

@Composable
internal fun RouterProfileButton(state: RouterControlState, enabled: Boolean, onClick: () -> Unit) {
    val servers = state.snapshot?.servers.orEmpty()
    val selected = servers.firstOrNull { it.text("id") == (state.selectedServerId ?: state.snapshot?.desiredServerId) }
    val label = selected?.text("name") ?: stringResource(R.string.router_choose_profile_title)
    LocalRouterProfilePicker.current {
        com.foxhole.guard.ui.cli.home.CliProfileChoiceButton(
            label = label,
            protocol = selected?.text("protocol"),
            ready = enabled && state.controlsAvailable,
            hasProfiles = servers.isNotEmpty(),
            expanded = LocalRouterProfileExpanded.current,
            showFrame = true,
            onClick = onClick
        )
    }
}

@Composable
internal fun RouterExclusionBadge(state: RouterControlState, enabled: Boolean, onClick: () -> Unit) {
    val status = routerStatusPresentation(state)
    val traffic = com.foxhole.guard.router.routerCountryDirectControl(
        state.preferences,
        state.routerCountryCode,
        state.snapshot
    )
    val style = MaterialTheme.typography.labelSmall
    val shape = RoundedCornerShape(CliRadius.control)
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.clip(shape).clickable(
                enabled = enabled && state.controlsAvailable && traffic.canChange,
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick
            )
                .border(1.dp, LocalGuardRouterColors.current.muted, shape).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(stringResource(R.string.router_exclusion_badge), style = style)
            if (status.countryCode != null) {
                CliFlagIcon(
                    countryCode = status.countryCode,
                    style = style,
                    modifier = Modifier.semantics { contentDescription = status.countryCode }
                )
            } else {
                Text(
                    stringResource(
                        if (status.localTraffic == false) {
                            R.string.router_status_local_off
                        } else {
                            R.string.guard_router_router_review_status_unknown
                        }
                    ),
                    style = style
                )
            }
        }
    }
}

@Composable
internal fun RouterHubConnectionStatus(state: RouterControlState, discovering: Boolean) {
    val connected = routerStatusPresentation(state).connected
    val vpnPending = state.stage == RouterControlStage.CONNECTED && state.vpnChange != null
    val connecting = discovering || state.stage == RouterControlStage.CONNECTING
    val value = when {
        connecting -> R.string.router_loader_connecting
        state.stage == RouterControlStage.OFFLINE || state.managementAccessUnavailable -> R.string.router_management_unavailable_title
        vpnPending -> R.string.router_vpn_updating_status
        connected == true -> R.string.router_status_connected
        connected == false -> R.string.router_status_disconnected
        else -> R.string.guard_router_router_review_status_unknown
    }
    val tint = when (value) {
        R.string.router_status_connected -> routerConnectColor()
        R.string.router_status_disconnected -> MaterialTheme.colorScheme.error
        else -> LocalGuardRouterColors.current.muted
    }
    RouterHubStatusLine(
        value,
        pending = value == R.string.router_vpn_updating_status || value == R.string.router_loader_connecting,
        tint = tint
    )
}
