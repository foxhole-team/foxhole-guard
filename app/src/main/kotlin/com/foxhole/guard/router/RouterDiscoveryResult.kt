package com.foxhole.guard.router

internal enum class RouterDiscoveryKind { INSTALLED, SSH_AVAILABLE, UNKNOWN, NOT_FOUND }

internal enum class RouterDiscoveryIssue { ALREADY_ADDED, API_UNAVAILABLE, TIMEOUT, TLS, NETWORK, PACKAGE_STATUS, UPDATE_VERIFICATION }

internal data class RouterDiscoveryResult(
    val address: String,
    val kind: RouterDiscoveryKind,
    val pinConfigured: Boolean? = null,
    val resetSupported: Boolean = false,
    val discoveryId: String,
    val issue: RouterDiscoveryIssue? = null,
    val packageVersion: String? = null,
    val licenseRequired: Boolean? = null,
) {
    val canPair: Boolean get() = kind == RouterDiscoveryKind.INSTALLED ||
        (kind == RouterDiscoveryKind.UNKNOWN && issue == RouterDiscoveryIssue.UPDATE_VERIFICATION)
}

internal data class RouterPackageStatus(
    val pinConfigured: Boolean,
    val resetSupported: Boolean,
    val packageVersion: String? = null,
    val storage: String? = null,
    val routerInfo: RouterHardwareInfo? = null,
    val licenseRequired: Boolean? = null,
    val updateVerificationUnavailable: Boolean = false,
    val hysteriaComponent: RouterInstalledComponent? = null,
    val rebootSupported: Boolean = false
)

internal data class RouterInstalledComponent(val version: String, val storage: String)

internal fun routerDiscoveryPackageVersion(value: String?): String? {
    if (value == null || value.length !in 1..64) return null
    return try {
        compareRouterPackageVersions(value, value)
        value
    } catch (_: RouterUpdateFailure) { null } catch (_: RouterApiFailure) { null }
}
