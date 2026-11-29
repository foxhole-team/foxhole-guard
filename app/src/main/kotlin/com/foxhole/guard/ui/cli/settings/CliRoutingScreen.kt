package com.foxhole.guard.ui.cli.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.InstalledAppOption
import com.foxhole.guard.R
import com.foxhole.guard.ui.FoxholeBannerEvent
import com.foxhole.guard.ui.FoxholeBannerTone
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.RoutingRouteUiState
import com.foxhole.guard.ui.SettingsRouteUiState
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliTopBarLift
import com.foxhole.guard.ui.cli.CliTopContentGap
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled
import com.foxhole.guard.ui.cli.LocalCliType
import com.foxhole.guard.ui.cli.cliSlide
import com.foxhole.guard.ui.cli.components.CLI_MENU_ROW_MIN_HEIGHT
import com.foxhole.guard.ui.cli.components.CliBackRow
import com.foxhole.guard.ui.cli.components.CliChromeTailSpacer
import com.foxhole.guard.ui.cli.components.CliGlassHeaderScreen
import com.foxhole.guard.ui.cli.components.CliRoutingChangeConfirmSheet
import com.foxhole.guard.ui.cli.components.CliScreenHeader
import com.foxhole.guard.ui.cli.components.CliTopBarHelpButton
import com.foxhole.guard.ui.cli.components.CliTopBarHelpPresentation
import com.foxhole.guard.ui.cli.components.LocalCliIconMetricOverrides
import com.foxhole.guard.ui.cli.components.cliPressable
import com.foxhole.guard.ui.confirmPendingRoutingScenario
import com.foxhole.guard.ui.dismissPendingRoutingScenario
import com.foxhole.guard.ui.loadInstalledApps
import kotlinx.coroutines.launch

@Composable
internal fun CliRoutingScreen(
    viewModel: HomeViewModel,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val state by viewModel.settingsRouteState.collectAsStateWithLifecycle()
    val appState by viewModel.appPickerRouteState.collectAsStateWithLifecycle()
    val pendingRoutingScenario by viewModel.pendingRoutingScenarioConfirmation.collectAsStateWithLifecycle()
    val pixelArtEnabled = LocalCliPixelArtEnabled.current
    val settingsTypography = cliSettingsTypographyFor(LocalCliType.current, pixelArtEnabled)
    LaunchedEffect(Unit) { viewModel.loadInstalledApps() }
    var showPicker by rememberSaveable { mutableStateOf(false) }

    val firewallRule by viewModel.pendingRuleFirewall.collectAsStateWithLifecycle()
    if (firewallRule != null) {
        com.foxhole.guard.ui.cli.components.CliConfirmSheet(
            title = stringResource(R.string.rule_firewall_confirm_title),
            icon = R.drawable.lin_fire,
            question = stringResource(
                if (firewallRule == com.foxhole.core.model.AppTunnelLane.BLOCK) {
                    R.string.rule_firewall_block_message
                } else {
                    R.string.rule_firewall_exclude_message
                }
            ),
            secondaryLabel = stringResource(R.string.rule_firewall_keep_off),
            confirmLabel = stringResource(R.string.rule_firewall_enable_now),
            onDismiss = { viewModel.pendingRuleFirewall.value = null },
            onConfirm = {
                viewModel.pendingRuleFirewall.value = null
                viewModel.onFirewallEnabledChanged(true)
            },
        )
    } else {
        pendingRoutingScenario?.let { change ->
            CliRoutingChangeConfirmSheet(
                change = change,
                onConfirm = viewModel::confirmPendingRoutingScenario,
                onDismiss = viewModel::dismissPendingRoutingScenario,
            )
        }
    }

    BackHandler(enabled = showPicker) { showPicker = false }
    CompositionLocalProvider(
        LocalCliIconMetricOverrides provides cliSettingsIconMetrics(pixelArtEnabled),
        LocalCliType provides settingsTypography,
    ) {
        AnimatedContent(
            targetState = showPicker,
            transitionSpec = { cliSlide(forward = targetState) },
            modifier = modifier,
            label = "appsPicker",
        ) { picker ->
            if (picker) {
                CliAppPickerScreen(
                    viewModel = viewModel,
                    state = appState,
                    onBack = { showPicker = false },
                    modifier = Modifier
                        .statusBarsPadding()
                        .offset(y = -CliTopBarLift)
                        .padding(top = CliTopContentGap),
                )
            } else {
                CliRoutingRootColumn(
                    viewModel = viewModel,
                    state = state,
                    appState = appState,
                    onBack = onBack,
                    onAddApps = { showPicker = true },
                )
            }
        }
    }
}

@Composable
private fun CliRoutingRootColumn(
    viewModel: HomeViewModel,
    state: SettingsRouteUiState,
    appState: RoutingRouteUiState,
    onBack: (() -> Unit)?,
    onAddApps: () -> Unit,
) {
    CliGlassHeaderScreen(
        header = {
            if (onBack != null) {
                CliBackRow(label = stringResource(R.string.cli_route_back), onBack = onBack)
            } else {
                CliScreenHeader(
                    label = stringResource(R.string.cli_dock_apps),
                    icon = R.drawable.lin_apps,
                    trailing = if (com.foxhole.guard.ui.cli.LocalHideHints.current) {
                        null
                    } else {
                        (
                            {
                                CliTopBarHelpButton(
                                    bodyRes = R.string.cli_help_routing_body,
                                    presentation = CliTopBarHelpPresentation(
                                        titleRes = R.string.cli_help_routing_title,
                                        icon = R.drawable.lin_apps,
                                        itemIcons = ROUTING_HELP_ICONS,
                                    ),
                                )
                            }
                            )
                    },
                )
            }
        },
    ) { topInset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = CliSpacing.md),
        ) {
            Spacer(modifier = Modifier.height(topInset))
            CliRoutingRootSections(
                viewModel = viewModel,
                state = state,
                appState = appState,
                onAddApps = onAddApps,
            )
            CliChromeTailSpacer()
        }
    }
}

@Composable
private fun CliRoutingRootSections(
    viewModel: HomeViewModel,
    state: SettingsRouteUiState,
    appState: RoutingRouteUiState,
    onAddApps: () -> Unit,
) {
    val resources = LocalContext.current.resources
    val scope = rememberCoroutineScope()
    val onMissingAppsRejected: (CliMissingAppsTarget) -> Unit = { target ->
        scope.launch {
            viewModel.snackbars.emit(
                FoxholeBannerEvent(
                    message = resources.getString(
                        when (target) {
                            CliMissingAppsTarget.VPN -> R.string.split_tunnel_requires_apps
                            CliMissingAppsTarget.TOR -> R.string.privacy_route_select_apps_first
                        },
                    ),
                    tone = FoxholeBannerTone.INFO,
                    durationMillis = MISSING_APPS_WARNING_VISIBLE_MS,
                ),
            )
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        CliVpnModeSection(
            viewModel = viewModel,
            settings = state.settings,
            onMissingAppsRejected = onMissingAppsRejected,
        )
        Spacer(modifier = Modifier.height(CliSpacing.sm))
        CliAssignedAppsSection(
            viewModel = viewModel,
            state = state,
            appState = appState,
            onAddApps = onAddApps,
        )
        Spacer(modifier = Modifier.height(CliSpacing.sm))
        CliSiteRulesSection(viewModel = viewModel, activePreset = appState.activePreset)
        Spacer(modifier = Modifier.height(CliSpacing.sm))
    }
}

internal const val MISSING_APPS_WARNING_VISIBLE_MS = 6_000L

private val ROUTING_HELP_ICONS = listOf(
    R.drawable.lin_link,
    R.drawable.lin_device,
    R.drawable.lin_forbidden,
    R.drawable.lin_incognito,
)

@Composable
internal fun CliInstalledAppRow(
    app: InstalledAppOption,
    trailing: @Composable () -> Unit,
    onTap: () -> Unit,
) {
    val colors = LocalCliColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = CLI_MENU_ROW_MIN_HEIGHT)
            .cliPressable(onClick = onTap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = rememberCliAppIcon(
            packageName = app.packageName,
            versionCode = app.versionCode,
            lastUpdateTime = app.lastUpdateTime,
            bitmapSize = 18.dp,
        )
        if (icon != null) {
            Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(18.dp))
        } else {
            Box(modifier = Modifier.size(18.dp))
        }
        Spacer(modifier = Modifier.width(CliSpacing.sm))
        Text(
            text = app.label.ifEmpty { app.packageName },
            style = CliType.body,
            color = colors.dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}
