package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

internal class RouterPersonalVpnAtHome : IOException("router_personal_vpn_at_home")

internal interface RouterPersonalVpnOrigins {
    val startRevision: Long
    suspend fun trustedProfileForStart(profileId: String, configSha256: String): RouterTrustedProfile?
    suspend fun readById(id: String): RouterPairing?
}

internal class RouterPersonalVpnStartGuard(
    private val pairings: RouterPersonalVpnOrigins,
    private val wifi: RouterWizardTransport,
) {
    suspend fun requireAway(profileId: String, configSha256: String, profileCurrent: suspend () -> Boolean) {
        suspend fun current() {
            currentCoroutineContext().ensureActive()
            if (!profileCurrent()) throw CancellationException("router_start_changed")
        }
        current()
        val proof = try {
            withTimeoutOrNull(8000) { findHomeProof(profileId, configSha256, ::current) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        current()
        if (proof == null || !proof.isCurrent()) return
        // Unknown/unreachable networks never become HOME and never block a remote personal VPN.
        throw RouterPersonalVpnAtHome()
    }

    private class HomeProof(val revision: Long, val checkTransport: () -> Unit)

    private fun HomeProof.isCurrent(): Boolean = try {
        if (wifi.hasPhysicalWifi() && pairings.startRevision == revision) {
            checkTransport()
            true
        } else {
            false
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private suspend fun findHomeProof(
        profileId: String,
        configSha256: String,
        current: suspend () -> Unit,
    ): HomeProof? {
        val origin = pairings.trustedProfileForStart(profileId, configSha256) ?: return null
        if (!wifi.hasPhysicalWifi()) return null
        val revision = pairings.startRevision
        val saved = pairings.readById(origin.marker.pairingId) ?: return null
        try {
            if (!saved.active || saved.identity.certificateSha256 != origin.certificateSha256) return null
            suspend fun fence() {
                current()
                if (pairings.startRevision != revision) throw RouterWifiRequired()
            }
            fence()
            val match = discoverSavedRouterIdentity(wifi, listOf(saved), checkOwner = ::fence)
            val identity = match.identity?.takeIf { match.pairingId == saved.id } ?: return null
            val local = saved.atVerifiedIdentity(identity)
            try {
                return confirmHome(identity, local, revision, ::fence) {
                    pairings.trustedProfileForStart(profileId, configSha256) == origin
                }
            } finally {
                local.clear()
            }
        } finally {
            saved.clear()
        }
    }

    private suspend fun confirmHome(
        identity: RouterTlsIdentity,
        local: RouterPairing,
        revision: Long,
        fence: suspend () -> Unit,
        sameOrigin: suspend () -> Boolean,
    ): HomeProof? {
        val api = wifi.api(identity)
        try {
            val session = api.unlockPairing(local)
            try {
                RouterHttpProvisioner(localAddress = { throw RouterWifiRequired() }).snapshot(api, session)
                api.requireTransportCurrent()
                fence()
                if (!sameOrigin()) return null
                fence()
                return HomeProof(revision, api::requireTransportCurrent)
            } finally {
                session.close()
            }
        } finally {
            api.close()
        }
    }
}
