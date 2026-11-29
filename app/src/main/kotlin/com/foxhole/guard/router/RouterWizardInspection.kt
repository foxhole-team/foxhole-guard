package com.foxhole.guard.router

import kotlinx.coroutines.flow.MutableStateFlow

internal class RouterWizardInspection(
    private val mutableState: MutableStateFlow<RouterWizardState>,
    private val operations: RouterWizardOperations,
    private val setup: RouterSetupService?,
    private val readonlyInspector: RouterReadonlySshInspector?,
) {
    private val installationCatalog: RouterInstallCatalog? get() = setup?.installCatalog
    private var hostKey: ByteArray? = null
    val hasHostKey: Boolean get() = hostKey != null
    fun takeDiscoveredKey(value: ByteArray) { hostKey = value }
    var proposal: RouterInstallProposal? = null
        private set
    private var inspection: RouterSetupInspection? = null

    fun rememberHostKey(candidate: ByteArray) {
        hostKey?.fill(0)
        hostKey = candidate.copyOf()
    }

    fun clearHostKey() {
        hostKey?.fill(0)
        hostKey = null
    }

    fun clearProposal() {
        proposal?.close()
        proposal = null
    }

    fun clearInspection() {
        inspection?.close()
        inspection = null
    }

    fun installProtocols(protocols: Set<RouterInstallProtocol>, includeServer: Boolean = false) {
        if (mutableState.value.stage != RouterWizardStage.PROTOCOLS || mutableState.value.busy) return
        val selected = installationCatalog?.selection(protocols, includeServer) ?: return
        mutableState.value = mutableState.value.copy(installSelection = selected, error = null)
    }

    suspend fun confirmCompatibility() = operations.operation {
        if (mutableState.value.stage != RouterWizardStage.COMPATIBILITY) operations.fail(RouterWizardError.UNAVAILABLE)
        val checked = inspection ?: operations.fail(RouterWizardError.UNAVAILABLE)
        try { checked.requireCurrent() } catch (failure: Exception) {
            checked.close()
            inspection = null
            operations.publish(mutableState.value.copy(stage = RouterWizardStage.LOGIN, compatibility = null))
            operations.recovery = mutableState.value.copy(busy = false)
            throw failure
        }
        val catalog = installationCatalog ?: operations.fail(RouterWizardError.UNAVAILABLE)
        if (checked.catalogSha256 != catalog.sha256 || checked.manifestSha256 != catalog.manifestSha256) {
            operations.fail(RouterWizardError.UNSUPPORTED)
        }
        operations.publish(mutableState.value.copy(stage = RouterWizardStage.PROTOCOLS, error = null))
    }

    suspend fun confirmInstallProtocols() = operations.operation {
        if (mutableState.value.stage != RouterWizardStage.PROTOCOLS) operations.fail(RouterWizardError.UNAVAILABLE)
        val selected = mutableState.value.installSelection ?: operations.fail(RouterWizardError.UNAVAILABLE)
        val catalog = installationCatalog ?: operations.fail(RouterWizardError.UNAVAILABLE)
        if (selected.catalogSha256 != catalog.sha256 || !catalog.accepts(selected.protocols, selected.includeServer)) {
            operations.fail(
                RouterWizardError.UNSUPPORTED
            )
        }
        val checked = inspection ?: operations.fail(RouterWizardError.UNAVAILABLE)
        inspection = null
        operations.publish(mutableState.value.copy(stage = RouterWizardStage.CHECKING))
        try {
            val plan = requireNotNull(setup).planInspection(checked, selected, operations.progressReporter())
            try {
                operations.ensureOwner()
                if (plan.binding.selection != selected || !catalog.matches(plan.binding, plan.openWrtVersion, plan.manifestSha256)) {
                    operations.fail(RouterWizardError.UNSUPPORTED)
                }
                proposal?.close()
                proposal = plan
            } catch (failure: Exception) {
                plan.close()
                throw failure
            }
            operations.publish(
                mutableState.value.copy(
                    stage = RouterWizardStage.INSTALL,
                    openWrtVersion = plan.openWrtVersion,
                    architecture = plan.architecture,
                    storageMode = plan.storageMode,
                    options = mutableState.value.options.copy(
                        licenseAccepted = false,
                        licenseGeneration = operations.nextLicenseGeneration()
                    )
                )
            )
        } catch (failure: Exception) {
            operations.publish(mutableState.value.copy(stage = RouterWizardStage.LOGIN, compatibility = null))
            operations.recovery = mutableState.value.copy(busy = false)
            throw failure
        } finally { checked.close() }
    }

    suspend fun loginForInspection(secret: CharArray, privateKey: ByteArray?) {
        val inspector = readonlyInspector ?: operations.fail(RouterWizardError.UNAVAILABLE)
        operations.publish(mutableState.value.copy(stage = RouterWizardStage.CHECKING))
        val facts = if (privateKey == null) {
            inspector.inspect(
                mutableState.value.address,
                requireNotNull(hostKey),
                secret
            )
        } else {
            inspector.inspectWithKey(
                mutableState.value.address,
                requireNotNull(hostKey),
                privateKey,
                secret
            )
        }
        operations.ensureOwner()
        operations.publish(
            mutableState.value.copy(
                stage = RouterWizardStage.INSPECTED,
                openWrtVersion = facts.openWrtVersion,
                architecture = facts.architecture,
                storageMode = null,
                options = mutableState.value.options.copy(
                    licenseAccepted = false,
                    licenseGeneration = operations.nextLicenseGeneration()
                )
            )
        )
    }

    suspend fun precheckInstallation(service: RouterSetupService, secret: CharArray, privateKey: ByteArray?) {
        operations.publish(mutableState.value.copy(stage = RouterWizardStage.CHECKING))
        val checked = if (privateKey == null) {
            service.precheck(
                mutableState.value.address,
                requireNotNull(hostKey),
                secret
            )
        } else {
            service.precheckWithKey(
                mutableState.value.address,
                requireNotNull(hostKey),
                privateKey,
                secret
            )
        }
        try {
            operations.ensureOwner()
            val catalog = installationCatalog ?: operations.fail(RouterWizardError.UNAVAILABLE)
            if (checked.address != mutableState.value.address || checked.catalogSha256 != catalog.sha256 ||
                checked.manifestSha256 != catalog.manifestSha256
            ) {
                operations.fail(RouterWizardError.UNSUPPORTED)
            }
            checked.requireCurrent()
            inspection?.close()
            inspection = checked
        } catch (failure: Exception) {
            checked.close()
            throw failure
        }
        operations.publish(
            mutableState.value.copy(
                stage = RouterWizardStage.COMPATIBILITY,
                openWrtVersion = checked.system.openWrtVersion,
                architecture = checked.system.platform.architecture,
                storageMode = null,
                compatibility = checked.system,
                options = mutableState.value.options.copy(
                    licenseAccepted = false,
                    licenseGeneration = operations.nextLicenseGeneration()
                )
            )
        )
    }
}
