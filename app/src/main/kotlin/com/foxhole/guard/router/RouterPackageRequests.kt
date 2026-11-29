package com.foxhole.guard.router

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal suspend fun RouterHttpProvisioner.checkUpdates(api: RouterPanelApi, session: RouterPanelSession, status: RouterUpdateStatus): RouterUpdateJob {
    val job = parseRouterUpdateJob(
        pairedRequest(
            api,
            session,
            RouterMobileAction.UPDATES_CHECK,
            buildJsonObject { put("expectedRevision", status.revision) }
        ),
        status.routerId
    )
    if (job.progress.operation != RouterUpdateOperation.CHECK) invalidEngineResponse()
    return job
}

internal suspend fun RouterHttpProvisioner.updatePlan(api: RouterPanelApi, session: RouterPanelSession, status: RouterUpdateStatus): RouterUpdatePlan =
    parseRouterUpdatePlan(
        pairedRequest(
            api,
            session,
            RouterMobileAction.UPDATES_PLAN,
            buildJsonObject { put("expectedRevision", status.revision) }
        ),
        status
    )

internal suspend fun RouterHttpProvisioner.applyUpdate(api: RouterPanelApi, session: RouterPanelSession, status: RouterUpdateStatus, plan: RouterUpdatePlan): RouterUpdateJob {
    val targetsCurrentRevision = status.routerId == plan.routerId && status.revision == plan.revision
    if (status.busy || !targetsCurrentRevision || status.availability != RouterUpdateAvailability.AVAILABLE) {
        throw RouterUpdateFailure(RouterUpdateFailureReason.STALE_PLAN)
    }
    val job = parseRouterUpdateJob(
        pairedRequest(
            api,
            session,
            RouterMobileAction.UPDATES_APPLY,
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
        status.routerId
    )
    if (job.progress.operation != RouterUpdateOperation.APPLY || job.planId != plan.planId) invalidEngineResponse()
    return job
}

internal suspend fun RouterHttpProvisioner.updateJob(api: RouterPanelApi, session: RouterPanelSession, status: RouterUpdateStatus, ref: RouterUpdateJobRef): RouterUpdateJob =
    parseRouterUpdateJob(
        pairedRequest(
            api,
            session,
            RouterMobileAction.UPDATES_JOB,
            buildJsonObject { put("jobId", ref.jobId) }
        ),
        status.routerId,
        ref
    )
