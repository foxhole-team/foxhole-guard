package com.foxhole.guard.router

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

internal fun ConnectivityManager.routerPhysicalNetwork(protectionHandle: Long?): Network? {
    val active = activeNetwork ?: return null
    val caps = getNetworkCapabilities(active) ?: return null
    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return active
    if (active.networkHandle != protectionHandle) return null
    val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    val cell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    return allNetworks.filter { network ->
        val c = getNetworkCapabilities(network) ?: return@filter false
        !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (
                (wifi || !cell) && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    (cell || !wifi) && c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                )
    }.singleOrNull()
}

internal fun ConnectivityManager.routerInternetTransport(network: Network): RouterSmartNetwork {
    val c = getNetworkCapabilities(network) ?: return RouterSmartNetwork.UNKNOWN
    if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
        return RouterSmartNetwork.UNKNOWN
    }
    val wifi = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    val mobile = c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    return when {
        wifi && !mobile -> RouterSmartNetwork.OTHER_WIFI
        mobile && !wifi -> RouterSmartNetwork.CELLULAR
        else -> RouterSmartNetwork.UNKNOWN
    }
}

internal fun ConnectivityManager.routerActiveUsesWifi(wifi: Network, profile: RouterConnectedProfile): Boolean {
    val active = activeNetwork ?: return false
    val capabilities = getNetworkCapabilities(active) ?: return false
    return if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
        active.networkHandle == profile.networkHandle && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    } else {
        active == wifi && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
internal fun ConnectivityManager.routerHasActiveVpn(): Boolean = allNetworks.any {
    getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
}

internal fun ConnectivityManager.routerNetworkChanges() = callbackFlow {
    fun callback() = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(Unit) }
        override fun onLost(network: Network) { trySend(Unit) }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(Unit) }
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) { trySend(Unit) }
    }
    val physical = callback()
    val default = callback()
    registerNetworkCallback(
        NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
        physical
    )
    registerDefaultNetworkCallback(default)
    trySend(Unit)
    awaitClose {
        unregisterNetworkCallback(physical)
        unregisterNetworkCallback(default)
    }
}.conflate()
