package com.foxhole.guard.router.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.foxhole.guard.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun routerListButtonLabel(title: Int, loading: Boolean): String {
    return if (loading) {
        stringResource(R.string.router_list_loading).uppercase(LocalConfiguration.current.locales[0])
    } else {
        stringResource(title)
    }
}

internal suspend fun withRouterButtonLoading(refresh: suspend () -> Unit) = coroutineScope {
    launch { delay(500L) }
    refresh()
}

@Composable
internal fun RouterPagePresentation.RouterHubListButtons(showClients: Boolean, enabled: Boolean) {
    val interactions = panel.controlInteractions
    val owner = interactions.state.selectedRouterId
    val page by localMemory.navigation.page
    var opening by remember(owner, page, interactions.current) { mutableStateOf<ControlPage?>(null) }
    val destination = opening
    LaunchedEffect(owner, page, destination, interactions.current) {
        if (destination != null && owner != null) {
            try { openHubList(owner, destination) } finally { opening = null }
        }
    }
    GuardRouterHubManagementButtons(
        showClients = showClients,
        enabled = enabled,
        onVpn = { if (opening == null) opening = ControlPage.ROUTER_VPN },
        onClients = { if (opening == null) opening = ControlPage.CLIENTS },
        loading = opening,
    )
}

private fun RouterPagePresentation.ownsHub(owner: String): Boolean =
    panel.controlInteractions.current && localMemory.navigation.page.value.isHubPage &&
        panel.controlInteractions.coordinator.state.value.selectedRouterId == owner

private suspend fun RouterPagePresentation.openHubList(owner: String, destination: ControlPage) {
    if (!ownsHub(owner)) return
    val permission = CompletableDeferred<Unit>()
    entry.requestAccess { permission.complete(Unit) }
    val granted = withTimeoutOrNull(45_000L) { permission.await() } != null
    if (!granted || !ownsHub(owner)) return
    val interactions = panel.controlInteractions
    withRouterButtonLoading {
        if (destination == ControlPage.ROUTER_VPN) {
            interactions.coordinator.devices.refreshDevices(indicateBusy = false)
            if (ownsHub(owner)) {
                localMemory.devices.owner.value = owner
                localMemory.devices.pending.value = false
                localMemory.devices.failed.value = !interactions.coordinator.state.value.lanDevicesLoaded
            }
        } else {
            interactions.refreshOwnedClientList()
        }
    }
    val available = destination != ControlPage.CLIENTS || interactions.coordinator.state.value.remoteClientHubAvailable
    if (ownsHub(owner) && available) localMemory.navigation.page.value = destination
}
