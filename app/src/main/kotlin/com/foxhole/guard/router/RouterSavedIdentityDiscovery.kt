package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

internal suspend fun discoverSavedRouterIdentity(
    transport: RouterWizardTransport,
    saved: List<RouterPairing>,
    preferredPairingId: String? = null,
    checkOwner: suspend () -> Unit = {}
): RouterSavedIdentityMatch {
    require(saved.size <= MAX_RETAINED_ROUTERS)
    if (saved.isEmpty()) return RouterSavedIdentityMatch(null, null, emptyMap(), false)
    val savedOnly = transport.savedEndpointsOnly()
    val eligible = if (savedOnly) saved.filter { it.active } else saved
    val gateway = (if (savedOnly) null else transport.gateway())?.let { address ->
        runCatching {
            RouterEndpoint(
                address
            )
        }.getOrNull()
    }
    val preferred = eligible.singleOrNull { it.id == preferredPairingId }?.identity?.endpoint
    val endpoints = (listOfNotNull(preferred, gateway) + eligible.map { it.identity.endpoint }).distinct().take(
        MAX_SAVED_ROUTERS + 1
    )
    val search = SavedRouterSearch(transport, saved, eligible, checkOwner, savedEndpointsOnly = savedOnly)
    search.find(endpoints)?.let { return it }
    checkOwner()
    if (savedOnly || transport.savedEndpointsOnly()) return search.unmatched()
    val advertised = advertisedSavedCandidates(transport)
    checkOwner()
    return search.find(advertised.take(4)) ?: search.unmatched()
}

private suspend fun advertisedSavedCandidates(transport: RouterWizardTransport): List<RouterEndpoint> = try {
    withTimeoutOrNull(2000) { transport.advertisedCandidates() }.orEmpty()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (denied: RouterLocalNetworkPermissionRequired) {
    throw denied
} catch (_: IOException) {
    emptyList()
}

private class SavedRouterSearch(
    private val transport: RouterWizardTransport,
    private val saved: List<RouterPairing>,
    private val eligible: List<RouterPairing>,
    private val checkOwner: suspend () -> Unit,
    private val savedEndpointsOnly: Boolean,
) {
    private val statuses = saved.associate { it.id to RouterSavedStatus.UNKNOWN }.toMutableMap()
    private val visited = mutableSetOf<RouterEndpoint>()
    private var unknown = false

    fun unmatched() = RouterSavedIdentityMatch(null, null, statuses, unknown)

    suspend fun find(candidates: List<RouterEndpoint>): RouterSavedIdentityMatch? {
        for (endpoint in candidates) {
            if (visited.add(endpoint)) inspect(endpoint)?.let { return it }
        }
        return null
    }

    private suspend fun inspect(endpoint: RouterEndpoint): RouterSavedIdentityMatch? {
        checkOwner()
        val observed = try {
            withTimeoutOrNull(2000) { transport.inspectDiscoveryIdentity(endpoint) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RouterIdentityChanged) {
            unknown = true
            null
        } catch (_: IOException) {
            null
        }
        checkOwner()
        saved.filter { it.identity.endpoint == endpoint }.forEach { statuses[it.id] = RouterSavedStatus.UNAVAILABLE }
        if (observed == null) return null
        if (observed.endpoint != endpoint) throw RouterIdentityChanged()
        val actual = eligible.singleOrNull {
            it.identity.certificateSha256 == observed.certificateSha256 && (!savedEndpointsOnly || it.identity.endpoint == endpoint)
        }
        if (actual == null) {
            unknown = true
            return null
        }
        statuses[actual.id] = RouterSavedStatus.AVAILABLE
        return RouterSavedIdentityMatch(actual.id, observed, statuses, unknown)
    }
}
