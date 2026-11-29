package com.foxhole.guard.router.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterEngineImpact
import com.foxhole.guard.router.RouterUpdateAvailability
import com.foxhole.guard.router.RouterUpdateControlState
import com.foxhole.guard.router.RouterUpdateFailureReason
import com.foxhole.guard.router.RouterUpdateOperation
import com.foxhole.guard.router.RouterUpdateStatus
import com.foxhole.guard.ui.cli.components.CliButton
import com.foxhole.guard.ui.cli.components.CliPixelProgressBar

@Composable
internal fun GuardRouterPackageUpdateRow(updateAvailable: Boolean, enabled: Boolean, onOpen: () -> Unit) {
    GuardRouterTableRow(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, onClick = onOpen)) {
        Icon(painterResource(R.drawable.lin_restart), null, Modifier.size(16.dp))
        Text(
            stringResource(R.string.router_package_update_screen),
            Modifier.weight(1f),
            style = com.foxhole.guard.ui.cli.cliRowTextStyle()
        )
        if (updateAvailable) GuardRouterUpdateDot()
        Icon(painterResource(R.drawable.lin_arrow_right), null, Modifier.size(20.dp))
    }
    HorizontalDivider()
}

@Composable
internal fun GuardRouterUpdateDot(modifier: Modifier = Modifier) {
    val colors = com.foxhole.guard.ui.cli.LocalCliColors.current
    val color = if (colors.bg.luminance() > .5f) {
        androidx.compose.ui.graphics.Color(
            0xFF125F9F
        )
    } else {
        androidx.compose.ui.graphics.Color(0xFF72B9FF)
    }
    val label = stringResource(R.string.guard_router_router_updates_available)
    com.foxhole.guard.ui.cli.components.CliPulseDot(
        color,
        modifier.semantics {
            stateDescription = label
        },
        size = 10.dp,
        core = 2.dp
    )
}

@Composable
internal fun GuardRouterPackageUpdates(
    state: RouterUpdateControlState,
    enabled: Boolean,
    onAuto: (Boolean) -> Unit,
    checking: Boolean = false,
    loadNotes: suspend (String) -> String? = com.foxhole.guard.router.RouterPackageReleaseNotes::read
) {
    val status = state.status
    val autoLabel = stringResource(R.string.guard_router_router_updates_auto)
    val checked = status?.autoUpdate?.enabled == true
    RouterAutoUpdateRow(state, enabled, onAuto, autoLabel, checked)
    val target = status?.availableVersion?.takeIf {
        status.availability == RouterUpdateAvailability.AVAILABLE && !state.deviceCheckedCurrent
    }
    val rows = packageVersionRows(status, target, state)
    GuardRouterReviewTable(rows)
    val failure = if (state.deviceCheckedCurrent) null else status?.autoUpdate?.suspendedReason ?: status?.failureReason ?: state.failure
    val statusLabel = packageUpdateLabel(failure, state, checking)
    val hasResult = hasPackageCheckResult(checking, state, failure)
    val available = statusLabel == R.string.guard_router_router_updates_available
    RouterPackageResult(state, failure, statusLabel, hasResult, available)
    RouterUpdatedVersionNotes(loadNotes, status, target)
    val progress = state.job?.progress?.takeIf { it.running && it.operation == RouterUpdateOperation.APPLY }
        ?: status?.activeAutomaticJob?.takeIf { it.running && it.operation == RouterUpdateOperation.APPLY }
    if (progress != null) {
        Column(
            Modifier.fillMaxWidth().semantics {
                liveRegion = LiveRegionMode.Polite
            },
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CliPixelProgressBar(
                fraction = progress.progressPercent / 100f,
                modifier = Modifier.fillMaxWidth().semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(progress.progressPercent / 100f, 0f..1f)
                }
            )
            Text(stringResource(R.string.guard_router_router_updates_progress, progress.progressPercent))
        }
    }
    if (state.canApply && state.plan?.impact == RouterEngineImpact.RECONNECT_REQUIRED) {
        Text(
            stringResource(R.string.guard_router_router_updates_reconnect_note),
            style = MaterialTheme.typography.bodySmall
        )
    }
    if (status?.supported == true && !status.autoUpdate.enabled) {
        com.foxhole.guard.router.RouterUpdateNotificationAccess()
    }
}

@Composable
private fun packageVersionRows(
    status: RouterUpdateStatus?,
    target: String?,
    state: RouterUpdateControlState,
): List<Pair<String, String>> =
    buildList {
        val installed = status?.currentVersion
        add(stringResource(R.string.router_package_installed_version) to (installed ?: "—"))
        if (target != null && target != installed) {
            add(
                stringResource(R.string.router_package_target_version) to target
            )
        }
        state.plan?.changes?.filter { it.id != "foxhole" }?.forEach {
            add(
                it.id to (it.fromVersion + " → " + it.toVersion)
            )
        }
    }

@Composable
private fun packageUpdateLabel(
    failure: RouterUpdateFailureReason?,
    state: RouterUpdateControlState,
    checking: Boolean,
): Int =
    when {
        failure != null -> routerUpdateFailureLabel(failure)
        state.unreachable -> R.string.guard_router_router_updates_unreachable
        else -> updateAvailabilityLabel(state, checking)
    }

private fun hasPackageCheckResult(
    checking: Boolean,
    state: RouterUpdateControlState,
    failure: RouterUpdateFailureReason?,
): Boolean =
    !checking && !state.running && !state.unreachable && state.supported == true && failure == null

@Composable
internal fun GuardRouterPackageUpdateFooter(
    state: RouterUpdateControlState,
    enabled: Boolean,
    onCheck: () -> Unit,
    onApply: () -> Unit,
    onRefresh: () -> Unit,
    checking: Boolean = false
) {
    val checkingNow = isCheckingPackage(checking, state)
    val refresh = needsStatusRefresh(state)
    CliButton(
        label = stringResource(
            if (checkingNow) {
                R.string.guard_router_router_updates_checking
            } else if (state.canApply) {
                R.string.guard_router_router_updates_apply
            } else if (refresh) {
                R.string.guard_router_router_updates_status
            } else {
                R.string.guard_router_router_updates_check_entry
            }
        ),
        onClick = when { state.canApply -> onApply
            refresh -> onRefresh
            else -> onCheck },
        modifier = Modifier.fillMaxWidth().heightIn(min = GuardRouterActionHeight),
        enabled = enabled && !checkingNow && (state.canApply || refresh || state.canCheck),
        filled = false,
    )
}

private fun isCheckingPackage(checking: Boolean, state: RouterUpdateControlState): Boolean =
    checking || state.deviceDownloading || state.pending?.operation == RouterUpdateOperation.CHECK ||
        listOfNotNull(state.job?.progress, state.status?.activeAutomaticJob).any {
            it.running && it.operation == RouterUpdateOperation.CHECK
        }

private fun needsStatusRefresh(state: RouterUpdateControlState): Boolean =
    state.running || state.unreachable || state.supported == null ||
        state.status?.availability == RouterUpdateAvailability.AVAILABLE && state.plan == null

private fun updateAvailabilityLabel(state: RouterUpdateControlState, checking: Boolean = false): Int = when {
    state.applied -> R.string.router_update_applied
    state.deviceDownloading || checking -> R.string.guard_router_router_updates_checking
    state.deviceCheckedCurrent -> R.string.guard_router_router_updates_current
    state.pending?.operation == RouterUpdateOperation.APPLY -> R.string.guard_router_router_updates_uncertain
    state.pending?.operation == RouterUpdateOperation.CHECK ||
        state.job?.progress?.let { it.running && it.operation == RouterUpdateOperation.CHECK } == true ||
        state.status?.activeAutomaticJob?.let {
            it.running && it.operation == RouterUpdateOperation.CHECK
        } == true -> R.string.guard_router_router_updates_checking
    state.pending != null || state.reconnecting -> R.string.guard_router_router_updates_waiting
    state.job?.running == true || state.status?.busy == true || state.status?.activeAutomaticJob?.running == true -> R.string.guard_router_router_updates_running
    state.supported == false -> R.string.guard_router_router_updates_unsupported
    else -> when (state.status?.availability) {
        RouterUpdateAvailability.CURRENT -> R.string.guard_router_router_updates_current
        RouterUpdateAvailability.AVAILABLE -> R.string.guard_router_router_updates_available
        RouterUpdateAvailability.UNSUPPORTED -> R.string.guard_router_router_updates_unsupported
        RouterUpdateAvailability.CHECK_FAILED -> R.string.guard_router_router_updates_check_failed
        else -> R.string.guard_router_router_updates_not_checked
    }
}

internal fun routerUpdateFailureLabel(reason: RouterUpdateFailureReason): Int = when (reason) {
    RouterUpdateFailureReason.UNSUPPORTED_TARGET -> R.string.guard_router_router_updates_unsupported
    RouterUpdateFailureReason.NOT_CHECKED -> R.string.guard_router_router_updates_not_checked
    RouterUpdateFailureReason.RELEASE_UNAVAILABLE -> R.string.guard_router_router_updates_release_unavailable
    RouterUpdateFailureReason.AUTHENTICATION_FAILED -> R.string.guard_router_router_updates_auth_failed
    RouterUpdateFailureReason.STALE_PLAN, RouterUpdateFailureReason.STALE_SESSION -> R.string.guard_router_router_updates_stale
    RouterUpdateFailureReason.BUSY -> R.string.guard_router_router_engines_busy
    RouterUpdateFailureReason.NO_SPACE -> R.string.guard_router_router_updates_no_space
    RouterUpdateFailureReason.DOWNLOAD_FAILED -> R.string.guard_router_router_updates_download_failed
    RouterUpdateFailureReason.PACKAGE_VERIFICATION_FAILED, RouterUpdateFailureReason.DOWNGRADE_REJECTED,
    RouterUpdateFailureReason.VERSION_IDENTITY_CONFLICT -> R.string.guard_router_router_updates_verification_failed
    RouterUpdateFailureReason.ROLLBACK_UNAVAILABLE -> R.string.guard_router_router_updates_rollback_unavailable
    RouterUpdateFailureReason.RAM_STAGE_UNAVAILABLE -> R.string.guard_router_router_updates_ram_unavailable
    RouterUpdateFailureReason.ROUTER_UNAVAILABLE -> R.string.guard_router_router_updates_unreachable
    RouterUpdateFailureReason.RECOVERY_REQUIRED -> R.string.guard_router_router_engines_recovery
    RouterUpdateFailureReason.LEGACY_CONNECTION_ACTIVE -> R.string.guard_router_router_updates_disconnect_before_update
    RouterUpdateFailureReason.INVALID_REQUEST -> R.string.guard_router_router_updates_invalid_response
}

@Composable
private fun RouterAutoUpdateRow(
    state: RouterUpdateControlState,
    enabled: Boolean,
    onAuto: (Boolean) -> Unit,
    autoLabel: String,
    checked: Boolean,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
            checked,
            enabled = enabled && state.canSetAuto,
            role = Role.Switch,
            onValueChange = onAuto
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(autoLabel, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.clearAndSetSemantics {}) {
            GuardRouterSwitch(checked = checked, onCheckedChange = onAuto, enabled = enabled && state.canSetAuto)
        }
    }
}

@Composable
private fun RouterPackageResult(
    state: RouterUpdateControlState,
    failure: RouterUpdateFailureReason?,
    statusLabel: Int,
    hasResult: Boolean,
    available: Boolean,
) {
    if (hasResult && (available || statusLabel == R.string.guard_router_router_updates_current)) {
        val colors = com.foxhole.guard.ui.cli.LocalCliColors.current
        val tint = if (available) MaterialTheme.colorScheme.primary else guardRouterActionConnectColor()
        Surface(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            shape = MaterialTheme.shapes.medium,
            color = colors.panel,
            border = BorderStroke(1.dp, tint)
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painterResource(if (available) R.drawable.lin_update else R.drawable.lin_check),
                    null,
                    Modifier.size(20.dp),
                    tint = tint
                )
                Text(stringResource(statusLabel), style = MaterialTheme.typography.titleSmall, color = colors.fg)
            }
        }
    } else {
        Text(
            stringResource(statusLabel),
            style = MaterialTheme.typography.titleSmall,
            color = if (failure != null || state.unreachable) MaterialTheme.colorScheme.error else androidx.compose.material3.LocalContentColor.current,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

@Composable
private fun RouterUpdatedVersionNotes(
    loadNotes: suspend (String) -> String?,
    status: RouterUpdateStatus?,
    target: String?,
) {
    if (target != null && status != null && target != status.currentVersion) {
        androidx.compose.runtime.key(status.routerId, target, status.lastCheckedAtUnixMs) {
            val body = androidx.compose.runtime.produceState<String?>(null) {
                value = loadNotes(target).orEmpty()
            }.value
            Text(stringResource(R.string.router_package_release_notes), style = MaterialTheme.typography.titleSmall)
            Text(
                body?.ifBlank { stringResource(R.string.router_package_notes_unavailable) }
                    ?: stringResource(R.string.router_package_notes_loading),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
