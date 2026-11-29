package com.foxhole.guard.router

import android.net.ConnectivityManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

internal class PairedRouterManagementTransport(
    private val wifi: RouterWizardTransport,
    private val manager: ConnectivityManager,
    private val accessCheck: () -> Unit,
    private val pairings: EncryptedRouterPairingStore? = null,
    private val connectedProfile: () -> RouterConnectedProfile? = { null },
    private val firewallTun: () -> RouterFirewallTun? = { null },
) : RouterWizardTransport by wifi {
    private val authenticatedNetworks = ConcurrentHashMap<String, Long>()
    private val pendingNetworks = ConcurrentHashMap<String, Long>()

    override fun savedEndpointsOnly(): Boolean = routerVpnActive(manager)

    override suspend fun managementAccess(
        pairing: RouterPairing?,
        preferences: RouterControlPreferences?,
        forceLocal: Boolean
    ): RouterManagementAccess {
        val physicalWifi = wifi.hasPhysicalWifi()
        val active = manager.activeNetwork?.let(manager::getNetworkCapabilities)
        val mobile = active?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
            !active.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
        val vpnActive = routerVpnActive(manager)
        if (pairing == null || preferences == null) {
            return routerManagementAccess(
                physicalWifi,
                physicalWifi && !vpnActive,
                vpnActive,
                false,
                mobile
            )
        }
        val firewall = firewallTun()
        if (firewall != null) {
            if (verifiedFirewallConnection(pairing, firewall) != null) return RouterManagementAccess.LOCAL
            return routerManagementAccess(
                physicalWifi,
                false,
                true,
                remoteProfile(pairing, preferences) != null,
                mobile
            )
        }
        val local = localConnection(pairing)
        val known = local != null && (forceLocal || knownHome(pairing, preferences, local) || identifyHome(pairing, local))
        return routerManagementAccess(
            physicalWifi,
            known,
            vpnActive,
            remoteProfile(pairing, preferences) != null,
            mobile
        )
    }

    override suspend fun openManagement(pairing: RouterPairing, preferences: RouterControlPreferences): RouterPanelApi {
        val firewall = firewallTun()
        if (firewall != null) {
            val home = verifiedFirewallConnection(pairing, firewall)
            if (home != null) {
                val api = RouterPanelApi.forWifi(home, pairing.identity)
                pendingNetworks[key(pairing)] = home.network.networkHandle
                return api
            }
        }
        val local = localConnection(pairing)
        if (firewall == null && local != null && canUseLocalManagement(pairing, preferences, local)
        ) {
            // The first authenticated request verifies the saved certificate on the Wi-Fi socket.
            val api = wifi.api(pairing.identity)
            try {
                local.requireCurrent()
                pendingNetworks[key(pairing)] = local.network.networkHandle
            } catch (failure: Exception) {
                api.close()
                throw failure
            }
            return api
        }
        val profile = remoteProfile(pairing, preferences) ?: throw RouterHomeVpnRequired()
        val fence = {
            accessCheck()
            if (connectedProfile() != profile) throw RouterHomeVpnRequired()
        }
        // The exact authenticated profile/network stays inside the VPN, including on another Wi-Fi.
        val connection = RouterHomeVpnConnection.select(
            manager,
            pairing.identity.endpoint,
            fence,
            profile.networkHandle
        )
        return RouterPanelApi.forHomeVpn(connection, pairing.identity)
    }

    override fun authenticatedWifiPreferences(pairing: RouterPairing, preferences: RouterControlPreferences): RouterControlPreferences {
        val local = localConnection(pairing) ?: return preferences
        val pending = pendingNetworks.remove(key(pairing)) ?: return preferences
        if (local.network.networkHandle != pending) return preferences
        authenticatedNetworks[key(pairing)] = pending
        val hint = routerWifiHint(manager, pairing, local.network)
        return preferences.copy(
            homeWifiHashes = (preferences.homeWifiHashes + listOfNotNull(hint)).toList().takeLast(8).toSet()
        )
    }

    private suspend fun remoteProfile(pairing: RouterPairing, preferences: RouterControlPreferences): RouterConnectedProfile? {
        if (preferences.authenticatedHomeServerEnabled != true ||
            !routerHomeVpnManagementAllowed(
                pairing.id == preferences.pairingId, pairing.active,
                preferences.enabled, preferences.publicIpConfirmed, preferences.homeVpnManagementEnabled
            )
        ) {
            return null
        }
        val profile = connectedProfile() ?: return null
        val trusted = pairings?.trustedProfile(profile.id, profile.configSha256) ?: return null
        if (trusted.marker.pairingId != pairing.id || trusted.certificateSha256 != pairing.identity.certificateSha256 ||
            connectedProfile() != profile
        ) {
            return null
        }
        return profile
    }

    private suspend fun verifiedFirewallConnection(pairing: RouterPairing, owner: RouterFirewallTun): RouterWifiConnection? {
        if (!pairing.active) return null
        val check = {
            accessCheck()
            if (firewallTun() != owner) throw RouterVpnSocketUnavailable()
        }
        return try {
            val local = RouterWifiConnection.select(manager, pairing.identity.endpoint, GuardRouterSocketOwners, check)
            val verified = pairedFirewallIdentity(pairing.identity, owner, firewallTun) {
                withTimeoutOrNull(2000) { routerIo { inspectRouterIdentity(local, it, 1800) } }
            }
            if (verified) local else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun localConnection(pairing: RouterPairing): RouterWifiConnection? = try {
        RouterWifiConnection.select(manager, pairing.identity.endpoint)
    } catch (_: RouterWifiRequired) { null }

    private suspend fun canUseLocalManagement(
        pairing: RouterPairing,
        preferences: RouterControlPreferences,
        local: RouterWifiConnection,
    ): Boolean = !routerVpnActive(manager) || knownHome(pairing, preferences, local) || identifyHome(pairing, local)

    private fun knownHome(pairing: RouterPairing, preferences: RouterControlPreferences, local: RouterWifiConnection): Boolean =
        authenticatedNetworks[key(pairing)] == local.network.networkHandle ||
            routerWifiHint(manager, pairing, local.network)?.let { it in preferences.homeWifiHashes } == true

    private suspend fun identifyHome(pairing: RouterPairing, local: RouterWifiConnection): Boolean {
        // Unknown/renamed networks stay visually offline until this bounded certificate-only check succeeds.
        // No pairing credential or router command is sent during the check.
        val observed = try {
            withTimeoutOrNull(
                2000
            ) { wifi.inspectDiscoveryIdentity(pairing.identity.endpoint) }
        } catch (
            cancelled: CancellationException
        ) { throw cancelled } catch (_: IOException) { null } catch (_: SecurityException) { null }
        if (observed == null || observed.certificateSha256 != pairing.identity.certificateSha256 || observed.endpoint != pairing.identity.endpoint) return false
        local.requireCurrent()
        authenticatedNetworks[key(pairing)] = local.network.networkHandle
        return true
    }

    private fun key(pairing: RouterPairing) = pairing.id + ":" + pairing.identity.certificateSha256
}
