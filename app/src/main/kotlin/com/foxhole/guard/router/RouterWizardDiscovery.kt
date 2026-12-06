package com.foxhole.guard.router

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.ConnectException
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

internal class RouterWizardDiscovery(
    private val mutableState: StateFlow<RouterWizardState>,
    private val operations: RouterWizardOperations,
    private val records: RouterWizardPairingRecords,
    private val installation: RouterWizardInspection,
    private val storage: RouterPairingStore,
    private val transport: RouterWizardTransport,
    private val tlsPort: Int,
    private val readonlyInspector: RouterReadonlySshInspector?,
    private val setup: RouterSetupService?,
    private val pairingRetry: () -> Boolean,
    private val selectIdentity: (RouterTlsIdentity) -> Unit,
    private val clearSelection: () -> Unit,
    private val openDiscoveredClient: (RouterTlsIdentity) -> Unit,
    private val openPairingPage: suspend () -> Unit,
) {
    private var lastDiscoveredEndpoint: RouterEndpoint? = null

    suspend fun find(openPairing: Boolean = false, excludeCurrent: Boolean = false) = operations.operation {
        val result = kotlinx.coroutines.coroutineScope {
            val minimum = launch { kotlinx.coroutines.delay(2000L) }
            try {
                withTimeoutOrNull(12000) {
                    findRouterWithinBudget(excludeCurrent)
                }
            } finally {
                minimum.join()
            }
        }
        operations.ensureOwner()
        if (result == null) {
            operations.ensureOwner()
            operations.publish(
                mutableState.value.copy(
                    stage = RouterWizardStage.ENTRY,
                    discovery = unknownRouterDiscovery(mutableState.value.address, RouterDiscoveryIssue.TIMEOUT)
                )
            )
        } else {
            operations.publish(mutableState.value.copy(address = result.address, discovery = result))
            if (openPairing && result.canPair) openPairingPage()
        }
    }

    private suspend fun findRouterWithinBudget(excludeCurrent: Boolean): RouterDiscoveryResult {
        records.requireAdditionCapacity()
        if (!transport.hasPhysicalWifi()) throw RouterWifiRequired()
        val gateway = transport.gateway()?.takeIf { routerLanAddress(it) != null }?.let { RouterEndpoint(it, tlsPort) }
        val currentCertificate = if (excludeCurrent) {
            storage.read()?.let { pairing ->
                try { pairing.identity.certificateSha256.takeIf { pairing.active } } finally { pairing.clear() }
            }
        } else {
            null
        }
        val saved = storage.readAll()
        val candidates = try {
            (
                listOfNotNull(lastDiscoveredEndpoint, gateway) + saved.map {
                    it.identity.endpoint
                }
                ).distinct().take(MAX_SAVED_ROUTERS + 1)
        } finally { saved.forEach(RouterPairing::clear) }
        operations.ensureOwner()
        clearSelection()
        val notFound = mutableState.value.discovery?.takeIf { it.kind == RouterDiscoveryKind.NOT_FOUND }
        operations.publish(
            mutableState.value.copy(
                stage = RouterWizardStage.ENTRY,
                address = candidates.firstOrNull()?.address.orEmpty(),
                discovery = notFound,
                fingerprint = ""
            )
        )
        operations.recovery = mutableState.value.copy(busy = false)
        val attempt = RouterDiscoveryAttempt(transport, currentCertificate, operations::ensureOwner)
        val installed = attempt.findInstalled(candidates) { candidate ->
            try {
                records.rejectChangedIdentity(candidate)
                true
            } catch (failure: RouterWizardOperations.Failure) {
                if (failure.kind != RouterWizardError.IDENTITY) throw failure
                false
            }
        }
        if (attempt.identityRejected && installed == null) operations.fail(RouterWizardError.IDENTITY)
        val result = when {
            installed != null -> {
                selectIdentity(installed.identity)
                lastDiscoveredEndpoint = installed.identity.endpoint
                installed.result()
            }
            attempt.verificationUnavailable != null -> {
                val candidate = requireNotNull(attempt.verificationUnavailable)
                operations.ensureOwner()
                records.rejectChangedIdentity(candidate)
                selectIdentity(candidate)
                unknownRouterDiscovery(candidate.endpoint.address, RouterDiscoveryIssue.UPDATE_VERIFICATION)
            }
            else -> attempt.unknown ?: attempt.findSetupOrMissing(candidates, readonlyInspector, setup) { key -> installation.takeDiscoveredKey(key) }
        }
        return result
    }

    suspend fun inspect(address: String) = operations.operation {
        records.requireAdditionCapacity()
        val endpoint = try {
            RouterEndpoint(address.trim(), tlsPort)
        } catch (_: IllegalArgumentException) { operations.fail(RouterWizardError.ADDRESS) }
        if (mutableState.value.path == RouterWizardPath.SETUP) {
            installation.clearInspection()
            if (installation.proposal != null) {
                installation.clearProposal()
                installation.clearHostKey()
                operations.publish(
                    mutableState.value.copy(
                        stage = RouterWizardStage.ADDRESS,
                        fingerprint = "",
                        openWrtVersion = "",
                        architecture = "",
                        storageMode = null,
                        options = mutableState.value.options.copy(
                            licenseAccepted = false,
                            licenseGeneration = operations.nextLicenseGeneration()
                        )
                    )
                )
                operations.recovery = mutableState.value.copy(busy = false)
            }
            val installed = try {
                transport.inspectDiscoveryIdentity(endpoint)
            } catch (_: ConnectException) { null }
            if (installed != null) {
                records.rejectChangedIdentity(installed)
                val client = transport.discoveryApi(installed)
                val status = try { client.packageStatus() } finally { client.closeAndAwait() }
                operations.ensureOwner()
                selectIdentity(installed)
                lastDiscoveredEndpoint = installed.endpoint
                openDiscoveredClient(installed)
                operations.publish(
                    mutableState.value.copy(
                        path = RouterWizardPath.PAIR,
                        address = endpoint.address,
                        discovery = RouterDiscoveryResult(
                            endpoint.address,
                            RouterDiscoveryKind.INSTALLED,
                            status.pinConfigured,
                            status.resetSupported,
                            UUID.randomUUID().toString(),
                            issue = if (status.updateVerificationUnavailable) RouterDiscoveryIssue.UPDATE_VERIFICATION else null,
                            packageVersion = status.packageVersion,
                            licenseRequired = status.licenseRequired
                        ),
                        stage = if (status.pinConfigured && status.licenseRequired != true) RouterWizardStage.LOGIN else RouterWizardStage.PIN_SETUP_REQUIRED
                    )
                )
                return@operation
            }
            val candidate = readonlyInspector?.inspectSshIdentity(endpoint.address)
                ?: (setup ?: operations.fail(RouterWizardError.UNAVAILABLE)).inspectSshIdentity(endpoint.address)
            val fingerprint = try {
                operations.ensureOwner()
                require(candidate.size in 1..8192)
                installation.rememberHostKey(candidate)
                "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(candidate))
            } finally { candidate.fill(0) }
            operations.publish(
                mutableState.value.copy(
                    stage = RouterWizardStage.IDENTITY,
                    address = endpoint.address,
                    fingerprint = fingerprint
                )
            )
        } else {
            val candidate = transport.inspectIdentity(endpoint)
            operations.ensureOwner()
            val saved = storage.readAll()
            val changed = records.conflictsWithSavedIdentity(saved, candidate)
            if (!changed && !pairingRetry()) records.rejectChangedIdentity(candidate)
            selectIdentity(candidate)
            operations.publish(
                mutableState.value.copy(
                    stage = RouterWizardStage.IDENTITY,
                    address = endpoint.address,
                    fingerprint = candidate.displayFingerprint,
                    identityChanged = changed
                )
            )
        }
    }
}
