package com.foxhole.guard.router.ui

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlSnapshot
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.RouterPackageStatus
import com.foxhole.guard.router.routerCountryDirectControl
import com.foxhole.guard.router.routerDisplayCountryCode
import com.foxhole.guard.router.routerVpnServerEnabled
import com.foxhole.guard.ui.cli.CliColors
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.components.CliButton
import com.foxhole.guard.ui.cli.components.CliSheetCloseAction
import com.foxhole.guard.ui.cli.components.CliSheetFooterAction
import com.foxhole.guard.ui.cli.help.GuardHelpBlocks
import com.foxhole.guard.ui.cli.help.HelpBlock
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun RouterVpnCombinedHelp() {
    GuardHelpBlocks(
        listOf(
            HelpBlock.Heading(R.string.guard_router_router_review_profiles, R.drawable.lin_profiles),
            HelpBlock.Paragraph(R.string.help_router_transfer),
            HelpBlock.Paragraph(R.string.guard_router_router_control_vpn_help),
            HelpBlock.Heading(R.string.guard_router_router_control_lan_clients, R.drawable.lin_device),
            HelpBlock.Paragraph(R.string.guard_router_router_control_lan_help),
        ),
        scope = "router-vpn-and-devices"
    )
}

@Composable
internal fun RouterSettingsCombinedHelp() {
    GuardHelpBlocks(
        listOf(
            HelpBlock.Heading(
                R.string.guard_router_router_control_enable,
                R.drawable.lin_settings
            ),
            HelpBlock.Paragraph(R.string.guard_router_router_control_enable_help),
            HelpBlock.Heading(
                R.string.router_home_server,
                R.drawable.lin_router
            ),
            HelpBlock.Paragraph(R.string.router_home_server_help),
            HelpBlock.Heading(
                R.string.guard_router_router_review_local_traffic,
                R.drawable.lin_globe
            ),
            HelpBlock.Paragraph(R.string.guard_router_router_help_country_source),
            HelpBlock.Heading(
                R.string.router_games_direct,
                R.drawable.lin_apps
            ),
            HelpBlock.Paragraph(R.string.router_games_direct_help),
            HelpBlock.Heading(
                R.string.router_smart_title,
                R.drawable.lin_router
            ),
            HelpBlock.Paragraph(R.string.guard_router_router_control_home_help),
            HelpBlock.Heading(
                R.string.guard_router_router_control_home_vpn,
                R.drawable.lin_router
            ),
            HelpBlock.Paragraph(R.string.guard_router_router_control_home_vpn_help),
            HelpBlock.Heading(
                R.string.guard_router_router_control_hide_offline,
                R.drawable.lin_eye_off
            ),
            HelpBlock.Paragraph(R.string.guard_router_router_control_hide_offline_help),
        ),
        scope = "router-settings"
    )
}

@Composable
internal fun RouterAboutContent(state: RouterControlState, loading: Boolean = false) {
    val unknown = stringResource(R.string.router_about_unknown)
    val about = state.about?.takeIf { state.aboutPairingId == state.selectedRouterId }
    val snapshot = state.snapshot
    val countryCode = routerDisplayCountryCode(
        state.preferences,
        state.routerCountryCode,
        snapshot?.countries
    ).orEmpty()
    val localTraffic = localTrafficSummary(snapshot, state)
    val serverEnabled = routerVpnServerEnabled(snapshot)
    val states = listOf(localTraffic, serverEnabled)
    val statusRows = routerStatusLabels(states)
    val indicatorColors = buildMap {
        // The two rows after the address are the only Boolean software statuses.
        states.forEachIndexed { index, value -> value?.let { put(index + 6, it) } }
    }
    val colors = com.foxhole.guard.ui.cli.LocalCliColors.current
    val monochrome = com.foxhole.guard.ui.cli.LocalCliMonochrome.current
    val indicators = routerStatusIndicators(indicatorColors, colors, monochrome)
    val rows = routerAboutRows(about, state, unknown, countryCode, statusRows)
    RouterDataViewport(loading) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            GuardRouterReviewTable(
                rows,
                listOf(
                    R.drawable.lin_journal, R.drawable.lin_journal, R.drawable.lin_router, R.drawable.lin_globe,
                    R.drawable.lin_settings, R.drawable.lin_globe, R.drawable.lin_globe, R.drawable.lin_router, R.drawable.lin_power
                ),
                countryCodes = countryCode.takeIf { it.matches(Regex("[A-Z]{2}")) }?.let { mapOf(3 to it) }.orEmpty(),
                filled = false,
                valueIndicators = indicators
            )
        }
    }
}

@Composable
private fun localTrafficSummary(snapshot: RouterControlSnapshot?, state: RouterControlState): Boolean? =
    snapshot?.let {
        when {
            it.settings["localRules"] == JsonPrimitive(false) || it.countries.isEmpty() -> false
            else -> state.countryDirectEffective ?: routerCountryDirectControl(state.preferences, state.routerCountryCode, it)
                .checked.takeIf { enabled -> enabled }
        }
    }

@Composable
private fun routerStatusLabels(states: List<Boolean?>): List<String> =
    states.map { value ->
        stringResource(
            when (value) {
                true -> R.string.router_setting_enabled
                false -> R.string.router_setting_disabled
                null -> R.string.router_about_unknown
            }
        )
    }

@Composable
private fun routerStatusIndicators(
    indicatorColors: Map<Int, Boolean>,
    colors: CliColors,
    monochrome: Boolean,
): Map<Int, Color> =
    indicatorColors.mapValues { (_, enabled) ->
        when {
            colors.bg == Color.Black -> if (enabled) Color.White else Color(0xFF777777)
            monochrome -> if (enabled) colors.fg else colors.dim
            enabled -> colors.ok
            else -> colors.err
        }
    }

@Composable
private fun routerAboutRows(
    about: RouterPackageStatus?,
    state: RouterControlState,
    unknown: String,
    countryCode: String,
    statusRows: List<String>,
): List<Pair<String, String>> =
    listOf(
        stringResource(R.string.router_about_package) to (about?.packageVersion ?: state.lastAuthenticatedPackageVersion ?: unknown),
        stringResource(R.string.router_about_firmware) to (about?.routerInfo?.firmwareVersion ?: unknown),
        stringResource(R.string.router_about_model) to (about?.routerInfo?.model ?: unknown),
        stringResource(R.string.router_about_country) to countryCode.ifBlank { unknown },
        stringResource(R.string.router_about_storage) to (about?.storage ?: unknown),
        stringResource(R.string.router_about_ip) to (about?.routerInfo?.lanAddress ?: unknown),
        stringResource(R.string.router_about_local_traffic) to statusRows[0],
        stringResource(R.string.router_home_server) to statusRows[1],
        "Hysteria 2" to (about?.hysteriaComponent?.let { "${it.version} · ${it.storage}" } ?: unknown),
    )

@Composable
internal fun RouterServerActionContent(
    state: RouterControlState,
    publicIpAck: Boolean,
    onPublicIpAck: (Boolean) -> Unit,
    onReadStatus: () -> Unit
) {
    val plan = state.vpnServer.plan
    val job = state.vpnServer.job
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val info = MaterialTheme.colorScheme.secondary
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (job != null) {
            if (job.running) {
                LinearProgressIndicator(progress = { job.progressPercent / 100f }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.router_server_job_running) + " " + job.progressPercent + "%")
                if (state.stage != RouterControlStage.CONNECTED) {
                    Text(
                        stringResource(R.string.router_server_status_unknown),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text(
                    stringResource(
                        if (job.succeeded) R.string.router_server_job_done else R.string.router_server_job_failed
                    ),
                    color = if (job.succeeded) routerConnectColor() else MaterialTheme.colorScheme.error
                )
            }
            RouterManagedActionButton(
                stringResource(R.string.router_server_read_status),
                onReadStatus,
                Modifier.fillMaxWidth(),
                enabled = state.stage == RouterControlStage.CONNECTED && !state.busy
            )
        } else {
            Text(
                stringResource(
                    when {
                        plan?.available != true -> R.string.router_server_unavailable
                        plan.action == "reuse" -> R.string.router_server_reuse
                        else -> R.string.router_server_install
                    },
                    plan?.componentVersion.orEmpty()
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            if (plan?.downloadBytes != null) {
                Text(
                    stringResource(
                        R.string.router_server_download,
                        Formatter.formatFileSize(context, plan.downloadBytes)
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            TextButton(shape = CliRadius.shape, onClick = {
                uri.openUri("https://github.com/foxhole-team/foxhole-openwrt-client/releases")
            }) {
                Text("GitHub", color = info)
            }
            Surface(
                color = info.copy(alpha = .08f),
                border = BorderStroke(1.dp, info.copy(alpha = .65f)),
                shape = MaterialTheme.shapes.small
            ) {
                Row(
                    Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(painterResource(R.drawable.lin_info), null, Modifier.size(20.dp), tint = info)
                    Text(
                        stringResource(R.string.router_server_public_ip),
                        Modifier.weight(1f),
                        color = info,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            if (plan?.available == true) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = publicIpAck, onCheckedChange = onPublicIpAck)
                    Text(stringResource(R.string.router_server_public_ack), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
internal fun RouterServerActionFooter(
    state: RouterControlState,
    publicIpAck: Boolean,
    onConfirm: () -> Unit,
    onBack: () -> Unit
) {
    if (state.vpnServer.job == null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RouterManagedActionButton(
                stringResource(R.string.guard_router_router_review_back),
                onBack,
                Modifier.weight(1f),
                enabled = !state.busy
            )
            RouterManagedActionButton(
                stringResource(R.string.router_server_enable),
                onConfirm,
                Modifier.weight(1f),
                enabled = !state.busy && state.vpnServer.plan?.available == true && publicIpAck,
                positive = true
            )
        }
    }
}

@Composable
private fun RouterManagedActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean = true,
    positive: Boolean = false
) {
    CliButton(
        label = label,
        onClick = onClick,
        modifier = modifier.heightIn(min = GuardRouterActionHeight),
        enabled = enabled,
        color = if (positive) routerConnectColor() else LocalGuardRouterColors.current.foreground,
        filled = false
    )
}

@Composable
internal fun RouterConfirmationModal(
    title: Int,
    confirmLabel: Int,
    enabled: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    icon: Int = R.drawable.lin_trash,
    destructive: Boolean = true,
    titleMaxLines: Int = 2,
    content: @Composable ColumnScope.() -> Unit
) {
    com.foxhole.guard.ui.cli.components.CliBottomSheet(
        onDismiss = onDismiss,
        title = stringResource(
            title
        ),
        titleMaxLines = titleMaxLines,
        icon = icon,
        sheetGesturesEnabled = !busy,
        closeAction = CliSheetCloseAction(
            enabled = !busy,
            label = stringResource(R.string.guard_router_vpn_cancel),
            visible = true
        ),
        footerAction = CliSheetFooterAction.Trailing {
            CliButton(
                label = stringResource(confirmLabel),
                onClick = onConfirm,
                enabled = enabled && !busy,
                color = when {
                    destructive -> guardRouterDeleteColor()
                    confirmLabel == R.string.router_switch_profile -> guardRouterActionConnectColor()
                    else -> routerConnectColor()
                },
                filled = !destructive,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            )
        },
        content = content
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun RouterVpnProfileChoiceContent(
    servers: List<kotlinx.serialization.json.JsonObject>,
    chosen: String?,
    enabled: Boolean,
    onHold: (String) -> Unit = {},
    onChoose: (String) -> Unit
) {
    if (servers.isEmpty()) {
        Text(
            stringResource(R.string.guard_router_router_review_no_profiles),
            style = MaterialTheme.typography.bodyMedium
        )
    }
    servers.forEach { server ->
        val id = (server["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val name = (server["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val protocol = (server["protocol"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val shape = RoundedCornerShape(CliRadius.control)
        Surface(
            modifier = Modifier.fillMaxWidth().clip(
                shape
            ).combinedClickable(
                enabled = enabled,
                onClick = { onChoose(id) },
                onLongClick = { onHold(id) }
            ),
            shape = shape,
            color = if (com.foxhole.guard.ui.cli.LocalCliOutlineOnly.current) Color.Transparent else MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RadioButton(chosen == id, onClick = null, enabled = enabled)
                Text(
                    name,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                com.foxhole.guard.ui.cli.components.CliProtocolBadge(protocol)
            }
        }
    }
}
