package com.foxhole.guard.router

import com.foxhole.core.network.isPrivateOrLocalAddress
import java.net.InetAddress

internal fun routerPublicIpLiteral(value: String): InetAddress? {
    val host = value.removePrefix("[").removeSuffix("]")
    if (host.contains(':')) {
        if (!host.matches(Regex("[0-9a-fA-F:]+"))) return null
    } else {
        val fields = host.split('.')
        if (fields.size != 4 || !fields.all(::canonicalIpv4Octet)) return null
    }
    return runCatching { InetAddress.getByName(host) }.getOrNull()?.takeUnless { it.isPrivateOrLocalAddress() }
}

private fun canonicalIpv4Octet(field: String): Boolean {
    if (field.length !in 1..3 || !field.all(Char::isDigit)) return false
    return (field.length == 1 || field.first() != '0') && field.toInt() in 0..255
}
