package com.foxhole.guard.router

import android.net.ConnectivityManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal data class RouterSetupPayload(
    val variant: RouterInstallVariant?,
    val budgets: Map<RouterStorageMode, RouterInstallBudget>,
    val installer: RouterVerifiedInstallScript,
    val baseUrl: String,
    val packagesByMode: Map<RouterStorageMode, List<RouterPackageIdentity>>,
    val compact: RouterCompactPayload? = null,
)

internal interface RouterSetupRelease {
    val catalog: RouterInstallCatalog?
    val supportedPlatforms: Set<RouterPlatform>
    suspend fun initialize()
    suspend fun verifyCompatibility(system: RouterSystemInspection) {
        throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
    }
    suspend fun bundlePlan(payload: RouterSetupPayload, proposal: RouterInstallProposal): RouterInstallBundlePlan =
        throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
    fun requiresInstalledPackageSnapshot(system: RouterSystemInspection): Boolean = false
    suspend fun payload(system: RouterSystemInspection, selection: RouterInstallProtocolSelection): RouterSetupPayload
    suspend fun payload(
        system: RouterSystemInspection,
        selection: RouterInstallProtocolSelection,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterSetupPayload = payload(system, selection)
}

internal class WifiRouterSetupService(
    private val release: RouterSetupRelease,
    private val connection: (String, ByteArray?) -> RouterSshClient,
    private val requireAccess: () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val commandSource: (
        RouterSshClient,
        RouterSetupPayload,
        RouterInstallProposal
    ) -> RouterInstallCommandSource =
        { _, payload, _ -> RouterInstallCommandSource.github(payload.baseUrl) },
    private val deviceBundleProvider: RouterDeviceInstallBundleProvider? = null,
    private val inspectionLifetimeMs: Long = 120_000,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
) : RouterSetupService {
    override val installCatalog: RouterInstallCatalog? get() = release.catalog

    override suspend fun prepareInstallation() = release.initialize()

    override suspend fun inspectSshIdentity(address: String): ByteArray = inspectSshIdentity(address, true)

    override suspend fun inspectDiscoverySshIdentity(address: String): ByteArray = inspectSshIdentity(address, false)

    private suspend fun inspectSshIdentity(address: String, initializeRelease: Boolean): ByteArray {
        requireAccess()
        val observed = try {
            routerIo(io) { operation ->
                connection(address, null).use { client ->
                    operation.register(client)
                    client.observeHostKey(initializeRelease)
                }
            }
        } catch (_: RouterSshFailure) { throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE) }
        return try {
            if (initializeRelease) release.initialize()
            observed
        } catch (failure: Exception) {
            observed.fill(0)
            throw failure
        }
    }

    override suspend fun precheck(address: String, hostKey: ByteArray, password: CharArray): RouterSetupInspection =
        precheckCredentials(address, hostKey, password, null)

    override suspend fun precheckWithKey(
        address: String,
        hostKey: ByteArray,
        privateKey: ByteArray,
        passphrase: CharArray
    ): RouterSetupInspection = precheckCredentials(address, hostKey, passphrase, privateKey)

    private suspend fun precheckCredentials(
        address: String,
        hostKey: ByteArray,
        secret: CharArray,
        privateKey: ByteArray?
    ): RouterSetupInspection =
        withInspectionCredentials(secret, privateKey) {
            requireAccess()
            val catalog = release.catalog ?: throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
            val inspected = retainedRouterIo(io) { register ->
                val opened = connection(address, hostKey).also { register(it) }
                if (privateKey == null) opened.connect(secret) else opened.connectWithKey(privateKey, secret)
                InspectedRouter(opened, inspectRouterSystem(opened, release.supportedPlatforms))
            }
            try {
                release.verifyCompatibility(inspected.facts)
                retainedRouterIo(io) { register ->
                    register(inspected)
                    inspected.client.requireCurrent()
                    SshInspectionTransaction(
                        address,
                        inspected,
                        catalog.sha256,
                        catalog.manifestSha256,
                        io,
                        inspectionLifetimeMs,
                        elapsedMs,
                        requireAccess
                    )
                }
            } catch (failure: Exception) {
                inspected.close()
                throw failure
            }
        }

    override suspend fun planInspection(
        inspection: RouterSetupInspection,
        selection: RouterInstallProtocolSelection,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal {
        val owned = inspection as? SshInspectionTransaction ?: throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
        try {
            requireAccess()
            val catalog = release.catalog ?: throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
            require(
                selection.catalogSha256 == catalog.sha256 && catalog.accepts(selection.protocols, selection.includeServer) &&
                    owned.catalogSha256 == catalog.sha256 && owned.manifestSha256 == catalog.manifestSha256
            )
            val system = retainedRouterIo(io) { register -> owned.take().also { register(it) } }
            try {
                val fresh = retainedRouterIo(io) { register ->
                    register(system)
                    system.client.requireCurrent()
                    inspectRouterSystem(system.client, release.supportedPlatforms).let { facts ->
                        require(facts.sameSystem(owned.system))
                        val selectedFacts = if (catalog.schema == 2) {
                            facts.copy(
                                compactBackupBytes = parseRouterCompactBackupBytes(
                                    system.client.readCompactBackupBytes()
                                )
                            )
                        } else {
                            facts
                        }
                        InspectedRouter(system.takeClient(), selectedFacts)
                    }
                }
                try {
                    release.verifyCompatibility(fresh.facts)
                    return createProposal(owned.address, fresh, selection, onProgress)
                } catch (failure: Exception) {
                    fresh.close()
                    throw failure
                }
            } catch (_: RouterInspectionFailure) {
                throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
            } catch (_: RouterSshFailure) {
                throw RouterSetupFailure(
                    RouterWizardError.SSH_UNAVAILABLE
                )
            } finally { system.close() }
        } finally { owned.close() }
    }

    private suspend fun createProposal(
        address: String,
        system: InspectedRouter,
        selection: RouterInstallProtocolSelection,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal {
        val catalog = release.catalog ?: throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
        val facts = if (release.requiresInstalledPackageSnapshot(system.facts)) {
            system.facts.copy(
                installedPackages = RouterInstalledPackageSnapshot.parse(
                    system.client.read(RouterReadCommand.INSTALLED_PACKAGE_DATABASE)
                )
            )
        } else {
            system.facts
        }
        val payload = release.payload(facts, selection, onProgress)
        system.client.requireCurrent()
        val budget = completeRouterBudget(payload.budgets)
        val mode = chooseRouterStorage(system.facts.resources, budget) ?: throw RouterSetupFailure(RouterWizardError.STORAGE)
        val variant = payload.variant
        val compact = payload.compact?.modes?.get(mode)?.binding
        val binding = if (compact != null) {
            RouterInstallBinding(
                selection, compact.platform.id, system.facts.platform.architecture,
                mode, null, null, null, null, compact.budgetSha256, system.facts.platform.target, compact
            )
        } else {
            requireNotNull(variant).let {
                RouterInstallBinding(
                    selection, it.id, system.facts.platform.architecture, mode,
                    it.coreProducerSha256, it.coreBinarySha256, it.coreSourceSha256, it.capabilitiesSha256,
                    requireNotNull(it.modes[mode]).sha256, system.facts.platform.target
                )
            }
        }
        require(catalog.matches(binding, system.facts.openWrtVersion, catalog.manifestSha256))
        val transaction = SshInstallTransaction(address, system.takeClient(), facts, payload, budget, binding)
        return RouterInstallProposal(
            system.facts.openWrtVersion,
            binding.architecture,
            mode,
            catalog.manifestSha256,
            transaction,
            binding
        )
    }

    override suspend fun inspect(
        address: String,
        hostKey: ByteArray,
        password: CharArray,
        selection: RouterInstallProtocolSelection
    ): RouterInstallProposal = inspect(address, hostKey, password, selection, false) {}

    override suspend fun inspect(
        address: String,
        hostKey: ByteArray,
        password: CharArray,
        selection: RouterInstallProtocolSelection,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal =
        inspect(address, hostKey, password, selection, false, onProgress)

    override suspend fun inspect(
        address: String,
        hostKey: ByteArray,
        password: CharArray,
        selection: RouterInstallProtocolSelection,
        licenseAccepted: Boolean,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal =
        inspectCredentials(address, hostKey, password, null, selection, onProgress)

    override suspend fun inspectWithKey(
        address: String,
        hostKey: ByteArray,
        privateKey: ByteArray,
        passphrase: CharArray,
        selection: RouterInstallProtocolSelection,
        licenseAccepted: Boolean,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal =
        inspectCredentials(address, hostKey, passphrase, privateKey, selection, onProgress)

    private suspend fun inspectCredentials(
        address: String,
        hostKey: ByteArray,
        password: CharArray,
        privateKey: ByteArray?,
        selection: RouterInstallProtocolSelection,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal =
        withInspectionCredentials(password, privateKey) {
            requireAccess()
            val catalog = release.catalog ?: throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
            require(
                selection.catalogSha256 == catalog.sha256 && catalog.accepts(selection.protocols, selection.includeServer)
            )
            val system = retainedRouterIo(io) { register ->
                val opened = connection(address, hostKey).also { register(it) }
                if (privateKey == null) opened.connect(password) else opened.connectWithKey(privateKey, password)
                InspectedRouter(
                    opened,
                    inspectRouterSystem(opened, release.supportedPlatforms).let { facts ->
                        if (catalog.schema == 2) {
                            facts.copy(
                                compactBackupBytes = parseRouterCompactBackupBytes(opened.readCompactBackupBytes())
                            )
                        } else {
                            facts
                        }
                    }
                )
            }
            try {
                createProposal(address, system, selection, onProgress)
            } catch (failure: Exception) {
                try { system.closeAndAwait() } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
                throw failure
            }
        }

    private suspend fun inspectTransferConnectivity(transaction: SshInstallTransaction): RouterInstallConnectivity =
        retainedRouterIo(io) { register ->
            register(transaction)
            val internet = transaction.client.internetAccess()
            val facts = if (internet == RouterInternetAccess.NO_INTERNET) {
                parseRouterBundleTransferFacts(
                    transaction.client.read(RouterReadCommand.BUNDLE_TRANSFER_FACTS)
                )
            } else {
                null
            }
            RouterInstallConnectivity(transaction, internet, facts)
        }

    private suspend fun prepareOfflineBundle(
        proposal: RouterInstallProposal,
        transaction: SshInstallTransaction,
        onProgress: (RouterInstallProgress) -> Unit,
    ): OfflineInstallBundle? {
        val provider = deviceBundleProvider ?: return null
        val observed = inspectTransferConnectivity(transaction)
        if (observed.internet == RouterInternetAccess.UNKNOWN) throw RouterSetupFailure(RouterWizardError.NETWORK)
        if (observed.internet != RouterInternetAccess.NO_INTERNET) return null
        val facts = requireNotNull(observed.facts)
        val workingRam = transaction.budget.workingRam(proposal.storageMode)
        return OfflineInstallBundle(
            provider.prepare(release, transaction.payload, proposal, facts, workingRam, onProgress),
            facts
        )
    }

    override suspend fun install(proposal: RouterInstallProposal): RouterInstallResult = install(proposal, false) {}

    override suspend fun install(proposal: RouterInstallProposal, onProgress: (RouterInstallProgress) -> Unit): RouterInstallResult =
        install(proposal, false, onProgress)

    override suspend fun install(
        proposal: RouterInstallProposal,
        licenseAccepted: Boolean,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallResult {
        requireRouterSetupLicense(licenseAccepted)
        requireAccess()
        val catalog = release.catalog ?: throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
        val transaction = proposal.transaction as? SshInstallTransaction ?: throw RouterSetupFailure(RouterWizardError.INSTALL)
        require(
            transaction.binding == proposal.binding && catalog.matches(proposal.binding, proposal.openWrtVersion, proposal.manifestSha256)
        )
        check(transaction.started.compareAndSet(false, true))
        var localBundle: RouterDeviceInstallBundle? = null
        val result = try {
            val offline = prepareOfflineBundle(proposal, transaction, onProgress)
            localBundle = offline?.bundle
            retainedRouterIo(io) { register ->
                register(transaction)
                val staging = StagedInstallBundle(transaction, release.supportedPlatforms)
                try {
                    val current = verifyInstallSystem(transaction, release.supportedPlatforms)
                    val budget = transaction.payload.compact?.modes?.get(proposal.storageMode)?.resources(requireNotNull(current.compactBackupBytes))
                        ?: transaction.budget
                    if (!routerStorageFits(
                            current.resources,
                            budget,
                            proposal.storageMode
                        )
                    ) {
                        throw RouterSetupFailure(RouterWizardError.STORAGE)
                    }
                    val downloaded = localBundle
                    val source = if (downloaded != null) {
                        staging.source(
                            downloaded,
                            requireNotNull(offline).facts,
                            current,
                            budget,
                            proposal.storageMode,
                            onProgress
                        )
                    } else {
                        commandSource(transaction.client, transaction.payload, proposal)
                    }
                    transaction.client.install(
                        transaction.payload.installer,
                        RouterInstallCommand(
                            source,
                            proposal.manifestSha256,
                            proposal.storageMode,
                            proposal.binding.selection.protocols,
                            proposal.binding.selection.includeServer,
                            licenseAccepted = licenseAccepted,
                            initialAutoUpdateEnabled = proposal.initialAutoUpdateEnabled
                        ),
                        onProgress
                    )
                    staging.close()
                    requireAccess()
                    onProgress(RouterInstallProgress(RouterInstallProgressStage.CHECK))
                    verifyRouterInstalledPackage(
                        transaction.client.read(RouterReadCommand.PACKAGE_MANIFEST),
                        proposal.binding,
                        current,
                        requireNotNull(transaction.payload.packagesByMode[proposal.storageMode]),
                        transaction.payload.variant?.serverProducer?.sha256
                    )
                    val identity = routerIdentityFromSshCertificate(
                        transaction.address,
                        transaction.client.read(RouterReadCommand.MOBILE_CERTIFICATE)
                    )
                    val bootstrap = routerBootstrapCredential(transaction.client.bootstrapEnrollment())
                    RouterInstallResult(identity, bootstrap)
                } catch (failure: RouterSshFailure) {
                    staging.closeOnFailure(failure)
                    throw RouterSetupFailure(RouterWizardError.INSTALL)
                } catch (failure: Exception) {
                    staging.closeOnFailure(failure)
                    throw failure
                } finally { try { staging.close() } finally { transaction.close() } }
            }
        } catch (failure: Throwable) {
            val cleanup = closeInstallResources(localBundle, transaction)
            if (cleanup != null && cleanup !== failure) failure.addSuppressed(cleanup)
            throw failure
        }
        closeInstallResources(localBundle, transaction)?.let { throw it }
        return result
    }

    companion object {
        fun forWifi(
            manager: ConnectivityManager,
            release: RouterSetupRelease,
            protection: RouterSocketProtection,
            requireAccess: () -> Unit,
            commandSource: (RouterSshClient, RouterSetupPayload, RouterInstallProposal) -> RouterInstallCommandSource =
                { _, payload, _ -> RouterInstallCommandSource.github(payload.baseUrl) },
            deviceBundleProvider: RouterDeviceInstallBundleProvider? = null,
        ): WifiRouterSetupService = WifiRouterSetupService(release, { address, key ->
            val endpoint = RouterEndpoint(address, 22)
            val wifi = RouterWifiConnection.select(manager, endpoint, protection, requireAccess)
            RouterSshConnection(endpoint.socketAddress(), "foxhole-router-$address", key, wifi)
        }, requireAccess, commandSource = commandSource, deviceBundleProvider = deviceBundleProvider)
    }
}

private class RouterInstallConnectivity(
    private val transaction: SshInstallTransaction,
    val internet: RouterInternetAccess,
    val facts: RouterBundleTransferFacts?
) : AutoCloseable {
    override fun close() { transaction.close() }
}

private class InspectedRouter(client: RouterSshClient, val facts: RouterSystemInspection) : Closeable {
    private val owned = AtomicReference<RouterSshClient?>(client)
    val client: RouterSshClient get() = owned.get() ?: throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
    fun takeClient(): RouterSshClient = owned.getAndSet(null) ?: throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
    private val retired = AtomicReference<RouterSshClient?>()
    private val cleanup = RouterTransportCleanup(
        invalidate = { retired.set(owned.getAndSet(null)) },
        cleanup = { retired.getAndSet(null)?.close() }
    )
    override fun close() { cleanup.close() }
    suspend fun closeAndAwait() { cleanup.closeAndAwait() }
}

private class SshInspectionTransaction(
    override val address: String,
    inspected: InspectedRouter,
    override val catalogSha256: String,
    override val manifestSha256: String,
    io: CoroutineDispatcher,
    lifetimeMs: Long,
    private val elapsedMs: () -> Long,
    private val requireAccess: () -> Unit,
) : RouterSetupInspection, Closeable {
    override val system = inspected.facts
    private val owned = AtomicReference<InspectedRouter?>(inspected)
    private val expiresMs = Math.addExact(elapsedMs(), lifetimeMs.also { require(it in 1..300_000) })
    private val scope = CoroutineScope(SupervisorJob() + io)
    init {
        scope.launch {
            while (owned.get() != null) {
                delay(minOf(1000L, lifetimeMs))
                try { requireCurrent() } catch (_: Exception) {
                    close()
                    break
                }
            }
        }
    }
    override fun requireCurrent() {
        try {
            requireAccess()
            if (elapsedMs() >= expiresMs) throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
            (owned.get() ?: throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)).client.requireCurrent()
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }
    fun take(): InspectedRouter {
        requireCurrent()
        val result = owned.getAndSet(null) ?: throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
        scope.cancel()
        return result
    }
    override fun close() {
        owned.getAndSet(null)?.close()
        scope.cancel()
    }
}

private suspend fun closeInstallResources(
    bundle: RouterDeviceInstallBundle?,
    transaction: SshInstallTransaction,
): Throwable? {
    val bundleFailure = runCatching { bundle?.close() }.exceptionOrNull()
    return try {
        transaction.closeAndAwait()
        bundleFailure
    } catch (cleanup: Throwable) {
        if (bundleFailure == null) return cleanup
        if (bundleFailure !== cleanup) bundleFailure.addSuppressed(cleanup)
        bundleFailure
    }
}

private class SshInstallTransaction(
    val address: String,
    val client: RouterSshClient,
    val system: RouterSystemInspection,
    val payload: RouterSetupPayload,
    val budget: RouterInstallBudget,
    val binding: RouterInstallBinding
) : Closeable {
    val started = AtomicBoolean()
    private val cleanup = RouterTransportCleanup(cleanup = { client.close() })
    override fun close() { cleanup.close() }
    suspend fun closeAndAwait() { cleanup.closeAndAwait() }
}

internal fun completeRouterBudget(modes: Map<RouterStorageMode, RouterInstallBudget>): RouterInstallBudget {
    val flash = modes[RouterStorageMode.FLASH]
    val ram = modes[RouterStorageMode.RAM]
    require(flash != null || ram != null)
    return RouterInstallBudget(
        flash?.flashPersistentBytes ?: Long.MAX_VALUE,
        ram?.ramPersistentBytes ?: Long.MAX_VALUE,
        flash?.flashWorkingMemoryBytes ?: Long.MAX_VALUE,
        ram?.ramWorkingMemoryBytes ?: Long.MAX_VALUE
    )
}

internal fun routerStorageFits(facts: RouterResourceFacts, budget: RouterInstallBudget, mode: RouterStorageMode): Boolean {
    val flash = if (mode == RouterStorageMode.FLASH) budget.flashPersistentBytes else budget.ramPersistentBytes
    val ram = if (mode == RouterStorageMode.FLASH) budget.flashWorkingMemoryBytes else budget.ramWorkingMemoryBytes
    return flash > 0 && ram > 0 && facts.availableFlashBytes >= flash && facts.availableRamBytes >= ram
}

internal fun routerIdentityFromSshCertificate(address: String, pem: ByteArray): RouterTlsIdentity {
    if (pem.size !in 1..32768) throw IOException("router_certificate_invalid")
    val certificates = CertificateFactory.getInstance("X.509").generateCertificates(ByteArrayInputStream(pem))
    val certificate = certificates.singleOrNull() as? X509Certificate ?: throw IOException("router_certificate_invalid")
    certificate.checkValidity()
    require(certificate.encoded.size <= 16384)
    return RouterTlsIdentity(RouterEndpoint(address), sha256RouterCertificate(certificate.encoded))
}

internal class WifiRouterReadonlyInspector(
    private val connection: (String, ByteArray?) -> RouterSshClient,
    private val requireAccess: () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : RouterReadonlySshInspector {
    override suspend fun inspectSshIdentity(address: String): ByteArray {
        requireAccess()
        return routerIo(io) { operation ->
            connection(address, null).use { client ->
                operation.register(client)
                try {
                    client.connectForDiscovery()
                    throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
                } catch (candidate: RouterSshTrustRequired) { candidate.key }
            }
        }
    }

    override suspend fun inspect(address: String, hostKey: ByteArray, password: CharArray): RouterReadonlyInspection =
        inspectCredentials(address, hostKey, password, null)

    override suspend fun inspectWithKey(
        address: String,
        hostKey: ByteArray,
        privateKey: ByteArray,
        passphrase: CharArray
    ): RouterReadonlyInspection = inspectCredentials(address, hostKey, passphrase, privateKey)

    private suspend fun inspectCredentials(
        address: String,
        hostKey: ByteArray,
        secret: CharArray,
        privateKey: ByteArray?
    ): RouterReadonlyInspection = try {
        requireAccess()
        routerIo(io) { operation ->
            connection(address, hostKey).use { client ->
                operation.register(client)
                if (privateKey == null) client.connect(secret) else client.connectWithKey(privateKey, secret)
                inspectReadonlyRouterSystem(client)
            }
        }
    } catch (_: RouterInspectionFailure) {
        throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
    } catch (_: RouterSshAuthenticationFailed) {
        throw RouterSetupFailure(RouterWizardError.PASSWORD)
    } catch (_: RouterSshFailure) {
        throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
    } finally {
        secret.fill('\u0000')
        privateKey?.fill(0)
    }

    companion object {
        fun forWifi(
            manager: ConnectivityManager,
            protection: RouterSocketProtection,
            requireAccess: () -> Unit
        ): WifiRouterReadonlyInspector = WifiRouterReadonlyInspector({ address, key ->
            val endpoint = RouterEndpoint(address, 22)
            val wifi = RouterWifiConnection.select(manager, endpoint, protection, requireAccess)
            RouterSshConnection(endpoint.socketAddress(), "foxhole-router-$address", key, wifi)
        }, requireAccess)
    }
}

private inline fun <T> withInspectionCredentials(secret: CharArray, privateKey: ByteArray?, inspect: () -> T): T {
    try {
        return inspect()
    } catch (failure: Exception) {
        throw when (failure) {
            is RouterInspectionFailure -> RouterSetupFailure(RouterWizardError.UNSUPPORTED)
            is RouterSshAuthenticationFailed -> RouterSetupFailure(RouterWizardError.PASSWORD)
            is RouterSshFailure -> RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
            else -> failure
        }
    } finally {
        secret.fill('\u0000')
        privateKey?.fill(0)
    }
}

private fun verifyInstallSystem(transaction: SshInstallTransaction, supported: Set<RouterPlatform>): RouterSystemInspection {
    val current = inspectRouterSystem(transaction.client, supported).let { facts ->
        if (transaction.binding.compact != null) {
            facts.copy(
                compactBackupBytes = parseRouterCompactBackupBytes(
                    transaction.client.readCompactBackupBytes()
                )
            )
        } else {
            facts
        }
    }
    require(current.sameSystem(transaction.system))
    transaction.system.installedPackages?.let { planned ->
        val now = RouterInstalledPackageSnapshot.parse(
            transaction.client.read(RouterReadCommand.INSTALLED_PACKAGE_DATABASE)
        )
        require(now.sha256 == planned.sha256 && now.bytes == planned.bytes)
    }
    return current
}

private fun verifyStagedInstall(
    transaction: SshInstallTransaction,
    supported: Set<RouterPlatform>,
    current: RouterSystemInspection,
    budget: RouterInstallBudget,
    mode: RouterStorageMode,
    downloaded: RouterDeviceInstallBundle,
    fresh: RouterBundleTransferFacts,
    workingRam: Long,
    requiredTmp: Long,
) {
    val staged = inspectRouterSystem(transaction.client, supported)
    require(staged.sameSystem(current))
    if (!routerStorageFits(
            staged.resources,
            budget,
            mode
        ) ||
        staged.resources.availableRamBytes < Math.addExact(workingRam, downloaded.plan.transportWorkingRamBytes)
    ) {
        throw RouterSetupFailure(RouterWizardError.STORAGE)
    }
    val stagedTransfer = parseRouterBundleTransferFacts(
        transaction.client.read(RouterReadCommand.BUNDLE_TRANSFER_FACTS)
    )
    require(stagedTransfer.bootId == fresh.bootId)
    if (stagedTransfer.availableTmpBytes < requiredTmp - downloaded.plan.stagingBytes) {
        throw RouterSetupFailure(RouterWizardError.STORAGE)
    }
}

private fun RouterSshClient.observeHostKey(initializeRelease: Boolean): ByteArray =
    try {
        if (initializeRelease) connect(null) else connectForDiscovery()
        throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
    } catch (candidate: RouterSshTrustRequired) { candidate.key }

private class OfflineInstallBundle(val bundle: RouterDeviceInstallBundle, val facts: RouterBundleTransferFacts)

private fun RouterInstallBudget.workingRam(mode: RouterStorageMode): Long =
    if (mode == RouterStorageMode.FLASH) flashWorkingMemoryBytes else ramWorkingMemoryBytes

private class StagedInstallBundle(private val transaction: SshInstallTransaction, private val supported: Set<RouterPlatform>) : AutoCloseable {
    private var remoteBundle: RouterRemoteInstallBundle? = null

    fun source(
        downloaded: RouterDeviceInstallBundle,
        facts: RouterBundleTransferFacts,
        current: RouterSystemInspection,
        budget: RouterInstallBudget,
        mode: RouterStorageMode,
        onProgress: (RouterInstallProgress) -> Unit,
    ): RouterInstallCommandSource {
        val fresh = parseRouterBundleTransferFacts(
            transaction.client.read(RouterReadCommand.BUNDLE_TRANSFER_FACTS)
        )
        require(fresh.bootId == facts.bootId)
        val workingRam = budget.workingRam(mode)
        val requiredRam = routerInstallBundleRequiredRam(workingRam, downloaded.plan)
        val requiredTmp = routerInstallBundleRequiredTmp(workingRam, downloaded.plan)
        remoteBundle = transaction.client.stageInstallBundle(downloaded, fresh, requiredRam, requiredTmp, onProgress)
        verifyStagedInstall(
            transaction, supported, current, budget, mode,
            downloaded, fresh, workingRam, requiredTmp,
        )
        return RouterInstallCommandSource.bundle(requireNotNull(remoteBundle).path)
    }

    override fun close() {
        remoteBundle?.close()
        remoteBundle = null
    }

    fun closeOnFailure(failure: Exception) {
        try { remoteBundle?.close() } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
        remoteBundle = null
    }
}
