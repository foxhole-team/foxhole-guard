package com.foxhole.guard.router

internal data class RouterHandoffReceipt(val phase: String, val expiresAtElapsedMs: Long, val policyRevision: Long, val observedUptimeMs: Long)
