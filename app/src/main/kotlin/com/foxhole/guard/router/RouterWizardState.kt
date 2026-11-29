package com.foxhole.guard.router

internal enum class RouterWizardPath { SETUP, PAIR }
internal enum class RouterWizardStage { ENTRY, ADDRESS, IDENTITY, PROTOCOLS, LOGIN, CHECKING, COMPATIBILITY, INSTALL, NEW_PIN, OPTIONS, FINISHING, COMPLETE, PIN_SETUP_REQUIRED, INSPECTED }
internal enum class RouterWizardError { WIFI, VPN_ACTIVE, HOME_VPN, LOCAL_NETWORK_PERMISSION, SSH_UNAVAILABLE, ADDRESS, IDENTITY, PASSWORD, PIN, LOCKED, UNSUPPORTED, STORAGE, INSTALL, NETWORK, SAVE, PROFILE, PROFILE_EXPORT, UNAVAILABLE, LICENSE, LIMIT }
internal class RouterSetupFailure(val kind: RouterWizardError) : java.io.IOException("router_setup_failed")

internal data class RouterWizardOptions(
    val profileId: String? = null,
    val countryCode: String = "",
    val countryAuto: Boolean = true,
    val countrySitesDirect: Boolean = true,
    val homeAutodetection: Boolean = false,
    val registerPhone: Boolean = true,
    val publicIp: Boolean = false,
    val createRemoteProfile: Boolean = false,
    val autoUpdateEnabled: Boolean = true,
    val licenseAccepted: Boolean = false,
    val licenseGeneration: Long = 0,
    val localRules: Boolean? = null,
) {
    val valid: Boolean get() = (countryAuto && countryCode.isEmpty() || countryCode.matches(Regex("[A-Z]{2}"))) &&
        (!createRemoteProfile || publicIp) &&
        (!homeAutodetection || publicIp && createRemoteProfile)
}

internal data class RouterWizardState(
    val stage: RouterWizardStage = RouterWizardStage.ENTRY,
    val path: RouterWizardPath = RouterWizardPath.PAIR,
    val address: String = "192.168.1.1",
    val fingerprint: String = "",
    val identityChanged: Boolean = false,
    val openWrtVersion: String = "",
    val architecture: String = "",
    val storageMode: RouterStorageMode? = null,
    val compatibility: RouterSystemInspection? = null,
    val installSelection: RouterInstallProtocolSelection? = null,
    val options: RouterWizardOptions = RouterWizardOptions(),
    val routerCountryCode: String? = null,
    val installProgress: RouterInstallProgress? = null,
    val discovery: RouterDiscoveryResult? = null,
    val error: RouterWizardError? = null,
    val busy: Boolean = false,
    val remoteProfileCreated: Boolean = false,
    val remoteReady: Boolean = false,
    val inboundProtocols: Set<String> = emptySet(),
    val pairedId: String? = null,
    val installedInThisWizard: Boolean = false,
    val autoUpdateUnconfirmed: Boolean = false,
    val autoUpdateFailure: RouterUpdateFailureReason? = null,
    val licenseRequired: Boolean = false,
    val licenseVersion: Int = 0,
    val initialPinRequired: Boolean = false,
    val pinCooldownUntilMs: Long? = null,
)

internal class RouterInstallProposal(
    val openWrtVersion: String,
    val architecture: String,
    val storageMode: RouterStorageMode,
    val manifestSha256: String,
    val transaction: AutoCloseable,
    val binding: RouterInstallBinding,
    val initialAutoUpdateEnabled: Boolean = true,
) : AutoCloseable {
    init {
        require(
            openWrtVersion.length in 1..32 && architecture.length in 1..64 &&
                openWrtVersion.none(Char::isISOControl) && architecture.none(Char::isISOControl)
        )
        require(manifestSha256.matches(Regex("[a-f0-9]{64}")))
        require(binding.architecture == architecture && binding.storageMode == storageMode)
    }
    fun withInitialAutoUpdate(enabled: Boolean): RouterInstallProposal =
        if (initialAutoUpdateEnabled == enabled) {
            this
        } else {
            RouterInstallProposal(
                openWrtVersion,
                architecture,
                storageMode,
                manifestSha256,
                transaction,
                binding,
                enabled,
            )
        }
    override fun close() { transaction.close() }
}

internal interface RouterSetupService {
    val installCatalog: RouterInstallCatalog?
    suspend fun inspectSshIdentity(address: String): ByteArray
    suspend fun inspectDiscoverySshIdentity(address: String): ByteArray = inspectSshIdentity(address)
    suspend fun prepareInstallation() = Unit
    suspend fun precheck(address: String, hostKey: ByteArray, password: CharArray): RouterSetupInspection {
        password.fill('\u0000')
        throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
    }
    suspend fun precheckWithKey(
        address: String,
        hostKey: ByteArray,
        privateKey: ByteArray,
        passphrase: CharArray
    ): RouterSetupInspection {
        privateKey.fill(0)
        passphrase.fill('\u0000')
        throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
    }
    suspend fun planInspection(
        inspection: RouterSetupInspection,
        selection: RouterInstallProtocolSelection,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal =
        throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
    suspend fun inspect(
        address: String,
        hostKey: ByteArray,
        password: CharArray,
        selection: RouterInstallProtocolSelection
    ): RouterInstallProposal
    suspend fun inspectWithKey(
        address: String,
        hostKey: ByteArray,
        privateKey: ByteArray,
        passphrase: CharArray,
        selection: RouterInstallProtocolSelection,
        licenseAccepted: Boolean,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal {
        privateKey.fill(0)
        passphrase.fill('\u0000')
        throw RouterSetupFailure(RouterWizardError.SSH_UNAVAILABLE)
    }
    suspend fun install(proposal: RouterInstallProposal): RouterInstallResult
    suspend fun inspect(
        address: String,
        hostKey: ByteArray,
        password: CharArray,
        selection: RouterInstallProtocolSelection,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal = inspect(
        address,
        hostKey,
        password,
        selection
    )
    suspend fun install(
        proposal: RouterInstallProposal,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallResult = install(
        proposal
    )
    suspend fun inspect(
        address: String,
        hostKey: ByteArray,
        password: CharArray,
        selection: RouterInstallProtocolSelection,
        licenseAccepted: Boolean
    ): RouterInstallProposal = inspect(
        address,
        hostKey,
        password,
        selection,
        licenseAccepted
    ) {}
    suspend fun inspect(
        address: String,
        hostKey: ByteArray,
        password: CharArray,
        selection: RouterInstallProtocolSelection,
        licenseAccepted: Boolean,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallProposal {
        return inspect(address, hostKey, password, selection, onProgress)
    }
    suspend fun install(proposal: RouterInstallProposal, licenseAccepted: Boolean): RouterInstallResult =
        install(proposal, licenseAccepted) {}
    suspend fun install(
        proposal: RouterInstallProposal,
        licenseAccepted: Boolean,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterInstallResult {
        requireRouterSetupLicense(licenseAccepted)
        return install(proposal, onProgress)
    }
}

internal class RouterInstallResult(val identity: RouterTlsIdentity, bootstrapCredential: CharArray? = null) : AutoCloseable {
    private var bootstrap: CharArray? = try {
        bootstrapCredential?.also { require(validRouterPin(it)) }?.copyOf()
    } finally { bootstrapCredential?.fill('\u0000') }
    fun takeBootstrapCredential(): CharArray? = bootstrap.also { bootstrap = null }
    override fun close() {
        bootstrap?.fill('\u0000')
        bootstrap = null
    }
    override fun toString(): String = "RouterInstallResult"
}

internal data class RouterWizardResult(
    val pairedId: String,
    val remoteProfileUri: String? = null,
    val remoteReady: Boolean = false,
    val remoteProfileMarker: RouterProfileMarker? = null
)

internal interface RouterWizardProvisioner {
    val supportedInboundProtocols: Set<String>
    val supportsHomeAutodetection: Boolean
    suspend fun routerCountry(api: RouterPanelApi, session: RouterPanelSession): String? = null
    suspend fun availableInboundProtocols(api: RouterPanelApi, session: RouterPanelSession): Set<String> = emptySet()
    suspend fun updateStatus(api: RouterPanelApi, session: RouterPanelSession): RouterUpdateStatus =
        unsupportedRouterAction()
    suspend fun setUpdateAuto(
        api: RouterPanelApi,
        session: RouterPanelSession,
        status: RouterUpdateStatus,
        enabled: Boolean
    ): RouterUpdateStatus = unsupportedRouterAction()
    suspend fun finish(
        api: RouterPanelApi,
        session: RouterPanelSession,
        pairing: RouterPairing,
        options: RouterWizardOptions,
        selectedProfile: RouterProfileSelection?
    ): RouterWizardResult
}

internal data class RouterReadonlyInspection(val openWrtVersion: String, val architecture: String)

internal interface RouterReadonlySshInspector {
    suspend fun inspectSshIdentity(address: String): ByteArray
    suspend fun inspect(address: String, hostKey: ByteArray, password: CharArray): RouterReadonlyInspection
    suspend fun inspectWithKey(
        address: String,
        hostKey: ByteArray,
        privateKey: ByteArray,
        passphrase: CharArray
    ): RouterReadonlyInspection
}
