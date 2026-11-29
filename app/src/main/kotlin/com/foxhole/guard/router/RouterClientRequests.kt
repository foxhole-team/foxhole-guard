package com.foxhole.guard.router

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal suspend fun RouterHttpProvisioner.clientStatuses(api: RouterPanelApi, session: RouterPanelSession, snapshot: RouterControlSnapshot): List<RouterRemoteClientStatus> = try {
    parseRouterClientStatuses(
        pairedRequest(api, session, RouterMobileAction.CLIENT_STATUS, JsonObject(emptyMap())),
        snapshot
    )
} catch (failure: RouterApiFailure) {
    if (failure.kind in setOf(RouterApiError.UNAVAILABLE, RouterApiError.UNSUPPORTED)) {
        unknownRouterClientStatuses(
            snapshot
        )
    } else {
        throw failure
    }
}

internal suspend fun RouterHttpProvisioner.devices(api: RouterPanelApi, session: RouterPanelSession, current: RouterControlSnapshot): List<RouterLanDevice> =
    parseRouterLanDevices(pairedRequest(api, session, RouterMobileAction.DEVICE_LIST, JsonObject(emptyMap())), current)

internal suspend fun RouterHttpProvisioner.remoteClientProfile(api: RouterPanelApi, session: RouterPanelSession, clientId: String, provisioned: Boolean): String =
    remoteClientExport(api, session, clientId, provisioned).uri

internal suspend fun RouterHttpProvisioner.remoteClientExport(
    api: RouterPanelApi,
    session: RouterPanelSession,
    clientId: String,
    provisioned: Boolean,
    expectedPairingId: String? = null
): RouterClientExport {
    if (!clientId.matches(PROVISIONED_CLIENT_ID)) unsupportedRouterAction()
    val result = pairedRequest(api, session, RouterMobileAction.CLIENT_GET, buildJsonObject { put("id", clientId) })
    val export = result["export"] as? JsonObject ?: invalidRouterResponse()
    if (export.routerString("id") != clientId || export.routerBoolean("provisioned") != provisioned || export.routerBoolean("inactive")) invalidRouterResponse()
    val uri = export.routerString("uri")
    if (!uri.startsWith("hysteria2://") || uri != export.routerString("config")) invalidRouterResponse()
    if (uri.toByteArray(Charsets.UTF_8).size !in 1..262144 || uri.any {
            it.code in 0..0x1f || it.code in 0x7f..0x9f
        }
    ) {
        invalidRouterResponse()
    }
    val checked = routerWholeShareContent(buildJsonObject { put("config", uri) })
    val marker = expectedPairingId?.let { routerProfileMarker(export["appMetadata"], uri, it) }
    if (marker != null && marker.clientId != clientId) invalidRouterResponse()
    return RouterClientExport(checked, marker)
}

internal suspend fun RouterHttpProvisioner.createRemoteClient(api: RouterPanelApi, session: RouterPanelSession, name: String): RouterClientCreation {
    val normalized = name.trim()
    if (!validRouterClientName(name)) unsupportedRouterAction()
    if ("hysteria2" !in capabilities(api, session).inboundProtocols) unsupportedRouterAction()
    val before = snapshot(api, session)
    if (before.clients.size >= 256) unsupportedRouterAction()
    val response = pairedRequest(
        api,
        session,
        RouterMobileAction.CLIENT_CREATE,
        buildJsonObject {
            put("revision", before.revision)
            put("name", normalized)
            put("deviceType", "smartphone")
        }
    )
    val acknowledged = parseProvisionedRouterSnapshot(response["state"] as? JsonObject ?: invalidRouterResponse())
    val export = response["client"] as? JsonObject ?: invalidRouterResponse()
    val id = createdClientId(before, acknowledged)
    if (export.routerString("id") != id || export.routerString("name") != normalized || export.routerString("deviceType") != "smartphone") invalidRouterResponse()
    val provisioned = export.routerBoolean("provisioned")
    if (acknowledged.clients.single {
            it.routerString("id") == id
        }.routerBoolean("provisioned") != provisioned
    ) {
        invalidRouterResponse()
    }
    val actual = snapshot(api, session)
    verifyCreatedClient(actual, acknowledged.revision, id, normalized, provisioned)
    // An older/unconfigured router may save a historical template. Keep that fact, never claim ready.
    if (provisioned) remoteClientProfile(api, session, id, true)
    return RouterClientCreation(actual, id, provisioned)
}

internal suspend fun RouterHttpProvisioner.removeRemoteClient(api: RouterPanelApi, session: RouterPanelSession, clientId: String, expectedRevision: Long, provisioned: Boolean): RouterControlSnapshot {
    if (!clientId.matches(PROVISIONED_CLIENT_ID)) unsupportedRouterAction()
    val current = snapshot(api, session)
    val client = current.clients.singleOrNull {
        it.routerString("id") == clientId
    } ?: conflictingRouterState()
    if (current.revision != expectedRevision || client.routerBoolean("provisioned") != provisioned) {
        conflictingRouterState()
    }
    val response = pairedRequest(
        api,
        session,
        RouterMobileAction.CLIENT_DELETE,
        buildJsonObject {
            put("revision", expectedRevision)
            put("id", clientId)
        }
    )
    val proof = response["clientRevocation"] as? JsonObject ?: invalidRouterResponse()
    if (proof.routerString("id") != clientId || !proof.routerBoolean("applied") || proof.routerBoolean("targetRevoked") != provisioned) invalidRouterResponse()
    val acknowledged = parseProvisionedRouterSnapshot(response)
    if (acknowledged.revision <= expectedRevision || acknowledged.clients.any {
            it.routerString("id") == clientId
        }
    ) {
        invalidRouterResponse()
    }
    val verified = snapshot(api, session)
    if (verified.revision < acknowledged.revision || verified.clients.any {
            it.routerString("id") == clientId
        }
    ) {
        invalidRouterResponse()
    }
    return verified
}

internal suspend fun RouterHttpProvisioner.setLanClientVpn(
    api: RouterPanelApi,
    session: RouterPanelSession,
    deviceId: String,
    enabled: Boolean,
    observed: RouterLanDevice? = null
): RouterControlSnapshot {
    val current = snapshot(api, session)
    if (!deviceId.matches(PROVISIONED_DEVICE_ID)) unsupportedRouterAction()
    val existing = current.devices.mapNotNull { it as? JsonObject }.singleOrNull { it.routerString("id") == deviceId }
    val route = if (enabled) "vpn" else "direct"
    val target = existing ?: newDeviceRule(api, session, current, deviceId, route, observed)
    val settings = JsonObject(current.settings + ("localRules" to JsonPrimitive(true)))
    val devices = JsonArray(
        current.devices.map { value ->
            val device = value as? JsonObject ?: invalidRouterResponse()
            if (device.routerString("id") == deviceId) JsonObject(device + ("route" to JsonPrimitive(route))) else device
        } + if (existing == null) listOf(target) else emptyList()
    )
    val acknowledged = parseProvisionedRouterSnapshot(
        pairedRequest(
            api,
            session,
            RouterMobileAction.SETTINGS,
            buildJsonObject {
                put("revision", current.revision)
                put("settings", settings)
                put("countries", current.countries)
                put("devices", devices)
                put("sites", current.sites)
            }
        )
    )
    val verified = snapshot(api, session)
    val actual = verified.devices.mapNotNull {
        it as? JsonObject
    }.singleOrNull { it.routerString("id") == deviceId } ?: invalidRouterResponse()
    if (verified.revision < acknowledged.revision || actual.routerString("route") != route) invalidRouterResponse()
    if (existing == null && actual["mac"] != target["mac"]) invalidRouterResponse()
    return verified
}

private suspend fun RouterHttpProvisioner.newDeviceRule(
    api: RouterPanelApi,
    session: RouterPanelSession,
    current: RouterControlSnapshot,
    id: String,
    route: String,
    observed: RouterLanDevice?
): JsonObject {
    if (current.devices.size >= 512 || observed == null || observed.id != id) unsupportedRouterAction()
    val fresh = devices(api, session, current).singleOrNull {
        it.id == id
    } ?: conflictingRouterState()
    if (fresh.mac == null || fresh.mac != observed.mac) conflictingRouterState()
    return buildJsonObject {
        put("id", id)
        put("name", fresh.name)
        put("address", fresh.address)
        put("mac", fresh.mac)
        put("bindMac", true)
        put("route", route)
    }
}

private fun createdClientId(before: RouterControlSnapshot, acknowledged: RouterControlSnapshot): String {
    val priorIds = before.clients.map { it.routerString("id") }.toSet()
    val id = acknowledged.clients.filter {
        it.routerString("id") !in priorIds
    }.singleOrNull()?.routerString("id") ?: invalidRouterResponse()
    if (acknowledged.revision <= before.revision || acknowledged.clients.size != before.clients.size + 1 ||
        !acknowledged.clients.map { it.routerString("id") }.toSet().containsAll(priorIds)
    ) {
        invalidRouterResponse()
    }
    return id
}

private fun verifyCreatedClient(
    actual: RouterControlSnapshot,
    minimumRevision: Long,
    id: String,
    normalized: String,
    provisioned: Boolean,
) {
    val created = actual.clients.singleOrNull { it.routerString("id") == id } ?: invalidRouterResponse()
    if (actual.revision < minimumRevision || created.routerString("name") != normalized ||
        created.routerBoolean("provisioned") != provisioned
    ) {
        invalidRouterResponse()
    }
}
