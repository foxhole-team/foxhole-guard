package com.foxhole.guard.ui.cli.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.runtime.GeoIpFailure
import com.foxhole.guard.runtime.RemoteDownloadProgress
import com.foxhole.guard.ui.FoxholeUpdatePhase
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.components.CliBottomSheet
import com.foxhole.guard.ui.cli.components.CliPixelProgressBar
import com.foxhole.guard.ui.cli.components.CliSheetAction
import com.foxhole.guard.ui.cli.components.CliSheetActionsRow
import com.foxhole.guard.ui.cli.components.CliToggleRow
import com.foxhole.guard.ui.isRunning

@Composable
internal fun CliFoxholeDbUpdateSheet(
    groupLabel: String,
    autoUpdateEnabled: Boolean,
    onAutoUpdateChange: (Boolean) -> Unit,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
    progress: RemoteDownloadProgress?,
    failure: GeoIpFailure?,
    modifier: Modifier = Modifier,
    phase: FoxholeUpdatePhase = FoxholeUpdatePhase.IDLE,
) {
    val colors = LocalCliColors.current
    CliBottomSheet(
        onDismiss = onDismiss,
        modifier = modifier,
        title = stringResource(R.string.cli_foxdb_sheet_title),
        icon = R.drawable.lin_update,
        autoDismissAfterMillis = FOXHOLE_UPDATE_SUCCESS_HOLD_MS.takeIf {
            phase == FoxholeUpdatePhase.DONE || phase == FoxholeUpdatePhase.NO_UPDATE
        },
    ) {
        Text(
            text = stringResource(R.string.cli_foxdb_sheet_body, groupLabel),
            style = CliType.body,
            color = colors.fg,
        )
        Spacer(modifier = Modifier.height(CliSpacing.xs))
        CliToggleRow(
            label = stringResource(R.string.cli_foxdb_sheet_auto),
            icon = R.drawable.lin_restart,
            checked = autoUpdateEnabled,
            onToggle = onAutoUpdateChange,
            note = stringResource(R.string.cli_foxdb_sheet_auto_note),
        )
        Spacer(modifier = Modifier.height(CliSpacing.sm))
        if (phase.isRunning) {
            val percent = geoIpDownloadPercent(phase, progress)
            if (percent == null) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(8.dp).testTag("geo_map_indeterminate"),
                    color = colors.accent,
                    trackColor = colors.panel
                )
            } else {
                CliPixelProgressBar(percent = percent)
            }
            Spacer(modifier = Modifier.height(CliSpacing.xs))
            val label = when {
                phase == FoxholeUpdatePhase.VERIFYING -> stringResource(R.string.geo_map_installing)
                phase == FoxholeUpdatePhase.CHECKING -> stringResource(R.string.geo_map_checking)
                percent != null -> stringResource(R.string.cli_wizard_phase_downloading_percent, percent)
                else -> stringResource(R.string.cli_wizard_phase_downloading)
            }
            Text(label, style = CliType.small, color = colors.dim)
        } else if (phase == FoxholeUpdatePhase.FAILED && failure != null) {
            val message = geoIpFailureMessage(failure)
            Text(stringResource(message), style = CliType.small, color = colors.warn)
        }
        Spacer(modifier = Modifier.height(CliSpacing.sm))
        CliSheetActionsRow(
            actions = listOf(
                CliSheetAction(
                    label = stringResource(if (phase.isRunning) R.string.cancel else R.string.cli_foxdb_sheet_download),
                    onClick = if (phase.isRunning) onCancel else onDownload,
                ),
            ),
        )
    }
}

private const val FOXHOLE_UPDATE_SUCCESS_HOLD_MS = 900L

private fun geoIpFailureMessage(failure: GeoIpFailure): Int =
    when (failure) {
        GeoIpFailure.NETWORK -> R.string.geo_map_network_failed
        GeoIpFailure.SIGNATURE -> R.string.geo_map_signature_failed
        GeoIpFailure.MANIFEST -> R.string.geo_map_manifest_failed
        GeoIpFailure.INTEGRITY -> R.string.geo_map_integrity_failed
        GeoIpFailure.INSTALL -> R.string.geo_map_install_failed
    }
