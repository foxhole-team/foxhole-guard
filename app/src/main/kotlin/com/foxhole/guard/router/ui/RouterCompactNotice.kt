package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.RouterManagementAccess
import com.foxhole.guard.router.RouterWizardError
import com.foxhole.guard.ui.cli.CliSpacing

internal fun RouterControlState.compactAccessMessage(): Int? = when {
    managementAccessMobile -> R.string.router_management_unavailable_mobile
    managementAccessBlockedByVpn || (stage == RouterControlStage.OFFLINE && error == RouterWizardError.VPN_ACTIVE) ->
        R.string.router_management_unavailable_vpn
    stage == RouterControlStage.OFFLINE && entryAccess == RouterManagementAccess.LOCAL &&
        error in setOf(null, RouterWizardError.NETWORK, RouterWizardError.UNAVAILABLE) ->
        R.string.router_management_unavailable_title
    stage == RouterControlStage.OFFLINE && entryAccess == RouterManagementAccess.REMOTE ->
        R.string.router_management_unavailable_home_network
    preferences != null && (
        entryAccess == RouterManagementAccess.UNAVAILABLE ||
            stage == RouterControlStage.OFFLINE && error in setOf(
                null, RouterWizardError.NETWORK, RouterWizardError.UNAVAILABLE,
                RouterWizardError.WIFI, RouterWizardError.HOME_VPN
            )
        ) ->
        if (error == RouterWizardError.HOME_VPN) R.string.guard_router_vpn_router_error_home_vpn else R.string.router_management_unavailable_home_network
    else -> null
}

internal fun RouterControlState.canOpenHeaderRouterSettings(discovering: Boolean): Boolean =
    !discovering && !busy && !managementAccessUnavailable && preferences != null &&
        stage in setOf(RouterControlStage.CONNECTED, RouterControlStage.DISABLED, RouterControlStage.PAIRING_REQUIRED)

@Composable
internal fun rememberLocalRouterHeaderSettings(state: RouterControlState, discovering: Boolean): Boolean {
    val previous = remember(state.selectedRouterId) { mutableStateOf(false) }
    val local = when {
        state.managementAccessUnavailable -> true
        // prepareDiscovery may temporarily emit OFFLINE while checking a reachable pairing.
        discovering || state.stage == RouterControlStage.LOADING || state.stage == RouterControlStage.CONNECTING -> previous.value
        else -> state.stage == RouterControlStage.OFFLINE
    }
    SideEffect { previous.value = local }
    return local
}

@Composable
internal fun RouterCompactNotice(
    paired: Boolean,
    @androidx.annotation.StringRes message: Int,
    onRetry: (() -> Unit)? = null,
    selector: @Composable () -> Unit = {}
) {
    val mobile = message == R.string.router_management_unavailable_mobile || message == R.string.router_unpaired_mobile
    Column(
        Modifier.fillMaxWidth().padding(horizontal = CliSpacing.md, vertical = if (mobile) 8.dp else 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!mobile) selector()
        com.foxhole.guard.router.scene.RouterScene(
            if (mobile) "MOBILE" else "OFFLINE",
            null,
            null,
            null,
            Modifier.fillMaxWidth().height(if (mobile) 118.dp else 160.dp)
        )
        val networkStatus = message in setOf(
            R.string.router_management_unavailable_home_network,
            R.string.router_management_unavailable_mobile, R.string.router_management_unavailable_title
        )
        if (paired && !mobile) {
            RouterHubStatusLine(
                if (networkStatus) message else R.string.router_management_unavailable_title
            )
        }
        RouterNoticeAction(mobile, paired, onRetry)
        if (mobile || !paired || !networkStatus) {
            Text(
                stringResource(message),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun RouterNoticeAction(mobile: Boolean, paired: Boolean, onRetry: (() -> Unit)?) {
    if (onRetry != null) {
        com.foxhole.guard.ui.motion.SheetIconButton(onClick = onRetry, modifier = Modifier.size(48.dp)) {
            Icon(
                painterResource(R.drawable.lin_restart),
                stringResource(R.string.guard_router_vpn_refresh),
                Modifier.size(24.dp)
            )
        }
    } else if (!mobile) {
        Icon(
            painterResource(if (paired) R.drawable.lin_info else R.drawable.router_cellular_antenna),
            null,
            Modifier.size(if (paired) 36.dp else 24.dp)
        )
    }
}
