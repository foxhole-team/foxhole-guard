package com.foxhole.guard.router

internal fun validatePhoneCapabilities(options: RouterWizardOptions, selectedProfile: RouterProfileSelection?, capability: RouterPanelCapabilities) {
    val supportsPhoneChoice = if (options.registerPhone) {
        capability.phoneRegistration
    } else {
        !options.createRemoteProfile || capability.independentPhoneChoices
    }
    if (!supportsPhoneChoice) unsupportedRouterAction()
    if (selectedProfile?.sourceUrl != null && !capability.subscriptionSelection) unsupportedRouterAction()
}

internal suspend fun RouterPairingStore.pendingSelection(pairing: RouterPairing, syncIdentity: String): String? {
    val savedPairing = read() ?: conflictingRouterState()
    return try {
        if (savedPairing.id != pairing.id || savedPairing.identity != pairing.identity) {
            conflictingRouterState()
        }
        savedPairing.pendingServerId.takeIf { savedPairing.pendingSyncSha256 == syncIdentity }
    } finally { savedPairing.clear() }
}
