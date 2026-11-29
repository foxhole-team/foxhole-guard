package com.foxhole.guard.router

import com.foxhole.core.network.requirePublicRemoteHost
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Locale

private val HOST_CHARACTERS = Regex("[a-z0-9.-]+")
private val HOST_LABEL = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
private val PAIRING_ID = Regex("pair-[a-f0-9]{32}")
private val LOCAL_SUFFIXES = setOf("local", "localhost", "lan", "onion", "invalid")
private val RESOLUTION_FIELDS = setOf("schema", "pairingId", "host", "addresses", "ttlMs", "checkedUptimeMs")

internal class RouterProviderResolution(val addresses: List<InetAddress>, val expiresAtElapsedMs: Long) {
    override fun toString(): String = "RouterProviderResolution"
}

internal fun routerProviderHostname(value: String): String {
    val host = value.lowercase(Locale.ROOT)
    host.requirePublicRemoteHost(resolveHost = false)
    require(host.length in 3..253 && host.contains('.') && host.matches(HOST_CHARACTERS))
    require(host.split('.').all { it.matches(HOST_LABEL) })
    require(host.substringAfterLast('.') !in LOCAL_SUFFIXES && routerPublicIpLiteral(host) == null)
    return host
}

internal fun parseRouterProviderResolution(
    value: JsonObject,
    expectedPair: String,
    expectedHost: String,
    currentRouterUptimeMs: Long,
    receivedAt: Long,
    requestDurationMs: Long
): RouterProviderResolution {
    if (value.keys != RESOLUTION_FIELDS || value.number("schema") != 1L) invalidResolution()
    if (value.text("pairingId") != expectedPair || value.text("host") != expectedHost) invalidResolution()
    if (!expectedPair.matches(PAIRING_ID) || routerProviderHostname(expectedHost) != expectedHost) invalidResolution()
    if (currentRouterUptimeMs !in 0..9007199254740991L || receivedAt < 0 || requestDurationMs !in 0..5000) invalidResolution()
    val ttl = value.checkedTtl(currentRouterUptimeMs)
    val addresses = value.publicAddresses()
    val remaining = (ttl - requestDurationMs).coerceAtLeast(0)
    if (receivedAt > Long.MAX_VALUE - remaining) invalidResolution()
    return RouterProviderResolution(addresses, receivedAt + remaining)
}

private fun invalidResolution(): Nothing = invalidRouterResponse()

private fun JsonObject.text(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: invalidResolution()

private fun JsonObject.number(key: String): Long =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: invalidResolution()

private fun JsonObject.checkedTtl(currentRouterUptimeMs: Long): Long {
    val ttl = number("ttlMs")
    val checked = number("checkedUptimeMs")
    val age = currentRouterUptimeMs - checked
    if (checked !in 0..9007199254740991L || ttl !in 0..60000) invalidResolution()
    if (age !in -1000..60000 || ttl > 60000 - age.coerceAtLeast(0)) invalidResolution()
    return ttl
}

private fun JsonObject.publicAddresses(): List<InetAddress> {
    val literals = (this["addresses"] as? JsonArray)?.map {
        (it as? JsonPrimitive)?.takeIf { item -> item.isString }?.contentOrNull ?: invalidResolution()
    } ?: invalidResolution()
    if (literals.size !in 1..8 || literals.distinct().size != literals.size) invalidResolution()
    return literals.map { address ->
        routerPublicIpLiteral(address)?.takeIf { it is Inet4Address && it.hostAddress == address } ?: invalidResolution()
    }
}
