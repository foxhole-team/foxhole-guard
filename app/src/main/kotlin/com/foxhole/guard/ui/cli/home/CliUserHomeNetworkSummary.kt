package com.foxhole.guard.ui.cli.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.IpInfo
import com.foxhole.core.model.TorNetworkPhase
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeRouteUiState
import com.foxhole.guard.ui.IpInfoRefreshReason
import com.foxhole.guard.ui.cli.CliColors
import com.foxhole.guard.ui.cli.CliFormat
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.components.CliFlagIcon
import com.foxhole.guard.ui.cli.components.CliShimmerText
import com.foxhole.guard.ui.dashboardVisibleIpInfo
import com.foxhole.guard.ui.homeRouteTransitionRunning

@Composable
internal fun CliUserNetworkSummary(
    home: HomeRouteUiState,
    identityChangedAt: Long,
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCliColors.current
    val candidate = home.dashboardVisibleIpInfo(home.ipInfo)
    val reason = home.ipInfoRefreshReason
    val epoch = home.connection.lastChangeAt
    val transition = home.networkIdentityChanging()
    val metricsTransition = transition && home.connection.routeState() != ConnectionState.DISCONNECTING
    val observation =
        rememberNetworkObservation(home, candidate, reason, epoch, identityChangedAt, transition, connected)
    val observed = observation.observed
    val info = observation.visible
    val country = info?.countryName?.trim()?.takeIf { it.any(Char::isLetterOrDigit) }
    val geoText = info.locationLabel(country)
    val ipText = info.addressLabel()
    val missing = ipText == null || geoText == null
    val waitedBinding = remember(
        epoch,
        identityChangedAt,
        home.connection.upstreamNetworkRevision,
        transition
    ) { mutableStateOf(false) }
    var waited by waitedBinding
    LaunchedEffect(missing, epoch, identityChangedAt, home.connection.upstreamNetworkRevision, transition) {
        waited = false
        if (missing) {
            kotlinx.coroutines.delay(LOCATION_UNAVAILABLE_DELAY_MS)
            waited = true
        }
    }
    val geoPending = !waited && (observation.pending || missing)
    val ipStyle = CliType.body.copy(fontSize = 18.sp, textDirection = TextDirection.Ltr)
    val locationPending = geoPending && geoText == null
    val showMetrics = connected || metricsTransition
    val latency = cliHomeLatencyMs(home, connected)
    val latencyPending = home.waitingForLatency(connected, metricsTransition, latency == null)
    val awaitingFirstObservationBinding = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    var awaitingFirstObservation by awaitingFirstObservationBinding
    val refreshingRoute = transition || (reason != null && reason != IpInfoRefreshReason.FOREGROUND)
    val pendingLabel = networkUpdateLabel(home, awaitingFirstObservation, candidate, refreshingRoute, waited)
    ObserveHomeNetworkRefresh(observed, waitedBinding, awaitingFirstObservationBinding, refreshingRoute)
    val updating = pendingNetworkFact(geoPending && ipText == null, locationPending, showMetrics && latencyPending)
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CliHomeConnectionStatus(home)
        CliNetworkAddressRow(colors, ipText, ipStyle, pendingLabel, updating)
        CliNetworkLocationRow(colors, info, country, geoText, locationPending, pendingLabel, updating)
        if (showMetrics) {
            CliNetworkLatencyRow(connected, colors, latency, latencyPending, pendingLabel, updating)
        }
    }
}

private enum class UpdatedNetworkFact { IP, LOCATION, LATENCY }

internal const val CLI_HOME_LATENCY_TAG = "cli_home_latency"
internal const val LOCATION_UNAVAILABLE_DELAY_MS = 24_000L

@Composable
private fun CliUserNetworkRow(
    @androidx.annotation.StringRes pendingLabel: Int,
    text: String?,
    updating: Boolean,
    style: TextStyle,
    textColor: Color,
    modifier: Modifier = Modifier.fillMaxWidth(),
    maxLines: Int = 1,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val rowHeight = with(LocalDensity.current) { style.lineHeight.toDp() } + 8.dp
    Box(modifier.heightIn(min = rowHeight), contentAlignment = Alignment.Center) {
        if (text != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                leadingContent?.invoke(this)
                Text(
                    text,
                    style = style,
                    color = textColor,
                    maxLines = maxLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline()
                )
            }
        } else if (updating) {
            CliShimmerText(
                text = stringResource(pendingLabel).uppercase(LocalConfiguration.current.locales[0]),
                style = CliType.small,
                baseColor = LocalCliColors.current.dim,
            )
        }
    }
}

private fun pendingNetworkFact(needsIp: Boolean, needsLocation: Boolean, needsLatency: Boolean): UpdatedNetworkFact? =
    when {
        needsIp -> UpdatedNetworkFact.IP
        needsLocation -> UpdatedNetworkFact.LOCATION
        needsLatency -> UpdatedNetworkFact.LATENCY
        else -> null
    }

@Composable
private fun ObserveHomeNetworkRefresh(
    observed: IpInfo?,
    waitedBinding: MutableState<Boolean>,
    awaitingFirstObservationBinding: MutableState<Boolean>,
    refreshingRoute: Boolean,
) {
    val waited by waitedBinding
    var awaitingFirstObservation by awaitingFirstObservationBinding
    SideEffect {
        if (observed != null || refreshingRoute || waited) awaitingFirstObservation = false
    }
}

@Composable
private fun CliNetworkAddressRow(
    colors: CliColors,
    ipText: String?,
    ipStyle: TextStyle,
    pendingLabel: Int,
    updating: UpdatedNetworkFact?,
) {
    CliUserNetworkRow(
        pendingLabel = pendingLabel,
        text = ipText,
        updating = updating == UpdatedNetworkFact.IP,
        style = ipStyle,
        textColor = colors.fg,
        modifier = Modifier.fillMaxWidth().testTag(CLI_HOME_IP_TAG),
        maxLines = 2,
        leadingContent = {
            CliHomeGlyphIcon(
                R.drawable.lin_device,
                "0",
                ipStyle,
                colors.fg,
                modifier = Modifier.testTag("guard_home_ip_phone")
            )
        },
    )
}

@Composable
private fun CliNetworkLocationRow(
    colors: CliColors,
    info: IpInfo?,
    country: String?,
    geoText: String?,
    locationPending: Boolean,
    pendingLabel: Int,
    updating: UpdatedNetworkFact?,
) {
    CliUserNetworkRow(
        pendingLabel = pendingLabel,
        text = geoText ?: stringResource(R.string.user_home_city_unavailable).takeUnless { locationPending },
        updating = updating == UpdatedNetworkFact.LOCATION,
        maxLines = 2,
        style = CliType.small,
        textColor = colors.dim,
        modifier = Modifier.fillMaxWidth().testTag("guard_home_location"),
        leadingContent = {
            if (country != null) {
                CliFlagIcon(
                    countryCode = info?.countryCode,
                    style = CliType.small,
                    visualOffsetY = 0.dp,
                    monochrome = false,
                    modifier = Modifier.alignBy { it.measuredHeight }
                )
            }
        },
    )
}

@Composable
private fun CliNetworkLatencyRow(
    connected: Boolean,
    colors: CliColors,
    latency: Long?,
    latencyPending: Boolean,
    pendingLabel: Int,
    updating: UpdatedNetworkFact?,
) {
    CliUserNetworkRow(
        pendingLabel = if (connected) R.string.user_home_determining_latency else pendingLabel,
        text = if (!latencyPending) {
            stringResource(R.string.user_home_latency, CliFormat.latency(latency))
        } else {
            null
        },
        updating = updating == UpdatedNetworkFact.LATENCY,
        style = CliType.small,
        textColor = colors.dim,
        modifier = Modifier.fillMaxWidth().testTag(CLI_HOME_LATENCY_TAG),
    )
}

private fun HomeRouteUiState.networkIdentityChanging(): Boolean {
    val torStarting = torPhase.phase == TorNetworkPhase.CONNECTING || torPhase.phase == TorNetworkPhase.BUILDING_CIRCUITS
    return homeRouteTransitionRunning() || connection.isRouteTransition() || torOperation.active || torStarting
}

private class NetworkObservation(val observed: IpInfo?, val visible: IpInfo?, val pending: Boolean)

@Composable
private fun rememberNetworkObservation(
    home: HomeRouteUiState,
    candidate: IpInfo?,
    reason: IpInfoRefreshReason?,
    epoch: Long,
    identityChangedAt: Long,
    transition: Boolean,
    connected: Boolean,
): NetworkObservation {
    val refreshAffectsIdentity = reason != null &&
        (reason != IpInfoRefreshReason.TOR_ROUTE || candidate == home.torIpInfo)
    val identity = cliUserNetworkIdentityPresentation(
        candidateFetchedAt = candidate?.fetchedAt,
        routeChangedAt = epoch,
        networkInfoFloor = identityChangedAt,
        routeTransition = transition,
        refreshing = home.ipInfoLoading || refreshAffectsIdentity,
        connected = connected,
        connectionMetricsLoading = home.dashboardConnectionMetricsLoading,
        settingsHydrated = home.settingsHydrated,
        profilesLoaded = home.profilesLoaded,
    )
    // A refresh may temporarily clear the observation. Never carry it across a route or network change.
    var lastVerified by remember(
        home.connection.state, home.connection.profileId, home.connection.protocolOptionId,
        home.connection.trafficMode, home.connection.torActive, home.connection.appliedTorRoute,
        home.connection.upstreamNetworkRevision,
        transition, epoch, identityChangedAt,
    ) { mutableStateOf<IpInfo?>(null) }
    val observed = candidate.takeIf { identity.current }
    val info = if (transition) null else cliUserNetworkIdentityDuringRefresh(observed, lastVerified)
    SideEffect { lastVerified = info }
    return NetworkObservation(observed, info, identity.pending)
}

private fun IpInfo?.locationLabel(country: String?): String? {
    val city = this?.city?.trim()?.takeIf { it.any(Char::isLetterOrDigit) }
    return listOfNotNull(country, city).joinToString(". ").takeIf(String::isNotBlank)
}

private fun IpInfo?.addressLabel(): String? =
    this?.ip?.trim()?.takeIf { it.isNotEmpty() && it.any { c -> c.isDigit() || c == ':' } }

private fun HomeRouteUiState.waitingForLatency(connected: Boolean, transition: Boolean, missing: Boolean): Boolean =
    transition || connected && missing && (dashboardConnectionMetricsLoading || protocolMetricsRefreshing)

private fun networkUpdateLabel(home: HomeRouteUiState, awaitingFirstObservation: Boolean, candidate: IpInfo?, refreshingRoute: Boolean, waited: Boolean): Int {
    val firstLookup = awaitingFirstObservation && candidate == null && !refreshingRoute && !waited
    return if (!home.settingsHydrated || !home.profilesLoaded || firstLookup) {
        R.string.cli_common_loading
    } else {
        R.string.user_home_updating_data
    }
}
