package com.foxhole.guard.router

internal data class RouterSavedIdentityMatch(
    val pairingId: String?,
    val identity: RouterTlsIdentity?,
    val statuses: Map<String, RouterSavedStatus>,
    val unknownIdentity: Boolean
)
