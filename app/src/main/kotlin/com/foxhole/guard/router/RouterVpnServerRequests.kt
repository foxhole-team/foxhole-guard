package com.foxhole.guard.router

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal suspend fun RouterHttpProvisioner.vpnServerPlan(api: RouterPanelApi, session: RouterPanelSession): RouterVpnServerPlan =
    parseRouterVpnServerPlan(pairedRequest(api, session, RouterMobileAction.VPN_SERVER_PLAN, JsonObject(emptyMap())))

internal suspend fun RouterHttpProvisioner.vpnServerSet(
    api: RouterPanelApi,
    session: RouterPanelSession,
    revision: Long,
    enabled: Boolean,
    plan: RouterVpnServerPlan? = null,
    removeComponent: Boolean = false
): RouterVpnServerJob? {
    val reply = pairedRequest(
        api,
        session,
        RouterMobileAction.VPN_SERVER_SET,
        buildJsonObject {
            put("revision", revision)
            put("enabled", enabled)
            put("removeComponent", removeComponent)
            put("confirmed", enabled || removeComponent)
            put("planSha256", if (enabled || removeComponent) requireNotNull(plan).planSha256 else "")
        }
    )
    val job = (reply["job"] as? JsonObject) ?: reply.takeIf { "jobId" in it }
    return job?.let(::parseRouterVpnServerJob)
}

internal suspend fun RouterHttpProvisioner.vpnServerJob(api: RouterPanelApi, session: RouterPanelSession, id: String): RouterVpnServerJob =
    parseRouterVpnServerJob(
        pairedRequest(api, session, RouterMobileAction.VPN_SERVER_JOB, buildJsonObject { put("jobId", id) })
    )
