package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class RouterWizardCoordinator(
    private val transport: RouterWizardTransport,
    private val storage: RouterPairingStore,
    private val deviceName: String,
    private val setup: RouterSetupService?,
    private val provisioner: RouterWizardProvisioner,
    private val exportProfile: suspend (String) -> RouterProfileSelection?,
    importRemoteProfile: suspend (String) -> Boolean,
    private val tlsPort: Int = 8443,
    private val preferenceStore: RouterControlPreferenceStore? = null,
    private val beforeRouterSelection: (suspend () -> Unit)? = null,
    importAuthenticatedProfile: (suspend (RouterAuthenticatedProfileImport) -> Boolean)? = null,
    private val readonlyInspector: RouterReadonlySshInspector? = null,
    private val pinClock: () -> Long = ::routerPinClockMs,
    private val applySmartHome: (suspend (Boolean) -> Unit)? = null,
) : AutoCloseable {
    private val mutableState = MutableStateFlow(RouterWizardState())
    val state: StateFlow<RouterWizardState> = mutableState.asStateFlow()
    val installationCatalog: RouterInstallCatalog? get() = setup?.installCatalog
    internal val canInspectRouter: Boolean get() = readonlyInspector != null
    internal val canInstallRouter: Boolean get() = setup != null
    val setupAvailable: Boolean get() = readonlyInspector != null || setup != null && (
        installationCatalog == null || installationCatalog?.defaultSelection != null ||
            installationCatalog?.let { it.schema == 2 && it.availableProtocols.isNotEmpty() } == true
        )
    val supportsHomeAutodetection: Boolean get() = if (mutableState.value.installedInThisWizard) {
        applySmartHome != null && "hysteria2" in mutableState.value.inboundProtocols
    } else {
        provisioner.supportsHomeAutodetection
    }
    val supportsRemoteProfile: Boolean get() = "hysteria2" in mutableState.value.inboundProtocols
    private val operations = RouterWizardOperations(mutableState, pinClock)
    private var identity: RouterTlsIdentity? = null
    private var api: RouterPanelApi? = null
    private var pairedSession: RouterPanelSession? = null
    private var pairing: RouterPairing? = null
    private var resetFoxHoleRequested = false
    private var resetPairingId: String? = null
    private var freshPairingRequired = false
    private var setupPairingSnapshot: Pair<String, String?>? = null
    private var setupPairingMetadataComplete = false
    private var addingNew = false
    private var pairingRetry = false
    val isAddingRouter: Boolean get() = addingNew

    val webReturn = RouterWizardWebReturn(
        state,
        selectedIdentity = { identity },
        selectedClient = { api },
        generation = operations::currentGeneration,
        runOwned = operations::operation,
        ensureOwner = operations::ensureOwner,
        publish = operations::publish,
        fail = operations::fail,
    )

    val installation = RouterWizardInspection(mutableState, operations, setup, readonlyInspector)

    private val records = RouterWizardPairingRecords(
        storage,
        transport,
        deviceName,
        beforeRouterSelection,
        addingNew = { addingNew },
        pairingRetry = { pairingRetry },
        ensureOwner = operations::ensureOwner,
        fail = operations::fail,
    )

    private val discovery = RouterWizardDiscovery(
        mutableState, operations, records, installation, storage, transport, tlsPort, readonlyInspector, setup,
        pairingRetry = { pairingRetry }, selectIdentity = { identity = it }, clearSelection = {
            installation.clearHostKey()
            identity = null
            api?.close()
            api = null
            resetFoxHoleRequested = false
            resetPairingId = null
            freshPairingRequired = false
        },
        openDiscoveredClient = { selected ->
            api?.close()
            api = transport.api(selected)
        },
        openPairingPage = { openDiscovered(false) },
    )

    private val completion = RouterWizardCompletion(
        importRemoteProfile,
        importAuthenticatedProfile,
        preferenceStore,
        applySmartHome,
        ensureOwner = operations::ensureOwner,
        installedHere = { mutableState.value.installedInThisWizard },
        rejectProfile = { operations.fail(RouterWizardError.PROFILE) },
    )

    private val enrollment = RouterWizardEnrollment(
        mutableState, operations, records, installation, setup, pinClock, selectedApi = { api },
        resetting = { resetFoxHoleRequested }, resetAcknowledged = {
            resetFoxHoleRequested = false
            clearResetPairingAfterAcknowledgment()
            freshPairingRequired = true
        },
        completePairing = ::completePairing,
    )
    private val delivery = RouterWizardDelivery(
        mutableState, operations, provisioner, completion, exportProfile, ::prepareFinish,
        selectedPairing = { pairing }, selectedApi = { api }, selectedSession = { pairedSession },
        supportsRemote = { supportsRemoteProfile }, supportsHome = { supportsHomeAutodetection },
        hasProposal = { installation.proposal != null },
    )

    fun hasPhysicalWifi(): Boolean = transport.hasPhysicalWifi()

    fun begin(
        path: RouterWizardPath,
        homeCountry: String?,
        addingNew: Boolean = false,
        keepNotFoundPresentation: Boolean = false
    ) {
        val notFound = mutableState.value.discovery?.takeIf {
            keepNotFoundPresentation && it.kind == RouterDiscoveryKind.NOT_FOUND
        }
        close()
        this.addingNew = addingNew
        if (addingNew) transport.beginAddition()
        mutableState.value = RouterWizardState(
            stage = RouterWizardStage.ADDRESS, path = path, discovery = notFound,
            address = transport.gatewayHint()?.takeIf { routerLanAddress(it) != null }.orEmpty(),
            installSelection = if (path == RouterWizardPath.SETUP) installationCatalog?.defaultSelection else null,
            options = RouterWizardOptions(
                countryCode = homeCountry?.uppercase()?.takeIf { it.matches(Regex("[A-Z]{2}")) }.orEmpty(),
                licenseGeneration = operations.currentLicenseGeneration()
            )
        )
    }

    fun beginPairingRetry() {
        begin(RouterWizardPath.PAIR, null)
        pairingRetry = true
    }

    suspend fun findRouter(openPairing: Boolean = false, excludeCurrent: Boolean = false) = discovery.find(
        openPairing,
        excludeCurrent
    )

    suspend fun connectDiscovered(resetFoxHole: Boolean = false) = operations.operation { openDiscovered(resetFoxHole) }

    private suspend fun openDiscovered(resetFoxHole: Boolean) {
        val found = mutableState.value.discovery ?: operations.fail(RouterWizardError.UNAVAILABLE)
        if (!found.canPair) operations.fail(RouterWizardError.UNAVAILABLE)
        val pinned = identity ?: operations.fail(RouterWizardError.IDENTITY)
        if (pinned.endpoint.address != found.address) operations.fail(RouterWizardError.IDENTITY)
        val legacyVerificationError = found.kind == RouterDiscoveryKind.UNKNOWN
        if (legacyVerificationError) records.verifyLegacyIdentity(resetFoxHole, pinned)
        records.rejectChangedIdentity(pinned)
        if (resetFoxHole && !found.resetSupported) operations.fail(RouterWizardError.UNSUPPORTED)
        api?.close()
        api = transport.api(pinned)
        resetPairingId = if (resetFoxHole) {
            val saved = storage.read()
            try {
                operations.ensureOwner()
                if (saved != null && saved.identity != pinned) operations.fail(RouterWizardError.IDENTITY)
                saved?.id
            } finally { saved?.clear() }
        } else {
            null
        }
        resetFoxHoleRequested = resetFoxHole
        delivery.clearCompletion()
        enrollment.resetInitialAttempt()
        delivery.clearProvisioned()
        setupPairingSnapshot = null
        setupPairingMetadataComplete = false
        operations.publish(
            mutableState.value.copy(
                path = RouterWizardPath.PAIR,
                installedInThisWizard = false,
                autoUpdateUnconfirmed = false,
                stage = if (legacyVerificationError || (found.pinConfigured == true && found.licenseRequired != true)) RouterWizardStage.LOGIN else RouterWizardStage.PIN_SETUP_REQUIRED
            )
        )
    }

    suspend fun installDiscovered() = operations.operation {
        val found = mutableState.value.discovery ?: operations.fail(RouterWizardError.UNAVAILABLE)
        if (found.kind != RouterDiscoveryKind.SSH_AVAILABLE || !installation.hasHostKey) {
            operations.fail(
                RouterWizardError.UNAVAILABLE
            )
        }
        if (setup == null) {
            if (readonlyInspector == null) operations.fail(RouterWizardError.UNAVAILABLE)
            operations.publish(
                mutableState.value.copy(
                    path = RouterWizardPath.SETUP,
                    stage = RouterWizardStage.LOGIN,
                    address = found.address,
                    installSelection = null
                )
            )
            return@operation
        }
        setup.prepareInstallation()
        operations.ensureOwner()
        val catalog = installationCatalog ?: operations.fail(RouterWizardError.UNAVAILABLE)
        val selected = catalog.defaultSelection
        if (selected == null && catalog.schema != 2) operations.fail(RouterWizardError.UNAVAILABLE)
        operations.publish(
            mutableState.value.copy(
                path = RouterWizardPath.SETUP,
                stage = RouterWizardStage.LOGIN,
                address = found.address,
                installSelection = selected,
                compatibility = null
            )
        )
    }

    suspend fun inspectAddress(address: String) = discovery.inspect(address)
    suspend fun inspectSetupAddress(address: String) = discovery.inspect(address)

    suspend fun acceptIdentity() = operations.operation {
        records.requireAdditionCapacity()
        if (mutableState.value.stage != RouterWizardStage.IDENTITY) operations.fail(RouterWizardError.UNAVAILABLE)
        if (mutableState.value.identityChanged) operations.fail(RouterWizardError.IDENTITY)
        if (mutableState.value.path == RouterWizardPath.PAIR) {
            api = transport.api(requireNotNull(identity))
            operations.publish(mutableState.value.copy(stage = RouterWizardStage.LOGIN, error = null))
        } else {
            if (setup == null && readonlyInspector != null) {
                operations.publish(
                    mutableState.value.copy(stage = RouterWizardStage.LOGIN, installSelection = null, error = null)
                )
                return@operation
            }
            if (installationCatalog == null) {
                setup?.prepareInstallation()
                operations.ensureOwner()
            }
            val catalog = installationCatalog ?: operations.fail(RouterWizardError.UNAVAILABLE)
            val selected = mutableState.value.installSelection?.takeIf {
                it.catalogSha256 == catalog.sha256 && catalog.accepts(it.protocols, it.includeServer)
            }
                ?: catalog.defaultSelection
            if (selected == null && catalog.schema != 2) operations.fail(RouterWizardError.UNAVAILABLE)
            operations.publish(
                mutableState.value.copy(
                    stage = RouterWizardStage.LOGIN,
                    installSelection = selected,
                    compatibility = null,
                    error = null
                )
            )
        }
    }

    suspend fun login(secret: CharArray) = enrollment.login(secret)
    suspend fun loginWithKey(
        privateKey: ByteArray,
        passphrase: CharArray
    ) = enrollment.loginWithKey(privateKey, passphrase)

    suspend fun install() = operations.operation {
        if (mutableState.value.stage != RouterWizardStage.INSTALL) operations.fail(RouterWizardError.UNAVAILABLE)
        requireRouterSetupLicense(mutableState.value.options.licenseAccepted)
        if (mutableState.value.options.licenseGeneration != operations.currentLicenseGeneration()) throw RouterLicenseRequired()
        val service = setup ?: operations.fail(RouterWizardError.UNAVAILABLE)
        val plan = requireNotNull(installation.proposal)
        if (plan.binding.selection != mutableState.value.installSelection ||
            !requireNotNull(installationCatalog).matches(plan.binding, plan.openWrtVersion, plan.manifestSha256)
        ) {
            operations.fail(RouterWizardError.UNSUPPORTED)
        }
        val result = try {
            service.install(
                plan.withInitialAutoUpdate(mutableState.value.options.autoUpdateEnabled),
                mutableState.value.options.licenseAccepted,
                operations.progressReporter()
            )
        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
            operations.ensureOwner()
            installation.clearProposal()
            installation.clearHostKey()
            operations.recovery = mutableState.value.copy(
                stage = RouterWizardStage.ADDRESS, fingerprint = "",
                openWrtVersion = "", architecture = "", storageMode = null,
                options = mutableState.value.options.copy(
                    licenseAccepted = false,
                    licenseGeneration = operations.nextLicenseGeneration()
                )
            )
            throw failure
        }
        try {
            operations.ensureOwner()
            installation.clearProposal()
            identity = result.identity
            operations.publish(mutableState.value.copy(installedInThisWizard = true))
            operations.recovery = mutableState.value.copy(
                stage = RouterWizardStage.LOGIN, path = RouterWizardPath.PAIR,
                fingerprint = result.identity.displayFingerprint, identityChanged = false
            )
            api = transport.api(result.identity)
            val bootstrap = result.takeBootstrapCredential()
            if (bootstrap == null) {
                operations.publish(
                    mutableState.value.copy(
                        stage = RouterWizardStage.LOGIN,
                        path = RouterWizardPath.PAIR,
                        fingerprint = result.identity.displayFingerprint,
                        identityChanged = false
                    )
                )
            } else {
                try {
                    val management = requireNotNull(api)
                    operations.awaitInitialManagementReady(management)
                    val session = management.unlock(bootstrap)
                    try {
                        operations.ensureOwner()
                        if (!session.changePinRequired) operations.fail(RouterWizardError.IDENTITY)
                        enrollment.replaceSession(session)
                    } catch (error: Exception) {
                        session.close()
                        throw error
                    }
                    operations.publish(
                        mutableState.value.copy(
                            stage = RouterWizardStage.OPTIONS, path = RouterWizardPath.PAIR, initialPinRequired = true,
                            options = mutableState.value.options.copy(
                                localRules = true,
                                countryCode = if (mutableState.value.options.countryAuto) "" else mutableState.value.options.countryCode
                            ),
                            inboundProtocols = if (plan.binding.selection.includeServer) {
                                setOf(
                                    "hysteria2"
                                )
                            } else {
                                emptySet()
                            },
                            fingerprint = result.identity.displayFingerprint, identityChanged = false,
                            licenseRequired = requireNotNull(
                                enrollment.pinSession
                            ).licenseRequired,
                            licenseVersion = requireNotNull(enrollment.pinSession).licenseVersion
                        )
                    )
                } finally { bootstrap.fill('\u0000') }
            }
        } finally { result.close() }
    }

    suspend fun changePin(newPin: CharArray) = finish(newPin)

    fun options(options: RouterWizardOptions) = delivery.options(options)

    suspend fun finish(newPin: CharArray? = null) = delivery.finish(newPin)

    private suspend fun prepareFinish(newPin: CharArray?) {
        if (mutableState.value.stage !in setOf(RouterWizardStage.OPTIONS, RouterWizardStage.NEW_PIN) || !mutableState.value.options.valid) {
            operations.fail(
                RouterWizardError.UNAVAILABLE
            )
        }
        if (mutableState.value.pinCooldownUntilMs?.let {
                routerPinCooldownRemaining(it, pinClock()) > 0
            } == true
        ) {
            operations.fail(RouterWizardError.LOCKED)
        }
        enrollment.finishInitialPin(newPin)
        if (mutableState.value.installedInThisWizard && !setupPairingMetadataComplete) {
            if (setupPairingSnapshot != null) {
                completeSetupPairingMetadata()
            } else if (pairedSession == null && enrollment.pinSession?.changePinRequired == false) {
                completePairing()
            } else {
                operations.fail(RouterWizardError.UNAVAILABLE)
            }
        }
    }

    private suspend fun clearResetPairingAfterAcknowledgment() {
        val saved = resetPairingId?.let { storage.readById(it) }
        try {
            operations.ensureOwner()
            if (saved != null) {
                if (saved.id != resetPairingId || saved.identity != identity) {
                    operations.fail(
                        RouterWizardError.UNAVAILABLE
                    )
                }
                storage.remove(saved.id)
                operations.ensureOwner()
            }
        } finally { saved?.clear() }
        val remaining = storage.readAll()
        try {
            operations.ensureOwner()
            if (remaining.any { it.id == resetPairingId || it.identity.certificateSha256 == identity?.certificateSha256 }) {
                operations.fail(RouterWizardError.UNAVAILABLE)
            }
        } finally { remaining.forEach(RouterPairing::clear) }
        resetPairingId = null
        pairing?.clear()
        pairing = null
        pairedSession?.close()
        pairedSession = null
    }

    private suspend fun completePairing() {
        val actualApi = requireNotNull(api)
        val actualIdentity = requireNotNull(identity)
        val all = storage.readAll()
        val saved = all.singleOrNull { it.identity.certificateSha256 == actualIdentity.certificateSha256 }?.copy()
        all.forEach(RouterPairing::clear)
        try { operations.ensureOwner() } catch (error: Exception) {
            saved?.clear()
            throw error
        }
        if (freshPairingRequired && saved != null) {
            saved.clear()
            operations.fail(RouterWizardError.UNAVAILABLE)
        }
        val pending = records.pairingForIdentity(saved, actualIdentity)
        storage.selectSaved(pending.id)
        operations.ensureOwner()
        freshPairingRequired = false
        pairing?.clear()
        pairing = pending
        operations.ensureOwner()
        actualApi.createPairing(requireNotNull(enrollment.pinSession), pending)
        operations.ensureOwner()
        pairedSession?.close()
        val session = actualApi.unlockPairing(pending)
        try {
            operations.ensureOwner()
            pairedSession = session
        } catch (error: Exception) {
            session.close()
            throw error
        }
        val active = pending.activated()
        try {
            operations.ensureOwner()
            storage.save(active)
            operations.ensureOwner()
        } finally { active.clear() }
        if (mutableState.value.installedInThisWizard) setupPairingSnapshot = pending.id to saved?.id
        try { actualApi.lock(requireNotNull(enrollment.pinSession)) } finally { enrollment.forgetSession() }
        operations.ensureOwner()
        preferenceStore?.let { store ->
            val old = store.read(pending.id)
            operations.ensureOwner()
            store.save(old.afterSuccessfulPairing())
            operations.ensureOwner()
        }
        if (!mutableState.value.installedInThisWizard) {
            operations.publish(mutableState.value.copy(stage = RouterWizardStage.COMPLETE, pairedId = pending.id))
            return
        }
        completeSetupPairingMetadata()
    }

    private suspend fun completeSetupPairingMetadata() {
        val actualApi = requireNotNull(api)
        val pending = requireNotNull(pairing)
        if (setupPairingSnapshot?.first != pending.id) operations.fail(RouterWizardError.UNAVAILABLE)
        val inbound = provisioner.availableInboundProtocols(actualApi, requireNotNull(pairedSession))
        operations.ensureOwner()
        val country = provisioner.routerCountry(actualApi, requireNotNull(pairedSession))
        operations.ensureOwner()
        val priorPreferences = if (setupPairingSnapshot?.second == pending.id) {
            preferenceStore?.read(
                pending.id
            )
        } else {
            null
        }
        operations.ensureOwner()
        val options = mutableState.value.options.let {
            if (it.countryAuto) {
                it.copy(
                    countryCode = country.orEmpty()
                )
            } else {
                it
            }
        }
            .let { if (priorPreferences != null) it.copy(publicIp = priorPreferences.publicIpConfirmed) else it }
        operations.publish(
            mutableState.value.copy(
                stage = RouterWizardStage.OPTIONS,
                pairedId = pending.id,
                inboundProtocols = inbound,
                options = options,
                routerCountryCode = country
            )
        )
        setupPairingMetadataComplete = true
    }

    override fun close() {
        webReturn.clear()
        operations.cancel()
        installation.clearHostKey()
        enrollment.closeSession()
        pairedSession?.close()
        pairedSession = null
        pairing?.clear()
        pairing = null
        installation.clearProposal()
        installation.clearInspection()
        api?.close()
        api = null
        addingNew = false
        pairingRetry = false
        delivery.clearCompletion()
        enrollment.resetInitialAttempt()
        delivery.clearProvisioned()
        setupPairingSnapshot = null
        setupPairingMetadataComplete = false
        identity = null
        resetFoxHoleRequested = false
        resetPairingId = null
        freshPairingRequired = false
        operations.recovery = null
        mutableState.update {
            it.copy(
                installProgress = null, compatibility = null, busy = false, installedInThisWizard = false, autoUpdateUnconfirmed = false,
                autoUpdateFailure = null, licenseRequired = false, licenseVersion = 0, initialPinRequired = false, pinCooldownUntilMs = null,
                options = it.options.copy(
                    licenseAccepted = false,
                    licenseGeneration = operations.currentLicenseGeneration()
                )
            )
        }
    }
}
