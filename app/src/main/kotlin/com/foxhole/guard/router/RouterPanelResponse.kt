package com.foxhole.guard.router

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

private const val MAX_ROUTER_RESPONSE_BYTES = 300000

internal fun readRouterPanelResponse(json: Json, response: Response, requestActive: () -> Boolean): JsonObject {
    requireActiveRouterRead(requestActive)
    if (response.code !in 200..299) throw RouterApiFailure(RouterApiError.UNAVAILABLE, response.code)
    val body = response.body
    if (body.contentType()?.subtype != "json" || body.contentLength() > MAX_ROUTER_RESPONSE_BYTES) invalidRouterResponse()
    val data = readRouterBody(body, requestActive)
    val result = try {
        requireActiveRouterRead(requestActive)
        requireBoundedRouterJson(data)
        json.parseToJsonElement(data.toString(Charsets.UTF_8)) as? JsonObject
    } finally {
        data.fill(0)
    } ?: invalidRouterResponse()
    val error = (result["_foxhole_error"] as? JsonPrimitive)?.contentOrNull
    if (error != null) throw routerPanelFailure(error, result)
    return result
}

private fun requireActiveRouterRead(requestActive: () -> Boolean) {
    if (!requestActive()) throw IOException("router_request_cancelled")
}

private fun readRouterBody(body: ResponseBody, requestActive: () -> Boolean): ByteArray =
    body.byteStream().use { source ->
        readRouterStream(source, requestActive)
    }

private fun readRouterStream(source: InputStream, requestActive: () -> Boolean): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    try {
        while (true) {
            requireActiveRouterRead(requestActive)
            val count = source.read(buffer)
            if (count < 0) break
            requireActiveRouterRead(requestActive)
            if (output.size() + count > MAX_ROUTER_RESPONSE_BYTES) invalidRouterResponse()
            output.write(buffer, 0, count)
        }
    } finally { buffer.fill(0) }
    return output.toByteArray()
}

private fun routerPanelFailure(error: String, result: JsonObject): IOException = when {
    error == "pin_cooldown" -> {
        val retry = (result["retryAfterSeconds"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?.takeIf { it in 1..300 } ?: invalidRouterResponse()
        RouterPinCooldown(retry)
    }
    error.startsWith("update_") -> routerUpdateFailure(error)
    error.startsWith("engine_") -> routerEngineFailure(error)
    else -> RouterApiFailure(routerPanelError(error))
}

private fun routerPanelError(error: String): RouterApiError =
    when (error) {
        "unauthorized", "invalid_pin", "pin_mismatch", "pin_unchanged" -> RouterApiError.PIN
        "pin_required" -> RouterApiError.CHANGE_PIN
        "pin_setup_required", "luci_required" -> RouterApiError.PIN_SETUP
        "license_required" -> RouterApiError.LICENSE
        "locked" -> RouterApiError.LOCKED
        "pairing_conflict", "revision_conflict" -> RouterApiError.CONFLICT
        "pairing_limit" -> RouterApiError.LIMIT
        "unsupported_config", "invalid_config", "inbound_required" -> RouterApiError.UNSUPPORTED
        else -> RouterApiError.UNAVAILABLE
    }

private val componentVersionPattern = Regex("[0-9][0-9A-Za-z_.~+-]{0,159}")

internal fun installedRouterComponent(component: JsonObject): RouterInstalledComponent? {
    fun string(key: String) = (component[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    val version = string("version")?.takeIf(componentVersionPattern::matches) ?: return null
    val storage = string("storage")?.takeIf { it == "RAM" || it == "FLASH" } ?: return null
    return RouterInstalledComponent(version, storage)
}
