package com.foxhole.guard.ui.cli.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.HomeAdditionalInfoCategory
import com.foxhole.core.model.LanProxyPhase
import com.foxhole.core.model.TrafficMapUiState
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeRouteUiState
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.components.CliButton
import com.foxhole.guard.ui.cli.components.CliIcon
import com.foxhole.guard.ui.cli.components.CliProtocolBadge
import com.foxhole.guard.ui.cli.components.CliScreenHeaderBottomGap
import com.foxhole.guard.ui.cli.components.cliDockAlignedActionClearance
import com.foxhole.guard.ui.cli.map.CliMapOverviewPanel
import com.foxhole.guard.ui.cli.map.rememberCliMapOverviewState
import com.foxhole.guard.ui.motion.SoftActionSurface
import com.foxhole.guard.ui.motion.softButtonInk
import com.foxhole.guard.ui.motion.softButtonTone
import com.foxhole.guard.ui.trafficmap.TrafficMapAssets

@Composable
@Suppress("LongParameterList")
internal fun CliUserHomeContent(
    identityChangedAt: Long = 0L,
    home: HomeRouteUiState,
    map: TrafficMapUiState,
    subscriptionRefreshInProgress: Boolean,
    onOpenMap: () -> Unit,
    onPrimaryAction: () -> Unit,
    onCycleMode: () -> Unit,
    onToggleI2p: () -> Unit,
    onStopProxy: () -> Unit,
    header: @Composable () -> Unit,
    confirmation: @Composable () -> Unit,
    profileContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val category = home.settings.ui.homeAdditionalInfoCategory
    val context = androidx.compose.ui.platform.LocalContext.current
    val assets by TrafficMapAssets.state.collectAsStateWithLifecycle()
    val mapReady = rememberCliHomeMapAssetsReady(category, assets) { TrafficMapAssets.prewarm(context) }
    val ready = cliHomeAdditionalInfoReady(home.profilesLoaded, home.settingsHydrated, mapReady)
    Column(
        modifier = modifier.fillMaxSize()
            .padding(horizontal = CliSpacing.md),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
        ) {
            header()
            Spacer(Modifier.height(CliScreenHeaderBottomGap))
            Column(verticalArrangement = Arrangement.spacedBy(CliSpacing.md)) {
                confirmation()
                CliHomeCardPalette(home.settings.ui.themeMode) {
                    CliUserHomeOverview(home, map, onOpenMap, ready)
                    CliUserNetworkSummary(
                        identityChangedAt = identityChangedAt,
                        home = home,
                        connected = home.connection.isRouteConnection(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        CliUserConnectionControls(
            home = home,
            subscriptionRefreshInProgress = subscriptionRefreshInProgress,
            onPrimaryAction = onPrimaryAction,
            onCycleMode = onCycleMode,
            onToggleI2p = onToggleI2p,
            onStopProxy = onStopProxy,
            profileContent = {
                if (ready) profileContent()
            },
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun CliUserConnectionControls(
    home: HomeRouteUiState,
    subscriptionRefreshInProgress: Boolean,
    onPrimaryAction: () -> Unit,
    onCycleMode: () -> Unit,
    onToggleI2p: () -> Unit,
    onStopProxy: () -> Unit,
    profileContent: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag(CLI_USER_HOME_BOTTOM_TAG),
        verticalArrangement = Arrangement.spacedBy(CliSpacing.md),
    ) {
        val ready = cliHomeButtonsReady(home.profilesLoaded, home.settingsHydrated)
        if (ready) profileContent()
        when {
            !ready -> {
                if (home.connection.isRouteConnection() || home.connection.isRouteTransition()) {
                    CliUserPrimaryAction(home, subscriptionRefreshInProgress, onPrimaryAction, Modifier.fillMaxWidth())
                } else {
                    CliHomeButtonsLoadingState()
                }
            }
            home.settings.i2p.enabled -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (home.settings.privacyRoute.permitted) CliUserModeAction(home, onCycleMode, Modifier.weight(1f))
                    CliUserI2pAction(home, onToggleI2p, Modifier.weight(1f))
                }
                CliUserPrimaryAction(home, subscriptionRefreshInProgress, onPrimaryAction, Modifier.fillMaxWidth())
            }
            home.settings.privacyRoute.permitted -> {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CliUserPrimaryAction(home, subscriptionRefreshInProgress, onPrimaryAction, Modifier.weight(1f))
                    CliUserModeAction(home, onCycleMode, Modifier.weight(1f).heightIn(min = CliPrimaryHomeButtonHeight))
                }
            }
            else -> CliUserPrimaryAction(home, subscriptionRefreshInProgress, onPrimaryAction, Modifier.fillMaxWidth())
        }
        if (home.lanProxy.phase != LanProxyPhase.OFF) {
            CliButton(
                label = stringResource(R.string.user_home_stop_proxy),
                onClick = onStopProxy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(cliDockAlignedActionClearance()))
    }
}

@Composable
internal fun CliUserProfileCard(
    home: HomeRouteUiState,
    hasProfiles: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    profilesLoaded: Boolean = home.profilesLoaded,
    expanded: Boolean = false,
    showFrame: Boolean = true,
) {
    val ready = home.settingsHydrated && profilesLoaded
    CliProfileChoiceButton(
        label = when {
            !ready -> stringResource(R.string.user_home_choose_profile)
            !hasProfiles -> stringResource(R.string.user_home_add_profile)
            else -> home.activeProfile?.name ?: stringResource(R.string.user_home_choose_profile)
        },
        protocol = cliProfileProtocolLabel(home.activeProfile).takeIf {
            configuredConnectMode(home.settings) != CliConnectMode.TOR
        },
        ready = ready,
        hasProfiles = hasProfiles,
        expanded = expanded,
        showFrame = showFrame,
        modifier = modifier,
        onClick = onClick
    )
}

@Composable
internal fun CliProfileChoiceButton(
    label: String,
    protocol: String?,
    ready: Boolean,
    hasProfiles: Boolean,
    expanded: Boolean,
    showFrame: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalCliColors.current
    val face = if (showFrame) softButtonTone(colors.panel, colors.accent, highlighted = expanded) else colors.panel
    SoftActionSurface(
        onClick = onClick,
        face = face,
        ink = softButtonInk(face, colors.fg),
        enabled = ready,
        padding = PaddingValues(horizontal = userProfileArtPadding(), vertical = 8.dp),
        shape = com.foxhole.guard.ui.cli.CliRadius.shape,
        stationary = true,
        selected = expanded,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(CLI_HOME_FACTS_TAG),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CliIcon(
                id = R.drawable.lin_profiles,
                contentDescription = null,
                tint = colors.dim,
                size = 22.dp,
                modifier = Modifier.testTag(CLI_USER_HOME_PROFILE_ICON_TAG),
            )
            Spacer(Modifier.width(userProfileArtPadding()))
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = CliType.body.copy(fontSize = 18.sp),
                    color = colors.fg,
                    maxLines = if (hasProfiles) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.weight(1f).testTag(CLI_USER_HOME_PROFILE_TEXT_TAG),
                )
                if (ready && hasProfiles) {
                    protocol?.let {
                        CliProtocolBadge(protocol, Modifier.padding(start = 6.dp))
                    }
                }
            }
            Spacer(Modifier.width(userProfileArtPadding()))
            if (hasProfiles) {
                CliUserProfileChevron(expanded = expanded, tint = colors.dim)
            } else {
                CliIcon(id = R.drawable.lin_arrow_right, contentDescription = null, tint = colors.dim, size = 20.dp)
            }
        }
    }
}

@Composable
private fun CliUserModeAction(home: HomeRouteUiState, onClick: () -> Unit, modifier: Modifier) {
    val colors = LocalCliColors.current
    val mode = configuredConnectMode(home.settings)
    CliButton(
        label = mode.label,
        icon = if (mode == CliConnectMode.VPN) R.drawable.lin_shield else R.drawable.lin_tor,
        iconOffsetY = 0.dp,
        color = colors.dim,
        onClick = onClick,
        modifier = modifier.testTag(CLI_HOME_MODE_ACTION_TAG).semantics { stateDescription = mode.label },
    )
}

@Composable
private fun CliUserI2pAction(home: HomeRouteUiState, onClick: () -> Unit, modifier: Modifier) {
    val settings = home.settings.i2p
    val colors = LocalCliColors.current
    val state = stringResource(if (settings.engaged) R.string.cli_common_on else R.string.cli_common_off)
    CliButton(
        label = stringResource(if (settings.engaged) R.string.qs_i2p_stop else R.string.qs_i2p_start),
        icon = if (settings.engaged) R.drawable.lin_player_stop else R.drawable.lin_player_play,
        iconOffsetY = 0.dp,
        color = if (settings.engaged) colors.i2p else colors.dim,
        onClick = onClick,
        modifier = modifier.testTag(CLI_HOME_I2P_ACTION_TAG).semantics { stateDescription = state },
    )
}

@Composable
private fun CliUserPrimaryAction(
    home: HomeRouteUiState,
    subscriptionRefreshInProgress: Boolean,
    onPrimaryAction: () -> Unit,
    modifier: Modifier,
) {
    val colors = LocalCliColors.current
    val canStart = configuredConnectMode(home.settings) == CliConnectMode.TOR || home.activeProfile != null
    val connected = home.connection.isRouteConnection()
    val busy = home.connection.isRouteTransition()
    val action = mainButtonAction(connected, busy)
    CliButton(
        label = stringResource(action.labelRes),
        icon = action.iconRes,
        iconOffsetY = 0.dp,
        onClick = onPrimaryAction,
        enabled = connected || busy || (canStart && !subscriptionRefreshInProgress),
        modifier = modifier.heightIn(min = CliPrimaryHomeButtonHeight).testTag(CLI_HOME_PRIMARY_ACTION_TAG),
        color = if (connected || busy) colors.err else colors.ok,
    )
}

@Composable
private fun CliUserHomeOverview(home: HomeRouteUiState, map: TrafficMapUiState, onOpenMap: () -> Unit, ready: Boolean) {
    val colors = LocalCliColors.current
    val category = home.settings.ui.homeAdditionalInfoCategory
    val showMap = category == HomeAdditionalInfoCategory.MAP
    if (!ready) {
        Box(
            Modifier.fillMaxWidth().height(220.dp)
                .testTag(if (showMap) CLI_USER_HOME_MAP_TAG else CLI_USER_HOME_ROUTE_TAG),
            contentAlignment = Alignment.Center
        ) {
            if (showMap) com.foxhole.guard.ui.motion.FoxLoadingMark(colors.accent, Modifier.size(28.dp))
        }
        return
    }
    if (!showMap || home.settings.ui.trafficMapEnabled || home.settings.expert.firewallEnabled) {
        CliMapOverviewPanel(
            map = map,
            home = home,
            overview = rememberCliMapOverviewState(map, home),
            content = category.cliMapOverviewContent(),
            onClick = onOpenMap.takeIf { showMap },
            modifier = Modifier.fillMaxWidth().then(
                if (showMap) {
                    Modifier.heightIn(min = 220.dp).testTag(CLI_USER_HOME_MAP_TAG)
                } else {
                    Modifier.testTag(CLI_USER_HOME_ROUTE_TAG)
                },
            ),
        )
    } else {
        Card(
            onClick = onOpenMap,
            colors = CardDefaults.cardColors(containerColor = colors.panel),
            shape = CliRadius.shape,
            modifier = Modifier.testTag(CLI_USER_HOME_MAP_TAG),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.user_home_map_disabled),
                    style = CliType.body,
                    color = colors.dim,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                CliButton(label = stringResource(R.string.user_home_map_setup), onClick = onOpenMap)
            }
        }
    }
}

internal const val CLI_USER_HOME_MAP_TAG = "cli_user_home_map"
internal const val CLI_USER_HOME_ROUTE_TAG = "cli_user_home_route"
internal const val CLI_USER_HOME_BOTTOM_TAG = "cli_user_home_bottom"
private val USER_PROFILE_GAP = 8.dp

// The 20/22 dp profile and chevron canvases each have about 5 dp of transparent side bearing.
private val USER_PROFILE_ART_INSET = 5.dp

internal fun userProfileArtPadding(): Dp = USER_PROFILE_GAP - USER_PROFILE_ART_INSET
internal fun userProfileLeadingSlot(): Dp = 22.dp + userProfileArtPadding()

internal const val CLI_USER_HOME_PROFILE_ICON_TAG = "cli_user_home_profile_icon"
internal const val CLI_USER_HOME_PROFILE_TEXT_TAG = "cli_user_home_profile_text"

@Composable
internal fun CliUserProfileChevron(expanded: Boolean, tint: Color, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180), label = "userProfileChevron")
    CliIcon(
        id = R.drawable.lin_arrow_down,
        contentDescription = null,
        tint = tint,
        size = size,
        modifier = modifier.rotate(angle)
    )
}
