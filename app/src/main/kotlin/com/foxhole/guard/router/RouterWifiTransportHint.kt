package com.foxhole.guard.router

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast

// Legacy Android cannot expose the identity of this exact Network; certificate checks remain authoritative.
@ChecksSdkIntAtLeast(api = 29, lambda = 1)
internal inline fun routerWifiTransportHint(
    sdkInt: Int = Build.VERSION.SDK_INT,
    readHint: () -> String?,
): String? = if (sdkInt >= 29) readHint() else null

internal fun routerWifiHint(
    manager: android.net.ConnectivityManager,
    pairing: RouterPairing,
    network: android.net.Network
): String? = routerWifiTransportHint {
    try {
        val info = manager.getNetworkCapabilities(network)?.transportInfo as? android.net.wifi.WifiInfo
            ?: return@routerWifiTransportHint null
        routerWifiIdentityHash(pairing.credential, info.bssid, info.ssid)
    } catch (_: SecurityException) { null }
}
