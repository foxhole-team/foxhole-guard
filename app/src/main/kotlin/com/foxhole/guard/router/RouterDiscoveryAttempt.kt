package com.foxhole.guard.router

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.UUID
import javax.net.ssl.SSLException

internal class RouterDiscoveryAttempt(
    private val transport: RouterWizardTransport,
    private val currentCertificate: String?,
    private val ensureOwner: suspend () -> Unit,
) {
    data class Installed(val identity: RouterTlsIdentity, val status: RouterPackageStatus) {
        fun result() = RouterDiscoveryResult(
            identity.endpoint.address,
            RouterDiscoveryKind.INSTALLED,
            status.pinConfigured,
            status.resetSupported,
            UUID.randomUUID().toString(),
            issue = if (status.updateVerificationUnavailable) RouterDiscoveryIssue.UPDATE_VERIFICATION else null,
            packageVersion = status.packageVersion,
            licenseRequired = status.licenseRequired,
        )
    }

    val absentApi = mutableListOf<RouterEndpoint>()
    var unknown: RouterDiscoveryResult? = null
        private set
    var verificationUnavailable: RouterTlsIdentity? = null
        private set
    var currentAddress: String? = null
        private set
    private var advertised = emptyList<RouterEndpoint>()
    var identityRejected = false
        private set

    suspend fun findInstalled(initial: List<RouterEndpoint>, admit: suspend (RouterTlsIdentity) -> Boolean): Installed? {
        firstInstalled(initial, admit)?.let { return it }
        advertised = transport.advertisedCandidates().distinct().filterNot { it in initial }.take(4)
        ensureOwner()
        return firstInstalled(advertised, admit)
    }

    private suspend fun firstInstalled(endpoints: List<RouterEndpoint>, admit: suspend (RouterTlsIdentity) -> Boolean): Installed? {
        for (endpoint in endpoints) {
            val candidate = installed(endpoint) ?: continue
            if (admit(candidate.identity)) return candidate
            identityRejected = true
        }
        return null
    }

    suspend fun findSetupOrMissing(
        initial: List<RouterEndpoint>,
        inspector: RouterReadonlySshInspector?,
        setup: RouterSetupService?,
        saveHostKey: (ByteArray) -> Unit,
    ): RouterDiscoveryResult {
        if (setup != null || inspector != null) {
            for (endpoint in absentApi) {
                if (saveSetupHostKey(endpoint, inspector, setup, saveHostKey)) {
                    return discoveryAt(
                        endpoint.address,
                        RouterDiscoveryKind.SSH_AVAILABLE,
                        RouterDiscoveryIssue.API_UNAVAILABLE
                    )
                }
            }
        }
        val known = currentAddress
        if (known != null) return discoveryAt(known, RouterDiscoveryKind.NOT_FOUND, RouterDiscoveryIssue.ALREADY_ADDED)
        val address = absentApi.firstOrNull()?.address ?: initial.firstOrNull()?.address ?: advertised.firstOrNull()?.address
            ?: throw RouterWifiRequired()
        return discoveryAt(address, RouterDiscoveryKind.NOT_FOUND, RouterDiscoveryIssue.API_UNAVAILABLE)
    }

    private suspend fun saveSetupHostKey(
        endpoint: RouterEndpoint,
        inspector: RouterReadonlySshInspector?,
        setup: RouterSetupService?,
        saveHostKey: (ByteArray) -> Unit,
    ): Boolean {
        val key = readHostKey(endpoint.address, inspector, setup)
        try {
            ensureOwner()
            if (key == null || key.size !in 1..8192) return false
            saveHostKey(key.copyOf())
            return true
        } finally {
            key?.fill(0)
        }
    }

    private suspend fun readHostKey(address: String, inspector: RouterReadonlySshInspector?, setup: RouterSetupService?): ByteArray? =
        try {
            inspector?.inspectSshIdentity(address) ?: requireNotNull(setup).inspectDiscoverySshIdentity(address)
        } catch (failure: RouterLocalNetworkPermissionRequired) {
            throw failure
        } catch (failure: RouterWifiRequired) {
            throw failure
        } catch (failure: RouterVpnSocketUnavailable) {
            throw failure
        } catch (_: IOException) {
            null
        }

    private fun discoveryAt(address: String, kind: RouterDiscoveryKind, issue: RouterDiscoveryIssue) =
        RouterDiscoveryResult(address, kind, discoveryId = UUID.randomUUID().toString(), issue = issue)

    private suspend fun installed(endpoint: RouterEndpoint): Installed? {
        val identity = inspectIdentity(endpoint) ?: return null
        ensureOwner()
        if (identity.endpoint != endpoint) {
            identityRejected = true
            return null
        }
        val status = packageStatus(identity) ?: return null
        if (identity.certificateSha256 == currentCertificate) {
            currentAddress = endpoint.address
            return null
        }
        return Installed(identity, status)
    }

    private suspend fun inspectIdentity(endpoint: RouterEndpoint): RouterTlsIdentity? = try {
        transport.requireDiscoveryAccess(endpoint)
        transport.inspectDiscoveryIdentity(endpoint)
    } catch (failure: RouterLocalNetworkPermissionRequired) {
        throw failure
    } catch (failure: RouterVpnSocketUnavailable) {
        throw failure
    } catch (_: RouterWifiRequired) {
        null
    } catch (_: RouterIdentityChanged) {
        identityRejected = true
        null
    } catch (_: SocketTimeoutException) {
        recordIssue(endpoint, RouterDiscoveryIssue.TIMEOUT)
    } catch (_: SSLException) {
        recordIssue(endpoint, RouterDiscoveryIssue.TLS)
    } catch (_: ConnectException) {
        absentApi += endpoint
        null
    } catch (_: IOException) {
        recordIssue(endpoint, RouterDiscoveryIssue.NETWORK)
    }

    private suspend fun packageStatus(identity: RouterTlsIdentity): RouterPackageStatus? {
        val client = transport.discoveryApi(identity)
        val status = try {
            client.packageStatus()
        } catch (failure: RouterUpdateFailure) {
            if (failure.reason == RouterUpdateFailureReason.PACKAGE_VERIFICATION_FAILED) {
                recordUnavailableVerification(identity)
                return null
            }
            recordIssue(identity.endpoint, RouterDiscoveryIssue.PACKAGE_STATUS)
        } catch (_: RouterApiTimeout) {
            recordIssue(identity.endpoint, RouterDiscoveryIssue.TIMEOUT)
        } catch (failure: RouterApiFailure) {
            val issue = when (failure.kind) {
                RouterApiError.IDENTITY -> RouterDiscoveryIssue.TLS
                RouterApiError.NETWORK -> RouterDiscoveryIssue.NETWORK
                else -> RouterDiscoveryIssue.PACKAGE_STATUS
            }
            recordIssue(identity.endpoint, issue)
        } finally {
            client.closeAndAwait()
        }
        ensureOwner()
        return status
    }

    private fun recordUnavailableVerification(identity: RouterTlsIdentity) {
        if (identity.certificateSha256 == currentCertificate) {
            currentAddress = identity.endpoint.address
        } else if (verificationUnavailable == null) {
            verificationUnavailable = identity
        }
    }

    private fun recordIssue(endpoint: RouterEndpoint, issue: RouterDiscoveryIssue): Nothing? {
        unknown = unknownRouterDiscovery(endpoint.address, issue)
        return null
    }
}

internal fun unknownRouterDiscovery(address: String, issue: RouterDiscoveryIssue = RouterDiscoveryIssue.PACKAGE_STATUS) =
    RouterDiscoveryResult(
        address,
        RouterDiscoveryKind.UNKNOWN,
        discoveryId = UUID.randomUUID().toString(),
        issue = issue
    )
