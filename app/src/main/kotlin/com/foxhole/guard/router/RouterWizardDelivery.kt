package com.foxhole.guard.router

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class RouterWizardDelivery(
    private val mutableState: MutableStateFlow<RouterWizardState>,
    private val operations: RouterWizardOperations,
    private val provisioner: RouterWizardProvisioner,
    private val completion: RouterWizardCompletion,
    private val exportProfile: suspend (String) -> RouterProfileSelection?,
    private val prepareFinish: suspend (CharArray?) -> Unit,
    private val selectedPairing: () -> RouterPairing?,
    private val selectedApi: () -> RouterPanelApi?,
    private val selectedSession: () -> RouterPanelSession?,
    private val supportsRemote: () -> Boolean,
    private val supportsHome: () -> Boolean,
    private val hasProposal: () -> Boolean,
) {
    private var autoUpdateAttempt: RouterUpdateStatus? = null
    private var autoUpdateApplied: Boolean? = null
    private var completedSetup: RouterWizardState? = null
    private var provisionedSetup: Pair<RouterWizardOptions, RouterWizardResult>? = null

    fun clearCompletion() {
        autoUpdateAttempt = null
        autoUpdateApplied = null
        completedSetup = null
    }

    fun clearProvisioned() {
        provisionedSetup = null
    }

    private fun RouterWizardState.normalizedOptions(options: RouterWizardOptions): RouterWizardOptions =
        options.copy(
            countryCode = if (options.countryAuto) mutableState.value.routerCountryCode.orEmpty() else options.countryCode,
            createRemoteProfile = options.publicIp && supportsRemote() && options.createRemoteProfile,
            homeAutodetection = supportsHome() && options.homeAutodetection &&
                options.publicIp && options.createRemoteProfile,
            licenseAccepted = if (initialPinRequired && acceptsLicenseGeneration(options, operations::currentLicenseGeneration)) {
                options.licenseAccepted
            } else {
                this.options.licenseAccepted
            },
            licenseGeneration = this.options.licenseGeneration
        )

    fun options(options: RouterWizardOptions) {
        val current = mutableState.value
        if (current.busy) return
        if (current.editingInstallOptions) {
            mutableState.update { latest ->
                if (latest.stage == current.stage && latest.editingInstallOptions &&
                    latest.acceptsOptions(options, operations::currentLicenseGeneration)
                ) {
                    latest.withInstallOptions(options, hasProposal())
                } else {
                    latest
                }
            }
            return
        }
        if (current.editingPinLicense) {
            mutableState.update { latest ->
                if (latest.editingPinLicense && latest.acceptsOptions(options, operations::currentLicenseGeneration)) {
                    latest.copy(options = latest.options.copy(licenseAccepted = options.licenseAccepted), error = null)
                } else {
                    latest
                }
            }
            return
        }
        if (current.stage != RouterWizardStage.OPTIONS || current.autoUpdateUnconfirmed) return
        val normalized = current.normalizedOptions(options)
        if (current.options != normalized) {
            provisionedSetup = provisionedSetup?.takeIf {
                it.first.copy(autoUpdateEnabled = normalized.autoUpdateEnabled) == normalized
            }
                ?.let { normalized to it.second }
            completedSetup = completedSetup
                ?.takeIf { it.options.copy(autoUpdateEnabled = normalized.autoUpdateEnabled) == normalized }
                ?.copy(options = normalized)
        }
        if (normalized.autoUpdateEnabled != current.options.autoUpdateEnabled) {
            autoUpdateAttempt = null
            autoUpdateApplied = null
        }
        mutableState.value = current.copy(options = normalized, error = null, autoUpdateFailure = null)
    }

    suspend fun finish(newPin: CharArray? = null) {
        try {
            operations.operation {
                prepareFinish(newPin)
                val options = mutableState.value.options
                operations.recovery = mutableState.value.copy(stage = RouterWizardStage.OPTIONS)
                operations.publish(mutableState.value.copy(stage = RouterWizardStage.FINISHING))
                if (restoreCompletedSetup(options)) return@operation
                val selected = options.profileId?.let { exportProfile(it) ?: operations.fail(RouterWizardError.PROFILE) }
                operations.ensureOwner()
                val actualPairing = requireNotNull(selectedPairing())
                val result = provisionedSetup?.takeIf { it.first == options && it.second.pairedId == actualPairing.id }?.second
                    ?: provisioner.finish(requireNotNull(selectedApi()), requireNotNull(selectedSession()), actualPairing, options, selected)
                operations.ensureOwner()
                if (result.pairedId != actualPairing.id || (options.createRemoteProfile && result.remoteProfileUri == null)) {
                    operations.fail(
                        RouterWizardError.PROFILE
                    )
                }
                provisionedSetup = options to result
                completion.importRemote(result, actualPairing.identity)
                completion.savePreferences(options, result, actualPairing.id)
                val completed = mutableState.value.copy(
                    stage = RouterWizardStage.COMPLETE,
                    pairedId = result.pairedId,
                    remoteProfileCreated = result.remoteProfileUri != null,
                    remoteReady = result.remoteReady
                )
                if (mutableState.value.installedInThisWizard) {
                    completedSetup = completed
                    configureSetupAutoUpdate(options.autoUpdateEnabled)
                }
                operations.publish(completed.copy(autoUpdateUnconfirmed = false, autoUpdateFailure = null))
                completedSetup = null
                provisionedSetup = null
            }
        } finally { newPin?.fill('\u0000') }
    }

    private suspend fun restoreCompletedSetup(options: RouterWizardOptions): Boolean {
        val completed = completedSetup ?: return false
        if (completed.options != options || completed.pairedId != selectedPairing()?.id) {
            operations.fail(
                RouterWizardError.UNAVAILABLE
            )
        }
        configureSetupAutoUpdate(options.autoUpdateEnabled)
        operations.publish(completed.copy(autoUpdateUnconfirmed = false, autoUpdateFailure = null))
        completedSetup = null
        return true
    }

    private suspend fun configureSetupAutoUpdate(enabled: Boolean) {
        if (!mutableState.value.installedInThisWizard || autoUpdateApplied == enabled) return
        val client = requireNotNull(selectedApi())
        val session = requireNotNull(selectedSession())
        val observed = provisioner.updateStatus(client, session)
        operations.ensureOwner()
        if (!observed.supported) operations.fail(RouterWizardError.UNSUPPORTED)
        val attempted = autoUpdateAttempt
        if (attempted != null) {
            // A lost acknowledgement permits status reconciliation, never a second write.
            if (observed.routerId != attempted.routerId || observed.revision < attempted.revision || observed.autoUpdate.enabled != enabled) {
                operations.fail(RouterWizardError.SAVE)
            }
        } else {
            autoUpdateAttempt = observed
            operations.recovery = mutableState.value.copy(stage = RouterWizardStage.OPTIONS, autoUpdateUnconfirmed = true)
            operations.publish(mutableState.value.copy(autoUpdateUnconfirmed = true))
            val saved = provisioner.setUpdateAuto(client, session, observed, enabled)
            operations.ensureOwner()
            if (saved.routerId != observed.routerId || saved.revision < observed.revision || saved.autoUpdate.enabled != enabled) {
                operations.fail(RouterWizardError.SAVE)
            }
        }
        autoUpdateApplied = enabled
        operations.publish(mutableState.value.copy(autoUpdateUnconfirmed = false))
        operations.recovery = mutableState.value.copy(stage = RouterWizardStage.OPTIONS)
    }
}
