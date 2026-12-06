package com.foxhole.guard.ui

import com.foxhole.core.model.VpnSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

internal fun VpnSession.effectiveDnsUpstreamHost(): String? {
    val config = foxCoreConfig?.engineConfigJson ?: return null
    val root = runCatching { Json.parseToJsonElement(config) as? JsonObject }.getOrNull()
    val dns = root?.get("dns") as? JsonObject
    val server = (dns?.get("upstreams") as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
    fun text(key: String) = (server[key] as? JsonPrimitive)?.content
    return when (text("type")) {
        "doh", "doh3" -> text("url")?.let { runCatching { URI(it).host }.getOrNull() }
        "udp", "tcp" -> text("address")?.let { runCatching { URI("dns://$it").host }.getOrNull() }
        "doq", "dot" -> text("host")
        else -> null
    }?.takeIf { it.isNotBlank() }
}
