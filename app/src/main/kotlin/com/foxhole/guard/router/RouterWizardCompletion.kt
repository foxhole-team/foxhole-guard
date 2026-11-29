package com.foxhole.guard.router

internal class RouterWizardCompletion(
    private val importRemoteProfile: suspend (String) -> Boolean,
    private val importAuthenticatedProfile: (suspend (RouterAuthenticatedProfileImport) -> Boolean)?,
    private val preferenceStore: RouterControlPreferenceStore?,
    private val applySmartHome: (suspend (Boolean) -> Unit)?,
    private val ensureOwner: suspend () -> Unit,
    private val installedHere: () -> Boolean,
    private val rejectProfile: () -> Nothing,
) {
    suspend fun importRemote(result: RouterWizardResult, identity: RouterTlsIdentity) {
        result.remoteProfileUri?.let { uri ->
            ensureOwner()
            val marker = result.remoteProfileMarker
            val prepared = routerPinnedClientImportUri(uri)
            val imported = if (marker != null && importAuthenticatedProfile != null) {
                importAuthenticatedProfile.invoke(
                    RouterAuthenticatedProfileImport(prepared, uri, marker, identity)
                )
            } else {
                importRemoteProfile(prepared)
            }
            if (!imported) rejectProfile()
            ensureOwner()
        }
    }

    suspend fun savePreferences(options: RouterWizardOptions, result: RouterWizardResult, pairingId: String) {
        preferenceStore?.let { store ->
            val old = store.read(pairingId)
            ensureOwner()
            val installedHere = installedHere()
            val manageViaVpn = options.publicIp && options.createRemoteProfile
            val updated = completedSetupPreferences(options, installedHere, manageViaVpn, old, result)
            store.save(updated)
            ensureOwner()
            if (installedHere && updated.homeAutodetection) {
                try {
                    (applySmartHome ?: throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)).invoke(
                        true
                    )
                } catch (
                    failure: Exception
                ) {
                    store.save(updated.copy(homeAutodetection = false))
                    throw failure
                }
                ensureOwner()
            }
        }
    }

    private fun completedSetupPreferences(
        options: RouterWizardOptions,
        installedHere: Boolean,
        manageViaVpn: Boolean,
        old: RouterControlPreferences,
        result: RouterWizardResult,
    ): RouterControlPreferences =
        old.copy(
            publicIpConfirmed = options.publicIp,
            homeVpnManagementEnabled = if (installedHere) manageViaVpn else options.publicIp && old.homeVpnManagementEnabled,
            homeAutodetection = if (installedHere) options.homeAutodetection && manageViaVpn else old.homeAutodetection,
            authenticatedHomeServerEnabled = if (installedHere) result.remoteProfileUri != null else old.authenticatedHomeServerEnabled,
            countryCode = options.countryCode.ifEmpty { old.countryCode },
            countryAuto = options.countryAuto,
            countrySitesDirect = options.countrySitesDirect
        )
}
