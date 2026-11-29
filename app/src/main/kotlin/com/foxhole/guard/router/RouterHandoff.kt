package com.foxhole.guard.router

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal fun parseRouterHandoff(
    value: JsonObject,
    claim: String,
    mode: String,
    now: Long,
    requestDuration: Long,
    expectedProof: RouterHomeProof? = null
): RouterHandoffReceipt {
    value.verifyHandoffClaim(claim, mode)
    if (now < 0 || requestDuration !in 0..5000) invalidHandoff()
    val phase = value.handoffText("phase")
    val remaining = value.handoffNumber("remainingMs")
    val revision = value.handoffNumber("policyRevision")
    val uptime = value.handoffNumber("observedUptimeMs")
    if (remaining !in 0..60000 || revision < 0 || uptime !in 0..9007199254740991L) invalidHandoff()
    val validPhase = when (mode) {
        "phone_vpn" -> phase == "active"
        "router_vpn" -> phase in setOf("validating", "released") && remaining == 0L
        else -> false
    }
    if (!validPhase) invalidHandoff()
    value.verifyHandoffField("serverId", Regex("server-[a-f0-9]{12}"))
    value.verifyHandoffField("generation", Regex("[a-f0-9]{16}"))
    if (expectedProof != null) value.verifyHandoffProof(mode, expectedProof)
    val usable = (remaining - requestDuration).coerceAtLeast(0)
    if (now > Long.MAX_VALUE - usable) invalidHandoff()
    return RouterHandoffReceipt(phase, now + usable, revision, uptime)
}

private fun invalidHandoff(): Nothing = invalidRouterResponse()

private fun JsonObject.handoffText(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: invalidHandoff()

private fun JsonObject.handoffNumber(key: String): Long =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: invalidHandoff()

private fun JsonObject.verifyHandoffClaim(claim: String, mode: String) {
    if (handoffNumber("schema") != 1L || handoffText("claimId") != claim || !claim.matches(Regex("[a-f0-9]{32}"))) invalidHandoff()
    if (handoffText("mode") != mode || mode !in setOf("phone_vpn", "router_vpn")) invalidHandoff()
}

private fun JsonObject.verifyHandoffField(key: String, pattern: Regex) {
    if (this[key] != JsonNull && !handoffText(key).matches(pattern)) invalidHandoff()
}

private fun JsonObject.verifyHandoffProof(mode: String, proof: RouterHomeProof) {
    if (mode != "router_vpn" || handoffText("serverId") != proof.serverId || handoffText("generation") != proof.generation) invalidHandoff()
}

internal fun routerHandoffCanRelease(status: RouterPhoneStatus, ownedClaim: String?): Boolean = status.handoffKnown &&
    (status.handoff == null || status.handoff.claimId == ownedClaim)
