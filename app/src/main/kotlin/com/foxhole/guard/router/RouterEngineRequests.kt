package com.foxhole.guard.router

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal suspend fun RouterHttpProvisioner.engineStatus(api: RouterPanelApi, session: RouterPanelSession): RouterEngineStatus =
    parseRouterEngineStatus(pairedRequest(api, session, RouterMobileAction.ENGINES_STATUS, JsonObject(emptyMap())))

internal suspend fun RouterHttpProvisioner.planEngines(
    api: RouterPanelApi,
    session: RouterPanelSession,
    status: RouterEngineStatus,
    operation: RouterEngineOperation,
    protocols: Set<RouterInstallProtocol>
): RouterEnginePlan {
    status.requirePlanSelection(operation, protocols)
    val result = pairedRequest(
        api,
        session,
        RouterMobileAction.ENGINES_PLAN,
        buildJsonObject {
            put("operation", operation.name)
            put("engineIds", JsonArray(protocols.sortedBy { it.canonical }.map { JsonPrimitive(it.canonical) }))
            put("storage", "AUTO")
            put("expectedRevision", status.revision)
            put("catalogSha256", status.catalogSha256)
        }
    )
    return parseRouterEnginePlan(result, status, operation, protocols)
}

internal suspend fun RouterHttpProvisioner.applyEngines(
    api: RouterPanelApi,
    session: RouterPanelSession,
    status: RouterEngineStatus,
    plan: RouterEnginePlan
): RouterEngineJob {
    val currentInventory = plan.routerId == status.routerId && plan.revision == status.revision && plan.catalogSha256 == status.catalogSha256
    if (!currentInventory || status.busy) {
        throw RouterEngineFailure(RouterEngineFailureReason.STALE_PLAN)
    }
    return parseRouterEngineJob(
        pairedRequest(
            api,
            session,
            RouterMobileAction.ENGINES_APPLY,
            buildJsonObject {
                put(
                    "planId",
                    plan.planId
                )
                put("planSha256", plan.planSha256)
                put("expectedRevision", plan.revision)
                put("confirmed", true)
            }
        ),
        status.routerId,
        planId = plan.planId
    )
}

internal suspend fun RouterHttpProvisioner.engineJob(
    api: RouterPanelApi,
    session: RouterPanelSession,
    status: RouterEngineStatus,
    jobId: String,
    planId: String
): RouterEngineJob {
    requireEngineId(jobId)
    requireEngineId(planId)
    return parseRouterEngineJob(
        pairedRequest(api, session, RouterMobileAction.ENGINES_JOB, buildJsonObject { put("jobId", jobId) }),
        status.routerId,
        planId = planId,
        jobId = jobId
    )
}

private fun RouterEngineStatus.requirePlanSelection(operation: RouterEngineOperation, protocols: Set<RouterInstallProtocol>) {
    val unavailable = when {
        protocols.isEmpty() -> RouterEngineFailureReason.INVALID_REQUEST
        busy -> RouterEngineFailureReason.BUSY
        else -> null
    }
    unavailable?.let { throw RouterEngineFailure(it) }
    for (protocol in protocols) {
        val entry = entries.singleOrNull { it.protocol == protocol }
        val reason = if (entry == null) RouterEngineFailureReason.UNKNOWN_PROTOCOL else entry.blockingReason(operation)
        reason?.let { throw RouterEngineFailure(it) }
    }
}

private fun RouterEngineEntry.blockingReason(operation: RouterEngineOperation): RouterEngineFailureReason? {
    if (operation == RouterEngineOperation.REMOVE && active) return RouterEngineFailureReason.IN_USE
    if (operation != RouterEngineOperation.REMOVE && availability != RouterEngineAvailability.AVAILABLE) {
        return RouterEngineFailureReason.NOT_RELEASED
    }
    val supported = when (operation) {
        RouterEngineOperation.ADD -> canAdd
        RouterEngineOperation.UPDATE -> canUpdate
        RouterEngineOperation.REMOVE -> installed
    }
    return if (supported) null else RouterEngineFailureReason.INVALID_REQUEST
}
