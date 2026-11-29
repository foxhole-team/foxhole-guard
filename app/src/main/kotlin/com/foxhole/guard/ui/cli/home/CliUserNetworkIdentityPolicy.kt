package com.foxhole.guard.ui.cli.home

import com.foxhole.core.model.IpInfo

internal fun cliUserNetworkIdentityPresentation(
    candidateFetchedAt: Long?,
    routeChangedAt: Long,
    networkInfoFloor: Long,
    routeTransition: Boolean,
    refreshing: Boolean,
    connected: Boolean,
    connectionMetricsLoading: Boolean,
    settingsHydrated: Boolean,
    profilesLoaded: Boolean,
): CliUserNetworkIdentityPresentation {
    val current = candidateFetchedAt != null && !routeTransition &&
        (routeChangedAt <= 0L || candidateFetchedAt >= routeChangedAt) && candidateFetchedAt > networkInfoFloor
    return CliUserNetworkIdentityPresentation(
        current = current,
        pending = routeTransition || refreshing || (connected && !current && connectionMetricsLoading) ||
            !settingsHydrated || !profilesLoaded,
    )
}

internal fun cliUserNetworkIdentityDuringRefresh(current: IpInfo?, previous: IpInfo?): IpInfo? {
    if (current == null || previous == null) return current ?: previous
    val sameLocation = previous.ip == current.ip &&
        !current.countryCode.conflictsWith(previous.countryCode) &&
        !current.countryName.conflictsWith(previous.countryName)
    if (!sameLocation || (!current.countryName.isNullOrBlank() && !current.city.isNullOrBlank())) return current
    return current.copy(
        countryCode = current.countryCode ?: previous.countryCode,
        countryName = current.countryName ?: previous.countryName,
        city = current.city ?: previous.city
    )
}

private fun String?.conflictsWith(other: String?): Boolean = this != null && other != null && this != other
