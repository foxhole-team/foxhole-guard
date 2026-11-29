package com.foxhole.core.importer

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal fun ProfileImportXraySupport.buildXrayTls(
    streamSettings: JsonObject?,
    host: String,
    tlsDefault: Boolean = false,
    allowInsecureTls: Boolean,
): JsonObject? {
    if (streamSettings == null) {
        return if (tlsDefault) {
            buildJsonObject {
                put("enabled", true)
                put("server_name", host)
            }
        } else {
            null
        }
    }
    val security = streamSettings["security"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
    val tlsSettings = streamSettings["tlsSettings"]?.jsonObject
    val realitySettings = streamSettings["realitySettings"]?.jsonObject
    val hasTls = tlsDefault || security == "tls" || security == "reality" || tlsSettings != null || realitySettings != null
    if (!hasTls) {
        return null
    }
    return buildJsonObject {
        put("enabled", true)
        put(
            "server_name",
            realitySettings?.get("serverName")?.jsonPrimitive?.contentOrNull
                ?: tlsSettings?.get("serverName")?.jsonPrimitive?.contentOrNull
                ?: host,
        )
        writeTlsConsent(this, tlsSettings, realitySettings, allowInsecureTls)
        writeTlsParameters(this, tlsSettings, realitySettings)
        writeTlsFingerprint(this, tlsSettings, realitySettings, security == "reality" || realitySettings != null)
    }
}

internal fun firstXrayTlsValue(
    primary: JsonObject?,
    secondary: JsonObject?,
    vararg keys: String,
): String? =
    keys.firstNotNullOfOrNull { key ->
        primary?.get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
            ?: secondary?.get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
    }

private fun ProfileImportXraySupport.firstXrayTlsList(
    primary: JsonObject?,
    secondary: JsonObject?,
    vararg keys: String,
): List<String> =
    keys.firstNotNullOfOrNull { key ->
        splitCommaSeparated(primary?.get(key))
            .ifEmpty { splitCommaSeparated(secondary?.get(key)) }
            .takeIf { it.isNotEmpty() }
    }.orEmpty()

private fun ProfileImportXraySupport.xrayEchEnabled(element: JsonElement?): Boolean? =
    when (element) {
        is JsonObject ->
            listOfNotNull(element["enabled"], element["enable"])
                .firstNotNullOfOrNull(::flexibleBooleanOrNull)
        is JsonPrimitive -> flexibleBooleanOrNull(element)
        else -> null
    }

private fun ProfileImportXraySupport.writeTlsConsent(
    output: JsonObjectBuilder,
    tlsSettings: JsonObject?,
    realitySettings: JsonObject?,
    allowInsecureTls: Boolean,
) {
    with(output) {
        val insecureTls =
            listOfNotNull(
                tlsSettings?.get("allowInsecure"),
                tlsSettings?.get("insecure"),
                realitySettings?.get("allowInsecure"),
                realitySettings?.get("insecure"),
            ).firstNotNullOfOrNull(::flexibleBooleanOrNull) ?: false
        require(allowInsecureTls || !insecureTls) { "INSECURE TLS is not allowed" }
        if (insecureTls) {
            put("insecure", true)
        }
    }
}

private fun ProfileImportXraySupport.writeTlsParameters(
    output: JsonObjectBuilder,
    tlsSettings: JsonObject?,
    realitySettings: JsonObject?,
) {
    with(output) {
        extractStringValues(realitySettings?.get("alpn")).ifEmpty { extractStringValues(tlsSettings?.get("alpn")) }
            .takeIf { it.isNotEmpty() }
            ?.let { put("alpn", buildStringArray(it)) }
        firstXrayTlsValue(
            realitySettings,
            tlsSettings,
            "minVersion",
            "min_version",
            "tlsMinVersion",
        )?.let { value ->
            put("min_version", value)
        }
        firstXrayTlsValue(
            realitySettings,
            tlsSettings,
            "maxVersion",
            "max_version",
            "tlsMaxVersion",
        )?.let { value ->
            put("max_version", value)
        }
        firstXrayTlsList(
            realitySettings,
            tlsSettings,
            "curvePreferences",
            "curve_preferences",
            "curves",
            "tlsCurves"
        )
            .takeIf { it.isNotEmpty() }
            ?.let { put("curve_preferences", buildStringArray(it)) }
        xrayEchEnabled(realitySettings?.get("ech") ?: tlsSettings?.get("ech"))?.let { echEnabled ->
            putJsonObject("ech") {
                put("enabled", echEnabled)
            }
        }
    }
}

private fun ProfileImportXraySupport.writeTlsFingerprint(
    output: JsonObjectBuilder,
    tlsSettings: JsonObject?,
    realitySettings: JsonObject?,
    reality: Boolean,
) {
    with(output) {
        val utlsFingerprint =
            normalizeUtlsFingerprint(
                firstXrayTlsValue(
                    realitySettings,
                    tlsSettings,
                    "fingerprint",
                    "fp",
                    "utlsFingerprint",
                    "utls_fingerprint",
                ),
                reality = reality,
            )
        if (utlsFingerprint != null || reality) {
            putJsonObject("utls") {
                put("enabled", true)
                put("fingerprint", utlsFingerprint ?: DEFAULT_UTLS_FINGERPRINT)
            }
        }
        if (reality) {
            putJsonObject("reality") {
                put("enabled", true)
                put(
                    "public_key",
                    realitySettings?.get("publicKey")?.jsonPrimitive?.contentOrNull
                        ?: error("missing reality public key"),
                )
                realitySettings["shortId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    put(
                        "short_id",
                        it
                    )
                }
            }
        }
    }
}
