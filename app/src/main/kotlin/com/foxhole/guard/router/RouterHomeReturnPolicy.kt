package com.foxhole.guard.router

internal fun routerHomeReturnAllowed(
    profile: RouterConnectedProfile,
    current: RouterConnectedProfile?,
    trusted: RouterTrustedProfile?,
    pairing: RouterPairing,
    settings: RouterControlPreferences,
    proof: RouterHomeProof?,
    now: Long
): Boolean = routerSmartConsent(settings, pairing.id) && current == profile && trusted != null &&
    routerLocalProfileMatches(profile.id, profile.configSha256, trusted.profileId, trusted.configSha256) &&
    trusted.marker.pairingId == pairing.id && trusted.certificateSha256 == pairing.identity.certificateSha256 &&
    routerHomeVpnManagementAllowed(
        settings.pairingId == pairing.id, pairing.active, settings.enabled,
        settings.publicIpConfirmed, settings.homeVpnManagementEnabled
    ) &&
    proof?.confirmsHomeReturn(pairing.id, now) == true

private fun RouterHomeProof.confirmsHomeReturn(expectedPair: String, now: Long): Boolean =
    pairingId == expectedPair && serverId.isNotBlank() && generation.isNotBlank() &&
        thisPhoneRouted && tunnelValidated && now >= verifiedAtElapsedMs && now - verifiedAtElapsedMs <= 5000L
