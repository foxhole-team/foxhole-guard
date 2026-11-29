package com.foxhole.guard.router

import kotlinx.coroutines.flow.StateFlow

internal class RouterWizardEnrollment(
    private val mutableState: StateFlow<RouterWizardState>,
    private val operations: RouterWizardOperations,
    private val records: RouterWizardPairingRecords,
    private val installation: RouterWizardInspection,
    private val setup: RouterSetupService?,
    private val pinClock: () -> Long,
    private val selectedApi: () -> RouterPanelApi?,
    private val resetting: () -> Boolean,
    private val resetAcknowledged: suspend () -> Unit,
    private val completePairing: suspend () -> Unit,
) {
    var pinSession: RouterPanelSession? = null
        private set
    private var initialPinAttempted = false

    fun resetInitialAttempt() { initialPinAttempted = false }
    fun replaceSession(session: RouterPanelSession) {
        pinSession?.close()
        pinSession = session
    }

    fun closeSession() {
        pinSession?.close()
        pinSession = null
    }

    fun forgetSession() { pinSession = null }

    suspend fun login(secret: CharArray) = loginCredentials(secret, null)

    suspend fun loginWithKey(privateKey: ByteArray, passphrase: CharArray) = loginCredentials(passphrase, privateKey)

    private suspend fun loginCredentials(secret: CharArray, privateKey: ByteArray?) {
        try {
            operations.operation {
                records.requireAdditionCapacity()
                if (mutableState.value.stage != RouterWizardStage.LOGIN) operations.fail(RouterWizardError.UNAVAILABLE)
                when {
                    mutableState.value.path != RouterWizardPath.SETUP -> loginToInstalledRouter(secret, privateKey)
                    setup == null -> installation.loginForInspection(secret, privateKey)
                    else -> installation.precheckInstallation(setup, secret, privateKey)
                }
            }
        } finally {
            secret.fill('\u0000')
            privateKey?.fill(0)
        }
    }

    private suspend fun loginToInstalledRouter(secret: CharArray, privateKey: ByteArray?) {
        if (privateKey != null) operations.fail(RouterWizardError.PASSWORD)
        pinSession?.close()
        if (mutableState.value.pinCooldownUntilMs?.let {
                routerPinCooldownRemaining(it, pinClock()) > 0
            } == true
        ) {
            operations.fail(RouterWizardError.LOCKED)
        }
        val unlocked = requireNotNull(selectedApi()).unlock(secret)
        operations.publish(mutableState.value.copy(pinCooldownUntilMs = null))
        val resetting = resetting()
        val session = if (resetting) {
            try { requireNotNull(selectedApi()).resetFoxHole(unlocked) } catch (failure: Exception) {
                unlocked.close()
                throw failure
            }
        } else {
            unlocked
        }
        try {
            operations.ensureOwner()
            if (resetting) {
                resetAcknowledged()
            }
            pinSession = session
        } catch (error: Exception) {
            session.close()
            throw error
        }
        finishLoginWithPinSession()
    }

    private suspend fun finishLoginWithPinSession() {
        if (requireNotNull(pinSession).changePinRequired) {
            if (!mutableState.value.installedInThisWizard) {
                pinSession?.close()
                pinSession = null
                operations.publish(mutableState.value.copy(stage = RouterWizardStage.PIN_SETUP_REQUIRED))
            } else {
                operations.publish(
                    mutableState.value.copy(
                        stage = RouterWizardStage.OPTIONS,
                        initialPinRequired = true,
                        licenseRequired = requireNotNull(pinSession).licenseRequired,
                        licenseVersion = requireNotNull(pinSession).licenseVersion
                    )
                )
            }
        } else {
            completePairing()
        }
    }

    suspend fun finishInitialPin(newPin: CharArray?) {
        if (!mutableState.value.initialPinRequired) return
        if (!mutableState.value.installedInThisWizard || newPin == null || !validRouterPin(newPin)) {
            operations.fail(
                RouterWizardError.PIN
            )
        }
        val client = requireNotNull(selectedApi())
        val pending = requireNotNull(pinSession)
        val needsLicense = pending.licenseRequired || mutableState.value.installedInThisWizard
        val accepted = needsLicense && mutableState.value.options.licenseAccepted
        if (needsLicense) requireRouterSetupLicense(accepted)
        // A lost PIN acknowledgement is reconciled by a read, never a blind second set.
        val configured = initialPinAttempted && client.packageStatus().pinConfigured
        operations.ensureOwner()
        initialPinAttempted = true
        val session = if (configured) {
            client.unlock(newPin)
        } else {
            client.changePin(
                pending,
                newPin,
                accepted,
                if (accepted) ROUTER_SETUP_LICENSE_VERSION else 0,
                mutableState.value.options.autoUpdateEnabled.takeIf { mutableState.value.installedInThisWizard }
            )
        }
        try {
            operations.ensureOwner()
            if (session.changePinRequired) operations.fail(RouterWizardError.IDENTITY)
            pinSession?.close()
            pinSession = session
            operations.publish(
                mutableState.value.copy(
                    initialPinRequired = false,
                    licenseRequired = session.licenseRequired,
                    licenseVersion = session.licenseVersion,
                    pinCooldownUntilMs = null
                )
            )
            operations.recovery = mutableState.value.copy(stage = RouterWizardStage.OPTIONS)
        } catch (error: Exception) {
            session.close()
            throw error
        }
    }
}
