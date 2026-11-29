package com.foxhole.guard.router

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

internal fun interface RouterSocketProtection {
    fun protect(socket: Socket): Boolean
    fun isCurrent(socket: Socket): Boolean = true
}
internal class RouterVpnSocketUnavailable : IOException("router_vpn_socket_unavailable")

internal fun createRouterWifiSocket(
    vpnActive: () -> Boolean,
    protection: RouterSocketProtection?,
    bindWifi: (Socket) -> Unit,
    create: () -> Socket = ::Socket,
    sourceAddress: InetAddress? = null
): Socket {
    val socket = create()
    try {
        // Android protect(Socket) reads the existing file descriptor without creating it.
        if (!socket.isBound) socket.bind(InetSocketAddress(sourceAddress, 0))
        val protected = protection?.protect(socket) == true
        requireProtectionForActiveVpn(vpnActive(), protected)
        bindWifi(socket)
        if (protected && protection?.isCurrent(socket) != true) throw RouterVpnSocketUnavailable()
        requireProtectionForActiveVpn(vpnActive(), protected)
        return socket
    } catch (failure: Exception) {
        try { socket.close() } catch (_: IOException) {}
        throw failure
    }
}

private fun requireProtectionForActiveVpn(vpnActive: Boolean, protected: Boolean) {
    if (vpnActive && !protected) throw RouterVpnSocketUnavailable()
}
