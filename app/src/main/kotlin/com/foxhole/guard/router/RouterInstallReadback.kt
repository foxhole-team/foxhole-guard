package com.foxhole.guard.router

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal fun verifyRouterInstalledPackage(
    bytes: ByteArray,
    binding: RouterInstallBinding,
    system: RouterSystemInspection,
    packages: List<RouterPackageIdentity>,
    serverProducerSha256: String? = null
) {
    if (binding.compact != null) {
        require(serverProducerSha256 == null)
        verifyRouterCompactInstalledPackage(bytes, binding, system, packages)
        return
    }
    val value = routerInstallDocument(bytes, 131072)
    require(value.installNumber("schema") == 1)
    require(value.installText("variantId") == binding.variantId)
    require(value.installText("architecture") == binding.architecture)
    require(value.installText("catalogSha256") == binding.selection.catalogSha256)
    require(value.installText("mode") == binding.storageMode.name.lowercase())
    require(value.installText("coreBinarySha256") == binding.coreBinarySha256)
    require(value.installText("capabilitiesSha256") == binding.capabilitiesSha256)
    require(value.installText("coreProducerSha256") == binding.coreProducerSha256)
    require(value.installText("coreSourceSha256") == binding.coreSourceSha256)
    require(
        if (serverProducerSha256 != null) {
            value.installText("serverProducerSha256") == serverProducerSha256
        } else {
            value["serverProducerSha256"] == null || value["serverProducerSha256"] == JsonNull
        }
    )
    require(value.installStrings("supportedOpenWrt").contains(system.openWrtVersion))
    require(value.installStrings("supportedTargets").contains(system.platform.target))
    require(value.installStrings("protocols").toSet() == binding.selection.protocols.map { it.canonical }.toSet())
    val actual = (value["packages"] as? JsonArray ?: error("router_package_receipt_invalid")).map { item ->
        val entry = item as? JsonObject ?: error("router_package_receipt_invalid")
        RouterPackageIdentity(
            entry.installText("name"),
            entry.installText("version"),
            entry.installText("file"),
            entry.installText("sha256")
        )
    }
    require(packages.isNotEmpty())
    require(packages.size <= 256)
    require(actual.size == packages.size)
    require(actual.map { it.name }.distinct().size == actual.size)
    require(actual.toSet() == packages.toSet())
}

internal fun routerBootstrapCredential(bytes: ByteArray): CharArray? = try {
    val value = routerInstallDocument(bytes, 1024)
    require(value.installNumber("schema") == 1)
    when (value.installText("status")) {
        "fresh" -> {
            require(value.installNumber("expiresInSeconds") in 1..300)
            val pin = value.installText("bootstrapPin")
            require(pin.length == ROUTER_PIN_DIGITS && pin.all { it in '0'..'9' })
            pin.toCharArray()
        }
        "already_configured" -> {
            require(value["bootstrapPin"] == JsonNull && value.installNumber("expiresInSeconds") == 0)
            null
        }
        else -> throw IOException("router_bootstrap_invalid")
    }
} finally { bytes.fill(0) }

internal fun routerInstallDocument(bytes: ByteArray, maximum: Int): JsonObject {
    require(bytes.size in 1..maximum)
    requireBoundedRouterJson(bytes, maxDepth = 8, maxNodes = 8192)
    val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    return Json.parseToJsonElement(text) as? JsonObject ?: error("router_install_metadata_invalid")
}

internal fun JsonObject.installText(key: String): String = (this[key] as? JsonPrimitive)?.takeIf {
    it.isString
}?.content
    ?: error("router_install_metadata_invalid")
internal fun JsonObject.installNumber(key: String): Int = (this[key] as? JsonPrimitive)?.takeIf {
    !it.isString
}?.intOrNull
    ?: error("router_install_metadata_invalid")
internal fun JsonObject.installStrings(key: String): List<String> = (this[key] as? JsonArray)?.map {
    (it as? JsonPrimitive)?.takeIf { item -> item.isString }?.content ?: error("router_install_metadata_invalid")
}?.also { require(it.distinct().size == it.size) } ?: error("router_install_metadata_invalid")
