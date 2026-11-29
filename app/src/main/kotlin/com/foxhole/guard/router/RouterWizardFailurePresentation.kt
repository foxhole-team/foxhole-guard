package com.foxhole.guard.router

import java.io.IOException

internal fun RouterWizardState.afterSetupFailure(failure: IOException, pinClock: () -> Long): RouterWizardState = when (failure) {
    is RouterUpdateFailure -> copy(error = RouterWizardError.SAVE, autoUpdateFailure = failure.reason)
    is RouterPinCooldown -> copy(
        error = RouterWizardError.LOCKED,
        pinCooldownUntilMs = routerPinCooldownUntil(failure.retryAfterSeconds, pinClock()),
    )
    is RouterApiFailure -> if (failure.kind == RouterApiError.PIN_SETUP) {
        copy(stage = RouterWizardStage.PIN_SETUP_REQUIRED, error = null)
    } else {
        copy(error = apiSetupError(failure.kind))
    }
    else -> copy(error = transportSetupError(failure))
}

private fun transportSetupError(failure: IOException): RouterWizardError = when (failure) {
    is RouterLicenseRequired -> RouterWizardError.LICENSE
    is RouterSetupFailure -> failure.kind
    is RouterLocalNetworkPermissionRequired -> RouterWizardError.LOCAL_NETWORK_PERMISSION
    is RouterWifiRequired -> RouterWizardError.WIFI
    is RouterVpnSocketUnavailable -> RouterWizardError.VPN_ACTIVE
    is RouterIdentityChanged -> RouterWizardError.IDENTITY
    is RouterSshFailure -> RouterWizardError.PASSWORD
    else -> RouterWizardError.NETWORK
}

private fun apiSetupError(kind: RouterApiError): RouterWizardError = when (kind) {
    RouterApiError.PIN -> RouterWizardError.PIN
    RouterApiError.LOCKED -> RouterWizardError.LOCKED
    RouterApiError.IDENTITY -> RouterWizardError.IDENTITY
    RouterApiError.UNSUPPORTED -> RouterWizardError.UNSUPPORTED
    RouterApiError.INVALID_RESPONSE, RouterApiError.UNAVAILABLE -> RouterWizardError.UNAVAILABLE
    RouterApiError.LIMIT -> RouterWizardError.LIMIT
    RouterApiError.LICENSE -> RouterWizardError.LICENSE
    RouterApiError.INSECURE_TLS -> RouterWizardError.PROFILE
    else -> RouterWizardError.NETWORK
}
