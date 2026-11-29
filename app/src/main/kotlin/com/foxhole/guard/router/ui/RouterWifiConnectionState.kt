package com.foxhole.guard.router.ui

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterWifiConnection
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@Composable
internal fun rememberRouterWifiConnected(): State<Boolean> {
    val context = androidx.compose.ui.platform.LocalContext.current
    return produceState(false, context) {
        val manager = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        value = RouterWifiConnection.hasPhysicalWifi(manager)
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        routerNetworkEvents(manager, request).collect { value = RouterWifiConnection.hasPhysicalWifi(manager) }
    }
}

@Composable
internal fun rememberRouterMobileNetwork(observe: Boolean = true): Boolean {
    if (!observe) return false
    val context = androidx.compose.ui.platform.LocalContext.current
    val manager = remember(context) { requireNotNull(context.getSystemService(ConnectivityManager::class.java)) }
    fun mobile(): Boolean {
        if (RouterWifiConnection.hasPhysicalWifi(manager)) return false
        val active = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        if (active.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return true
        if (!active.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return false
        // Some VPNs do not advertise their transport. Require a single unambiguous physical transport.
        val physical = manager.allNetworks.mapNotNull(manager::getNetworkCapabilities).filter {
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        return physical.isNotEmpty() && physical.all { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
    }
    return produceState(remember(manager) { mobile() }, manager) {
        val request = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        routerNetworkEvents(manager, request).collect { value = mobile() }
    }.value
}

@Composable
internal fun rememberRouterNetworkGeneration(): State<Long> {
    val context = androidx.compose.ui.platform.LocalContext.current
    return produceState(0L, context) {
        val manager = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        val request = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        val graph = (context.applicationContext as? com.foxhole.guard.FoxholeApplication)?.appGraph
        val firewallChanges = if (graph == null) {
            flowOf(Unit)
        } else {
            combine(
                graph.connectionController.snapshot.map {
                    Triple(
                        it.state,
                        it.trafficMode,
                        it.profileId
                    )
                }.distinctUntilChanged(),
                graph.settingsRepository.settings.map { it.expert.firewallEnabled }.distinctUntilChanged(),
            ) { _, _ -> Unit }
        }
        var previous: String? = null
        combine(routerNetworkEvents(manager, request), firewallChanges) { _, _ -> Unit }.collect {
            val stamp = manager.allNetworks.mapNotNull { network ->
                val caps = manager.getNetworkCapabilities(network) ?: return@mapNotNull null
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
                val links = manager.getLinkProperties(network)
                "$network:${caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)}:${links?.interfaceName}:" +
                    links?.linkAddresses.orEmpty().map { it.toString() }.sorted().joinToString() + ":" +
                    links?.routes.orEmpty().map { it.toString() }.sorted().joinToString()
            }.sorted().joinToString("|")
            val revision = stamp + "|" + graph?.connectionController?.pairedFirewallTun()
            if (revision != previous) {
                previous = revision
                value++
            }
        }
    }
}

private fun routerNetworkEvents(manager: ConnectivityManager, request: NetworkRequest): Flow<Unit> = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(Unit) }
        override fun onLost(network: Network) { trySend(Unit) }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(Unit) }
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) { trySend(Unit) }
    }
    manager.registerNetworkCallback(request, callback)
    trySend(Unit)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.conflate()

@Composable
internal fun RouterFindBetaBadge() {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Text(
                stringResource(R.string.guard_router_beta_badge),
                Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}
