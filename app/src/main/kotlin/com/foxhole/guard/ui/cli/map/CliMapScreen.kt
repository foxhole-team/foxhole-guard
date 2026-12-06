package com.foxhole.guard.ui.cli.map

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.Profile
import com.foxhole.core.model.TrafficMapEdge
import com.foxhole.core.model.TrafficMapEdgeRole
import com.foxhole.core.model.TrafficMapPeriod
import com.foxhole.core.model.TrafficMapPeriodSnapshot
import com.foxhole.core.model.TrafficMapPoint
import com.foxhole.core.model.TrafficMapUiState
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeRouteUiState
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.cli.CliFormat
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.components.CliBottomSheet
import com.foxhole.guard.ui.cli.components.CliButton
import com.foxhole.guard.ui.cli.components.CliChromeTailSpacer
import com.foxhole.guard.ui.cli.components.CliFlagIcon
import com.foxhole.guard.ui.cli.components.CliGlassHeaderScreen
import com.foxhole.guard.ui.cli.components.CliIcon
import com.foxhole.guard.ui.cli.components.CliPanel
import com.foxhole.guard.ui.cli.components.CliRowDivider
import com.foxhole.guard.ui.cli.components.CliScreenHeader
import com.foxhole.guard.ui.cli.components.CliToggleRow
import com.foxhole.guard.ui.cli.components.CliTopBarIconButton
import com.foxhole.guard.ui.cli.components.cliPressable
import com.foxhole.guard.ui.cli.palette.guardUseLegacyOled
import com.foxhole.guard.ui.cli.profiles.profileCountryCode
import com.foxhole.guard.ui.cli.settings.CliFoxholeDbUpdateSheet
import com.foxhole.guard.ui.confirmedTorIdentityOrNull
import com.foxhole.guard.ui.onActivityDockVisibleChanged
import com.foxhole.guard.ui.onComponentAutoUpdateChanged
import com.foxhole.guard.ui.onGeoIpDatabaseUpdateCancel
import com.foxhole.guard.ui.onGeoIpDatabaseUpdateRequested
import com.foxhole.guard.ui.onTrafficMapEnabledChanged
import com.foxhole.guard.ui.refreshGeoIpDatabaseInfo
import java.util.Locale

@Composable
internal fun CliMapScreen(
    viewModel: HomeViewModel,
    modifier: Modifier = Modifier,
) {
    val map by viewModel.trafficMapUiState.collectAsStateWithLifecycle()
    val home by viewModel.homeRouteState.collectAsStateWithLifecycle()
    val mapEnabled = home.settings.ui.trafficMapEnabled || home.settings.expert.firewallEnabled

    if (mapEnabled) {
        CliMapGeoPrompt(
            viewModel = viewModel,
            autoUpdateEnabled = home.settings.connection.componentAutoUpdateEnabled &&
                home.settings.connection.componentUpdateCheckEnabled,
        )
    }

    CliMapContent(
        map = map,
        home = home,
        mapEnabled = mapEnabled,
        onEnableMap = { viewModel.onTrafficMapEnabledChanged(true) },
        onDockChange = viewModel::onActivityDockVisibleChanged,
        modifier = modifier,
    )
}

@Composable
@Suppress("LongMethod")
internal fun CliMapContent(
    map: TrafficMapUiState,
    home: HomeRouteUiState,
    mapEnabled: Boolean,
    onEnableMap: () -> Unit,
    modifier: Modifier = Modifier,
    onDockChange: (Boolean) -> Unit = {},
) {
    val colors = LocalCliColors.current
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    if (settingsOpen) {
        CliBottomSheet(
            onDismiss = { settingsOpen = false },
            title = stringResource(R.string.cli_dock_settings),
            icon = R.drawable.lin_settings
        ) {
            CliToggleRow(
                label = stringResource(R.string.guard_activity_dock_shortcut),
                icon = R.drawable.lin_map,
                checked = home.settings.ui.activityDockVisible,
                onToggle = onDockChange
            )
        }
    }
    CliGlassHeaderScreen(
        modifier = modifier,
        header = {
            CliScreenHeader(
                label = stringResource(R.string.guard_map_active_connections),
                icon = R.drawable.lin_map,
                trailing = {
                    CliTopBarIconButton(
                        icon = R.drawable.lin_settings,
                        contentDescription = stringResource(R.string.cli_dock_settings),
                        onClick = { settingsOpen = true }
                    )
                }
            )
        },
    ) { topInset ->
        if (!mapEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = CliSpacing.md, top = topInset, end = CliSpacing.md),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.cli_map_disabled),
                        style = CliType.body,
                        color = colors.dim,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(CliSpacing.sm))
                    CliButton(
                        label = stringResource(R.string.cli_common_btn_enable),
                        onClick = onEnableMap,
                    )
                }
            }
            return@CliGlassHeaderScreen
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = CliSpacing.md),
        ) {
            Spacer(modifier = Modifier.height(topInset))
            val overview = rememberCliMapOverviewState(map = map, home = home)
            CliMapOverviewPanel(
                map = map,
                home = home,
                overview = overview,
                content = CliMapOverviewContent.ALL,
                mapViewportTop = topInset,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(CliSpacing.sm))

            CliMapCountriesPanel(snapshot = overview.snapshot, map = map)
            CliChromeTailSpacer()
        }
    }
}

internal enum class CliMapOverviewContent {
    MAP,
    ROUTE,
    ALL,
}

@Immutable
internal data class CliMapOverviewState(
    val snapshot: TrafficMapPeriodSnapshot,
    val routeMode: CliRouteMode,
    val vpnCountry: String?,
    val confirmedTorCountryCode: String?,
    val liveRoute: CliLiveMapRoute,
    val periodEdges: List<TrafficMapEdge>,
    val originVisible: Boolean,
)

@Composable
internal fun rememberCliMapOverviewState(
    map: TrafficMapUiState,
    home: HomeRouteUiState,
): CliMapOverviewState {
    val snapshot = map.periodSnapshots.snapshot(TrafficMapPeriod.SESSION)
    val routeMode = remember(home.settings, home.connection) {
        cliRouteMode(home.settings, home.connection)
    }
    val vpnCountry = remember(home.activeProfile, home.connection, map.vpnRoute?.countryCode) {
        cliMapVpnCountry(
            profile = home.activeProfile,
            connection = home.connection,
            runtimeCountryCode = map.vpnRoute?.countryCode,
        )
    }
    val confirmedTorCountryCode = home.torIpInfo?.confirmedTorIdentityOrNull()?.countryCode
    val liveRoute = remember(
        map.vpnRoute,
        map.torExit,
        map.dnsServer,
        routeMode,
        confirmedTorCountryCode,
    ) {
        cliLiveMapRoute(map, routeMode, confirmedTorCountryCode)
    }
    val periodEdges = rememberCliMapPeriodEdges(map, snapshot, liveRoute)
    return CliMapOverviewState(
        snapshot = snapshot,
        routeMode = routeMode,
        vpnCountry = vpnCountry,
        confirmedTorCountryCode = confirmedTorCountryCode,
        liveRoute = liveRoute,
        periodEdges = periodEdges,
        originVisible = map.isAvailable || map.originCountryCode != null,
    )
}

@Composable
private fun rememberCliMapPeriodEdges(
    map: TrafficMapUiState,
    snapshot: TrafficMapPeriodSnapshot,
    liveRoute: CliLiveMapRoute,
): List<TrafficMapEdge> {
    val fanSource = liveRoute.torExit ?: liveRoute.vpnRoute
    val fanRole = when {
        liveRoute.torExit != null -> TrafficMapEdgeRole.TOR_DESTINATION
        liveRoute.vpnRoute != null -> TrafficMapEdgeRole.VPN_DESTINATION
        else -> TrafficMapEdgeRole.DIRECT
    }
    return remember(map.edges, snapshot.destinations, fanSource, fanRole) {
        map.edges.filter { edge -> edge.visibleFor(liveRoute) } +
            snapshot.destinations.map { point ->
                TrafficMapEdge(
                    fromLat = fanSource?.lat ?: map.originLat,
                    fromLon = fanSource?.lon ?: map.originLon,
                    toLat = point.lat,
                    toLon = point.lon,
                    bytes = point.bytes,
                    role = fanRole,
                )
            }
    }
}

@Composable
@Suppress("LongParameterList")
internal fun CliMapOverviewPanel(
    map: TrafficMapUiState,
    home: HomeRouteUiState,
    overview: CliMapOverviewState,
    content: CliMapOverviewContent,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    title: String? = null,
    titleModifier: Modifier = Modifier,
    titleColor: Color = Color.Unspecified,
    @DrawableRes icon: Int? = null,
    mapHorizontalInset: Dp = 0.dp,
    showRouteHeader: Boolean = true,
    prewarmMapAssets: Boolean = true,
    mapViewportTop: Dp = 0.dp,
) {
    CliPanel(
        outlined = content == CliMapOverviewContent.ROUTE,
        modifier = modifier,
        title = title,
        titleModifier = titleModifier,
        titleColor = titleColor,
        icon = icon,
        onClick = onClick,
    ) {
        if (content != CliMapOverviewContent.ROUTE) {
            if (content == CliMapOverviewContent.ALL) {
                CliMapSectionHeading(
                    R.string.cli_cfg_home_additional_info_map,
                    R.drawable.lin_map,
                    "guard_map_traffic_title",
                    modifier = Modifier.offset(y = -com.foxhole.guard.ui.cli.components.CLI_PANEL_VERTICAL_PADDING / 2)
                )
            }
            CliPixelMap(
                origin = map.originLat to map.originLon,
                originAvailable = overview.originVisible,
                vpnRoute = overview.liveRoute.vpnRoute,
                torExit = overview.liveRoute.torExit,
                dnsServer = overview.liveRoute.dnsServer,
                destinations = overview.snapshot.destinations,
                edges = overview.periodEdges,
                modifier = Modifier.fillMaxWidth().testTag("guard_map_geography"),
                horizontalInset = mapHorizontalInset,
                viewportTop = mapViewportTop,
                prewarmAssets = prewarmMapAssets,
                nightMarkers = guardUseLegacyOled(home.settings.ui.themeMode),
            )
        }
        if (content == CliMapOverviewContent.ALL) {
            Spacer(modifier = Modifier.height(CliSpacing.sm))
        }
        if (content != CliMapOverviewContent.MAP) {
            CliRouteScheme(
                state = map,
                mode = overview.routeMode,
                deviceCountryCode = home.deviceIpInfo?.countryCode,
                vpnHopCountryCode = overview.vpnCountry,
                vpnExitCountryCode = home.ipInfo?.countryCode.takeIf { overview.routeMode.engaged },
                torExitCountryCode = overview.confirmedTorCountryCode.takeIf { overview.routeMode.tor },
                showHeader = showRouteHeader,
                prominentHeader = content == CliMapOverviewContent.ALL,
            )
        }
    }
}

@Composable
private fun CliMapGeoPrompt(
    viewModel: HomeViewModel,
    autoUpdateEnabled: Boolean,
) {
    val geoIp by viewModel.geoIpDatabaseUiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refreshGeoIpDatabaseInfo() }
    var dismissed by rememberSaveable { mutableStateOf(false) }
    val missing = geoIp.info != null && geoIp.info?.installed == null
    if (!missing || dismissed) return
    CliFoxholeDbUpdateSheet(
        groupLabel = stringResource(R.string.cli_foxdb_group_geo),
        autoUpdateEnabled = autoUpdateEnabled,
        onAutoUpdateChange = viewModel::onComponentAutoUpdateChanged,
        onDownload = viewModel::onGeoIpDatabaseUpdateRequested,
        onDismiss = { dismissed = true },
        phase = geoIp.phase,
        progress = geoIp.downloadProgress,
        failure = geoIp.failure,
        onCancel = viewModel::onGeoIpDatabaseUpdateCancel,
    )
}

@Composable
private fun CliMapCountriesPanel(
    snapshot: com.foxhole.core.model.TrafficMapPeriodSnapshot,
    map: TrafficMapUiState,
) {
    val colors = LocalCliColors.current
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0]
    var selectedCountryCode by rememberSaveable { mutableStateOf<String?>(null) }
    CliPanel(modifier = Modifier.fillMaxWidth()) {
        CliMapSectionHeading(R.string.guard_map_connection_countries, R.drawable.lin_globe, "guard_map_countries_title")
        if (!snapshot.hasTraffic) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = CliSpacing.md).testTag("guard_countries_empty"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(CliSpacing.xs)
            ) {
                CliIcon(R.drawable.lin_stats, null, size = 20.dp, tint = colors.dim)
                Text(
                    com.foxhole.guard.ui.cli.cliLabelText(stringResource(R.string.cli_common_no_traffic_data)),
                    style = CliType.body,
                    color = colors.dim,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            CliMapCountryTableHeader()
            CliRowDivider(modifier = Modifier.padding(vertical = CliSpacing.xs))
            val topCountries = snapshot.destinations
                .sortedByDescending { it.bytes }
                .take(8)
            topCountries.forEachIndexed { index, point ->
                if (index > 0) {
                    CliRowDivider(modifier = Modifier.padding(vertical = CliSpacing.xs))
                }
                CliMapCountryTableRow(
                    countryCode = point.countryCode,
                    label = localizedTrafficMapCountryLabel(
                        countryCode = point.countryCode,
                        locale = locale,
                        fallback = point.label,
                    ),
                    bytes = point.bytes,
                    connections = point.connections,
                    onTap = { selectedCountryCode = point.countryCode },
                )
            }
            if (snapshot.hiddenCountryCount > 0) {
                CliRowDivider(modifier = Modifier.padding(vertical = CliSpacing.xs))
                Text(
                    text = pluralStringResource(
                        R.plurals.cli_map_more_countries,
                        snapshot.hiddenCountryCount,
                        snapshot.hiddenCountryCount,
                    ),
                    style = CliType.small,
                    color = colors.faint,
                )
            }
            CliRowDivider(modifier = Modifier.padding(vertical = CliSpacing.xs))
            CliMapCountryCountFooter(countryCount = snapshot.countryCount)
        }
    }
    selectedCountryCode?.let { code ->
        val normalized = code.trim().uppercase(Locale.US)
        val point = snapshot.destinations.firstOrNull { destination ->
            destination.countryCode.equals(code, ignoreCase = true)
        }
        CliMapCountrySheet(
            countryCode = normalized,
            label = localizedTrafficMapCountryLabel(
                countryCode = normalized,
                locale = locale,
                fallback = point?.label.orEmpty(),
            ),
            bytes = point?.bytes ?: 0L,
            connections = point?.connections ?: 0,
            detail = map.countryDetailsByCode[normalized],
            journalEnabled = map.networkJournalEnabled,
            onDismiss = { selectedCountryCode = null },
        )
    }
}

@Composable
private fun CliMapCountryTableHeader() {
    val colors = LocalCliColors.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.cli_map_column_country),
            style = CliType.small,
            color = colors.dim,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.cli_map_column_traffic),
            style = CliType.small,
            color = colors.dim,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(COUNTRY_TRAFFIC_COLUMN_WIDTH),
        )
        Spacer(modifier = Modifier.width(CliSpacing.sm))
        Text(
            text = stringResource(R.string.cli_map_column_connections),
            style = CliType.small,
            color = colors.dim,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(COUNTRY_CONNECTIONS_COLUMN_WIDTH),
        )
    }
}

@Composable
private fun CliMapCountryTableRow(
    countryCode: String?,
    label: String,
    bytes: Long,
    connections: Int,
    valueColor: Color? = null,
    onTap: (() -> Unit)? = null,
) {
    val colors = LocalCliColors.current
    val resolvedValueColor = valueColor ?: colors.dim
    val rowModifier = if (onTap != null) {
        Modifier.fillMaxWidth().cliPressable(onClick = onTap)
    } else {
        Modifier.fillMaxWidth()
    }
    Row(modifier = rowModifier, verticalAlignment = Alignment.CenterVertically) {
        if (countryCode != null) {
            CliFlagIcon(countryCode = countryCode)
            Spacer(modifier = Modifier.width(CliSpacing.xs))
        }
        Text(
            text = if (countryCode == null) label else "${countryCode.uppercase(Locale.US)} · $label",
            style = CliType.body,
            color = if (countryCode == null) colors.info else colors.fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = CliFormat.bytes(bytes),
            style = CliType.body,
            color = resolvedValueColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(COUNTRY_TRAFFIC_COLUMN_WIDTH),
        )
        Spacer(modifier = Modifier.width(CliSpacing.sm))
        Text(
            text = connections.toString(),
            style = CliType.body,
            color = resolvedValueColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(COUNTRY_CONNECTIONS_COLUMN_WIDTH),
        )
    }
}

@Composable
private fun CliMapCountryCountFooter(countryCount: Int) {
    val colors = LocalCliColors.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.cli_map_key_total),
            style = CliType.body,
            color = colors.info,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = countryCount.toString(),
            style = CliType.body,
            color = colors.info,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(COUNTRY_CONNECTIONS_COLUMN_WIDTH),
        )
    }
}

internal fun localizedTrafficMapCountryLabel(
    countryCode: String,
    locale: Locale,
    fallback: String,
): String {
    val normalized = countryCode.trim().uppercase(Locale.US)
    if (normalized.length != 2 || normalized.any { character -> character !in 'A'..'Z' }) {
        return fallback.ifBlank { normalized }
    }
    val localized = runCatching {
        Locale.Builder()
            .setRegion(normalized)
            .build()
            .getDisplayCountry(locale)
            .trim()
    }.getOrNull()
    return localized
        ?.takeIf { label -> label.isNotEmpty() && !label.equals(normalized, ignoreCase = true) }
        ?: fallback.ifBlank { normalized }
}

internal data class CliLiveMapRoute(
    val vpnRoute: TrafficMapPoint?,
    val torExit: TrafficMapPoint?,
    val dnsServer: TrafficMapPoint?,
)

internal fun cliLiveMapRoute(
    map: TrafficMapUiState,
    mode: CliRouteMode,
    confirmedTorCountryCode: String? = null,
): CliLiveMapRoute =
    CliLiveMapRoute(
        vpnRoute = map.vpnRoute.takeIf { mode.engaged && (mode.vpn || mode.proxy) },
        torExit = map.torExit.takeIf { point ->
            mode.engaged &&
                mode.tor &&
                confirmedTorCountryCode != null &&
                point?.countryCode?.equals(confirmedTorCountryCode, ignoreCase = true) == true
        },
        dnsServer = map.dnsServer.takeIf { mode.engaged },
    )

internal fun cliMapVpnCountry(
    profile: Profile?,
    connection: ConnectionSnapshot,
    runtimeCountryCode: String?,
): String? {
    val liveOptionName =
        profile
            ?.takeIf { active -> active.id == connection.profileId }
            ?.protocolOptions
            ?.firstOrNull { option -> option.id == connection.protocolOptionId }
            ?.displayName
    val storedOption =
        profile?.protocolOptions
            ?.firstOrNull { option -> option.id == profile.selectedProtocolOptionId }
            ?: profile?.protocolOptions?.firstOrNull { option -> option.isSelected }
            ?: profile?.protocolOptions?.firstOrNull()
    return cliVpnHopCountry(
        profileCountryCode(liveOptionName),
        runtimeCountryCode,
        profileCountryCode(storedOption?.displayName, profile?.name),
    )
}

private fun TrafficMapEdge.visibleFor(route: CliLiveMapRoute): Boolean =
    when (role) {
        TrafficMapEdgeRole.VPN_ROUTE -> route.vpnRoute != null
        TrafficMapEdgeRole.TOR_ROUTE -> route.torExit != null
        TrafficMapEdgeRole.VPN_DESTINATION,
        TrafficMapEdgeRole.TOR_DESTINATION,
        TrafficMapEdgeRole.DIRECT,
        -> false
    }

private val COUNTRY_TRAFFIC_COLUMN_WIDTH = 74.dp
private val COUNTRY_CONNECTIONS_COLUMN_WIDTH = 72.dp
