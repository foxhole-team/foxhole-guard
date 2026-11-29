package com.foxhole.guard.router

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal suspend fun RouterHttpProvisioner.setRunning(api: RouterPanelApi, session: RouterPanelSession, serverId: String?, enabled: Boolean): RouterControlSnapshot {
    val current = snapshot(api, session)
    val action = if (enabled) RouterMobileAction.PROFILE_START else RouterMobileAction.PROFILE_STOP
    val payload = buildJsonObject {
        put("revision", current.revision)
        if (enabled) put("id", current.requireServerId(serverId))
    }
    return parseProvisionedRouterSnapshot(pairedRequest(api, session, action, payload))
}

internal suspend fun RouterHttpProvisioner.removeProfile(api: RouterPanelApi, session: RouterPanelSession, serverId: String): RouterControlSnapshot {
    val current = snapshot(api, session)
    current.requireServerId(serverId)
    return parseProvisionedRouterSnapshot(
        pairedRequest(
            api,
            session,
            RouterMobileAction.PROFILE_DELETE,
            buildJsonObject {
                put("revision", current.revision)
                put("id", serverId)
            }
        )
    )
}

internal suspend fun RouterHttpProvisioner.removePackage(api: RouterPanelApi, session: RouterPanelSession, pairingId: String, expectedRevision: Long) {
    val current = snapshot(api, session)
    if (!current.packageRemovalAvailable) unsupportedRouterAction()
    if (current.revision != expectedRevision) conflictingRouterState()
    val result = pairedRequest(
        api,
        session,
        RouterMobileAction.PACKAGE_REMOVE,
        buildJsonObject {
            put("revision", expectedRevision)
            put("pairingId", pairingId)
        }
    )
    if (result.routerString("pairingId") != pairingId || result.routerNumber("revision") < expectedRevision) {
        invalidRouterResponse()
    }
    if (!result.routerBoolean("packageRemoved") || !result.routerBoolean("ownedSettingsRestored")) {
        invalidRouterResponse()
    }
}

private fun RouterControlSnapshot.requireServerId(id: String?): String {
    if (id == null || !id.matches(PROVISIONED_SERVER_ID) || servers.none { it.routerString("id") == id }) {
        unsupportedRouterAction()
    }
    return id
}
