package com.foxhole.guard.router

import java.security.MessageDigest

internal const val ROUTER_UPDATE_DAY = 86_400_000L

internal data class RouterUpdateTarget(val pairingId: String, val routerId: String, val version: String, val cohort: String?)

internal fun RouterUpdateStatus.recent(now: Long): Boolean =
    lastCheckedAtUnixMs?.let { it > 0 && it <= now && now - it < ROUTER_UPDATE_DAY } == true

internal val RouterUpdateStatus.idleManual: Boolean get() = supported && !autoUpdate.enabled && !busy &&
    activeOwnJob == null && activeAutomaticJob == null && lastOwnJob?.state != RouterEngineJobState.RECOVERY_REQUIRED

internal fun RouterUpdateStatus.noticeTarget(pairingId: String, now: Long): RouterUpdateTarget? {
    val version = availableVersion ?: return null
    if (!idleManual || !recent(now) || availability != RouterUpdateAvailability.AVAILABLE) return null
    val manualReasons = setOf(null, RouterUpdateFailureReason.LEGACY_CONNECTION_ACTIVE)
    if (failureReason !in manualReasons || autoUpdate.suspendedReason !in manualReasons) return null
    return RouterUpdateTarget(pairingId, routerId, version, coreCohortSha256)
}

internal fun RouterUpdateStatus.shouldCheckForNotice(now: Long, attempted: Long): Boolean =
    idleManual && !deviceDownloadRequired && autoUpdate.suspendedReason == null && !recent(now) &&
        (attempted == 0L || now >= attempted && now - attempted >= ROUTER_UPDATE_DAY)

internal fun RouterUpdatePlan.expectedModules(): List<RouterUpdateChange> = changes.filter { it.id != "foxhole" }

internal fun RouterUpdateStatus.verifiedApply(job: RouterUpdateJob?, planId: String, version: String, revision: Long): Boolean {
    val ref = lastOwnJob ?: return false
    if (job == null || !settledOnVersion(version) || job.routerId != routerId) return false
    val samePlan = ref.jobId == job.jobId && ref.planId == planId && job.planId == planId
    return samePlan && ref.completedApply() && job.progress.completedManualApply() && job.revision in revision..this.revision
}

private fun RouterUpdateStatus.settledOnVersion(version: String): Boolean {
    val idle = supported && !busy && activeOwnJob == null && activeAutomaticJob == null
    if (!idle || failureReason != null || currentVersion != version) return false
    return when (availability) {
        RouterUpdateAvailability.CURRENT -> availableVersion == version
        RouterUpdateAvailability.NOT_CHECKED -> true
        else -> false
    }
}

private fun RouterUpdateJobRef.completedApply(): Boolean =
    operation == RouterUpdateOperation.APPLY && state == RouterEngineJobState.SUCCEEDED &&
        step == RouterUpdateStep.COMPLETED && progressPercent == 100

private fun RouterUpdateProgress.completedManualApply(): Boolean =
    operation == RouterUpdateOperation.APPLY && !automatic && failureReason == null &&
        state == RouterEngineJobState.SUCCEEDED && step == RouterUpdateStep.COMPLETED && progressPercent == 100

// Frame every field so arbitrary version text cannot alias a different installed set.
internal fun List<RouterUpdateModule>.inventoryHash(changes: List<RouterUpdateChange> = emptyList()): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (item in sortedBy { it.protocol.canonical }) {
        val version = changes.singleOrNull { it.id == item.protocol.canonical }?.toVersion ?: item.version
        for (field in listOf(item.protocol.canonical, item.storage.name, version)) {
            val bytes = field.toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}
