package com.foxhole.guard.router

import java.net.URLEncoder

internal fun routerClientProfileForImport(content: String, name: String): String {
    require(validRouterClientName(name)) { "invalid_router_client_name" }
    val fragment = URLEncoder.encode(name, Charsets.UTF_8.name()).replace("+", "%20")
    return content.substringBefore('#') + "#" + fragment
}

// The paired panel may export a self-signed Hysteria endpoint with both a leaf pin
// and a legacy insecure flag. FoxCore authenticates that leaf directly.
internal fun routerPinnedClientImportUri(source: String): String {
    if (!source.startsWith("hysteria2://")) return source
    val address = source.substringBefore('#')
    val rawQuery = address.substringAfter('?', "")
    if (rawQuery.isEmpty()) return source
    val entries = rawQuery.split('&')
    fun decode(text: String): String = java.net.URLDecoder.decode(text.replace("+", "%2B"), Charsets.UTF_8.name())
    fun name(entry: String): String = decode(entry.substringBefore('=')).trim().lowercase(java.util.Locale.ROOT)
    val insecure = entries.filter { name(it) == "insecure" }
    if (insecure.none {
            decode(it.substringAfter('=', "")).lowercase(java.util.Locale.ROOT) in setOf("1", "true")
        }
    ) {
        return source
    }
    val pin = entries.singleOrNull { name(it) == "pinsha256" || name(it) == "pin-sha256" }
        ?.let { decode(it.substringAfter('=', "")) }
    if (insecure.size != 1 || pin == null || !ROUTER_LEAF_PIN.matches(pin)) {
        throw RouterApiFailure(RouterApiError.INSECURE_TLS)
    }
    val query = entries.filterNot { it == insecure.single() }.joinToString("&")
    return address.substringBefore('?') + "?" + query + source.substring(address.length)
}

private val ROUTER_LEAF_PIN = Regex("(?i)(?:[0-9a-f]{64}|(?:[0-9a-f]{2}:){31}[0-9a-f]{2})")
