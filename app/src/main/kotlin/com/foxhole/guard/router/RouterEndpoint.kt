package com.foxhole.guard.router

import kotlinx.serialization.Serializable
import java.net.InetAddress
import java.net.InetSocketAddress

@Serializable
internal data class RouterEndpoint(val address: String, val port: Int = 8443) {
    init { require(routerLanAddress(address) != null && port in 1..65535) }
    fun socketAddress(): InetSocketAddress = InetSocketAddress(requireNotNull(routerLanAddress(address)), port)
}

internal fun routerIpv4Octets(value: String): List<Int>? {
    val parts = value.split('.')
    if (parts.size != 4) return null
    return parts.map { part ->
        val leadingZero = part.length > 1 && part.startsWith('0')
        if (part.length !in 1..3 || leadingZero || part.any { it !in '0'..'9' }) return null
        part.toInt().takeIf { it <= 255 } ?: return null
    }
}

internal fun routerLanAddress(value: String): InetAddress? {
    val octets = routerIpv4Octets(value) ?: return null
    if (octets[3] == 0 || octets[3] == 255) return null
    val private = when (octets[0]) {
        10 -> true
        172 -> octets[1] in 16..31
        192 -> octets[1] == 168
        else -> false
    }
    if (!private) return null
    return InetAddress.getByAddress(octets.map(Int::toByte).toByteArray())
}

internal fun routerSubnetContains(local: InetAddress, destination: InetAddress, prefixLength: Int): Boolean {
    val left = local.address
    val right = destination.address
    if (left.size != 4 || right.size != 4 || prefixLength !in 8..30) return false
    for (bit in 0 until prefixLength) {
        val mask = 1 shl (7 - bit % 8)
        if ((left[bit / 8].toInt() and mask) != (right[bit / 8].toInt() and mask)) return false
    }
    return true
}
