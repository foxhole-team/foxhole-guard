package com.foxhole.core.runtime

import com.foxhole.core.model.I2pAddressBookEntry
import java.util.Locale

fun buildI2pdConfLines(
    httpProxyPort: Int,
    socksPort: Int,
    relayTransitTraffic: Boolean = false,
    transitBandwidth: String = "L",
    transitTunnelsLimit: Int = 250,
    webConsolePort: Int = 0,
    webConsolePassword: String = "",
): List<String> = buildI2pdConfLines(
    httpProxyPort,
    socksPort,
    relayTransitTraffic,
    transitBandwidth,
    transitTunnelsLimit,
    webConsolePort,
    webConsolePassword,
    connectProxy = null,
)

internal fun buildI2pdConfLines(
    httpProxyPort: Int,
    socksPort: Int,
    relayTransitTraffic: Boolean = false,
    transitBandwidth: String = "L",
    transitTunnelsLimit: Int = 250,
    webConsolePort: Int = 0,
    webConsolePassword: String = "",
    connectProxy: I2pdConnectProxy?,
): List<String> =
    buildList {
        add("daemon = false")
        add("log = stdout")

        add("loglevel = info")
        add("ipv4 = true")
        add("ipv6 = false")

        add("notransit = ${!relayTransitTraffic}")

        add("bandwidth = $transitBandwidth")
        add("")
        add("[httpproxy]")
        add("enabled = true")
        add("address = 127.0.0.1")
        add("port = $httpProxyPort")
        add("addresshelper = true")
        add("outproxy =")
        add("")
        add("[socksproxy]")
        add("enabled = true")
        add("address = 127.0.0.1")
        add("port = $socksPort")
        add("")
        add("[sam]")
        add("enabled = false")
        add("")
        add("[bob]")
        add("enabled = false")
        add("")
        add("[i2cp]")
        add("enabled = false")
        add("")
        add("[i2pcontrol]")
        add("enabled = false")
        add("")
        add("[http]")
        if (webConsolePort > 0 && webConsolePassword.isNotEmpty()) {
            add("enabled = true")
            add("address = 127.0.0.1")
            add("port = $webConsolePort")
            add("auth = true")
            add("user = $I2PD_WEB_CONSOLE_USER")
            add("pass = ${webConsolePassword.filter(Char::isLetterOrDigit)}")
        } else {
            add("enabled = false")
        }
        add("")
        add("[upnp]")
        add("enabled = false")
        add("")
        add("[ntcp2]")
        add("enabled = true")
        if (connectProxy != null) {
            add("published = false")
            add(connectProxy.configLine())
        }
        add("")
        add("[ssu2]")
        add("enabled = ${connectProxy == null}")
        add("")
        if (connectProxy != null) {
            add("[reseed]")
            add(connectProxy.configLine())
            add("")
        }

        add("[limits]")
        add("transittunnels = ${transitTunnelsLimit.coerceIn(2, 25_000)}")
        add("")

        add("[addressbook]")
        add("defaulturl =")
        add("subscriptions =")
    }

fun i2pdConfKeys(lines: List<String>): List<String> {
    var section = ""
    return lines.mapNotNull { raw ->
        val line = raw.trim()
        when {
            line.isEmpty() || line.startsWith("#") -> null
            line.startsWith("[") && line.endsWith("]") -> {
                section = line.removeSurrounding("[", "]")
                null
            }
            else ->
                line.substringBefore('=').trim().takeIf(String::isNotEmpty)?.let { key ->
                    if (section.isEmpty()) key else "$section.$key"
                }
        }
    }
}

const val I2PD_SOCKS_PROXY_USER = "foxhole"

fun buildI2pdHostsLines(entries: List<I2pAddressBookEntry>): List<String> =
    entries
        .mapNotNull { entry ->
            val host = entry.host.sanitizeI2pAddressBookField().lowercase(Locale.ROOT)
            val destination = entry.destination.sanitizeI2pAddressBookField()
            if (host.isEmpty() || destination.isEmpty()) null else "$host=$destination"
        }
        .sorted()

private fun String.sanitizeI2pAddressBookField(): String =
    trim().filterNot { char -> char == '\n' || char == '\r' || char == '=' }

const val I2PD_WEB_CONSOLE_USER = "foxhole"

fun i2pAddressBookFingerprint(entries: List<I2pAddressBookEntry>): Int = buildI2pdHostsLines(entries).hashCode()

fun i2pStartupConfigFingerprint(
    entries: List<I2pAddressBookEntry>,
    relayTransitTraffic: Boolean,
    transitBandwidth: String = "L",
    transitTunnelsLimit: Int = 250,
): Int {
    var result = i2pAddressBookFingerprint(entries)
    result = result * 31 + relayTransitTraffic.hashCode()
    result = result * 31 + transitBandwidth.hashCode()
    result = result * 31 + transitTunnelsLimit
    return result
}
