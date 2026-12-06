package com.foxhole.guard.ui.cli.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.foxhole.core.model.UpdateSourceSettings
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.components.CliBadge
import com.foxhole.guard.ui.cli.components.CliBottomSheet
import com.foxhole.guard.ui.cli.components.CliButton
import com.foxhole.guard.ui.cli.components.CliIcon
import com.foxhole.guard.ui.cli.components.CliInfoSheet
import com.foxhole.guard.ui.cli.components.CliInputRow
import com.foxhole.guard.ui.cli.components.CliRowDivider
import com.foxhole.guard.ui.cli.components.CliRowInfoGlyph
import com.foxhole.guard.ui.cli.components.CliSheetCloseAction
import com.foxhole.guard.ui.cli.components.CliSheetFooterAction
import com.foxhole.guard.ui.cli.components.CliSheetHeaderIconRole
import com.foxhole.guard.ui.cli.components.CliToggleRow
import com.foxhole.guard.ui.cli.components.CliTopBarSettingsButton
import com.foxhole.guard.ui.cli.components.LocalCliBottomSheetDismissAfter
import com.foxhole.guard.ui.cli.components.cliModalHeaderIconSizeFor
import com.foxhole.guard.ui.motion.SheetIconButton as IconButton

@Composable
internal fun CliUpdateSourcesButton(
    sources: UpdateSourceSettings,
    appChannelEditable: Boolean,
    updateChecksEnabled: Boolean,
    autoUpdateEnabled: Boolean,
    onUpdateChecksChange: (Boolean) -> Unit,
    onAutoUpdateChange: (Boolean) -> Unit,
    onApply: (UpdateSourceSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCliColors.current
    var open by rememberSaveable { mutableStateOf(false) }
    CliTopBarSettingsButton(
        contentDescription = stringResource(R.string.cli_updates_sources_title),
        onClick = { open = true },
        modifier = modifier,
        tint = colors.accent,
    )
    if (open) {
        CliUpdateSourcesSheet(
            sources = sources,
            appChannelEditable = appChannelEditable,
            updateChecksEnabled = updateChecksEnabled,
            autoUpdateEnabled = autoUpdateEnabled,
            onDismiss = { open = false },
            onApply = { next, checkUpdates, autoUpdate ->
                onApply(next)
                if (checkUpdates != updateChecksEnabled) onUpdateChecksChange(checkUpdates)
                if (autoUpdate != autoUpdateEnabled) onAutoUpdateChange(autoUpdate)
                open = false
            },
        )
    }
}

@Composable
private fun CliUpdateSourcesSheet(
    sources: UpdateSourceSettings,
    appChannelEditable: Boolean,
    updateChecksEnabled: Boolean,
    autoUpdateEnabled: Boolean,
    onDismiss: () -> Unit,
    onApply: (UpdateSourceSettings, Boolean, Boolean) -> Unit,
) {
    val checkUpdatesBinding = rememberSaveable { mutableStateOf(updateChecksEnabled) }
    var checkUpdates by checkUpdatesBinding
    val autoUpdateBinding = rememberSaveable { mutableStateOf(autoUpdateEnabled) }
    var autoUpdate by autoUpdateBinding
    val databaseBinding = rememberSaveable { mutableStateOf(sources.databaseBaseUrl) }
    var database by databaseBinding
    val releasesBinding = rememberSaveable { mutableStateOf(sources.appReleasesUrl) }
    var releases by releasesBinding
    val tokenBinding = rememberSaveable { mutableStateOf(sources.appReleasesToken) }
    var token by tokenBinding
    val databaseOpenBinding = rememberSaveable { mutableStateOf(false) }
    var databaseOpen by databaseOpenBinding
    val releasesOpenBinding = rememberSaveable { mutableStateOf(false) }
    var releasesOpen by releasesOpenBinding
    val noteOpenBinding = rememberSaveable { mutableStateOf(false) }
    var noteOpen by noteOpenBinding
    val officialLabel = stringResource(R.string.cli_updates_sources_official)
    val databaseRow = cliUpdateSourceRowPresentation(database)
    val releasesRow = cliUpdateSourceRowPresentation(releases)
    if (noteOpen) {
        CliInfoSheet(
            text = stringResource(R.string.cli_updates_sources_note),
            onDismiss = { noteOpen = false },
        )
    }
    CliUpdateSourceList(appChannelEditable, onDismiss, onApply, checkUpdatesBinding, autoUpdateBinding, databaseBinding, releasesBinding, tokenBinding, databaseOpenBinding, releasesOpenBinding, noteOpenBinding, officialLabel, databaseRow, releasesRow)
}

@Composable
private fun CliUpdateChannelRow(
    label: String,
    value: String,
    official: Boolean,
    officialLabel: String,
    editing: Boolean,
    onToggleEdit: () -> Unit,
) {
    val colors = LocalCliColors.current
    Row(
        modifier = Modifier.height(CHANNEL_ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = CliType.body, color = colors.dim, maxLines = 1)
        Spacer(modifier = Modifier.width(CliSpacing.sm))
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.Top,
        ) {
            if (value.isNotBlank()) {
                Text(
                    text = value,
                    style = CliType.body,
                    color = colors.fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (official) {
                if (value.isNotBlank()) Spacer(modifier = Modifier.width(BADGE_GAP))
                CliBadge(text = officialLabel, color = colors.ok)
            }
        }
        Spacer(modifier = Modifier.width(CliSpacing.sm))
        UpdateSourceIconButton(
            icon = if (editing) R.drawable.lin_check else R.drawable.lin_edit,
            description = stringResource(R.string.cli_updates_sources_change),
            onClick = onToggleEdit,
        )
    }
}

internal data class CliUpdateSourceRowPresentation(
    val value: String,
    val official: Boolean,
)

internal fun cliUpdateSourceRowPresentation(configuredValue: String): CliUpdateSourceRowPresentation =
    CliUpdateSourceRowPresentation(
        value = configuredValue.takeUnless(String::isBlank).orEmpty(),
        official = configuredValue.isBlank(),
    )

private val BADGE_GAP = 3.dp

private val CHANNEL_ROW_HEIGHT = 48.dp

@Composable
private fun UpdateSourceIconButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        CliIcon(id = icon, contentDescription = description, tint = LocalCliColors.current.accent)
    }
}

@Composable
private fun CliUpdateSourceList(
    appChannelEditable: Boolean,
    onDismiss: () -> Unit,
    onApply: (UpdateSourceSettings, Boolean, Boolean) -> Unit,
    checkUpdatesBinding: MutableState<Boolean>,
    autoUpdateBinding: MutableState<Boolean>,
    databaseBinding: MutableState<String>,
    releasesBinding: MutableState<String>,
    tokenBinding: MutableState<String>,
    databaseOpenBinding: MutableState<Boolean>,
    releasesOpenBinding: MutableState<Boolean>,
    noteOpenBinding: MutableState<Boolean>,
    officialLabel: String,
    databaseRow: CliUpdateSourceRowPresentation,
    releasesRow: CliUpdateSourceRowPresentation,
) {
    var checkUpdates by checkUpdatesBinding
    var autoUpdate by autoUpdateBinding
    var database by databaseBinding
    var releases by releasesBinding
    var token by tokenBinding
    var databaseOpen by databaseOpenBinding
    var releasesOpen by releasesOpenBinding
    var noteOpen by noteOpenBinding
    CliBottomSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.cli_updates_sources_title),
        icon = R.drawable.lin_settings,
        closeAction = CliSheetCloseAction(label = stringResource(R.string.cli_common_no_cancel)),
        footerAction = updateSourceFooter(
            onApply,
            checkUpdatesBinding,
            autoUpdateBinding,
            databaseBinding,
            releasesBinding,
            tokenBinding
        ),
        trailing = if (com.foxhole.guard.ui.cli.LocalHideHints.current) {
            null
        } else {
            (
                {
                    CliRowInfoGlyph(
                        onTap = { noteOpen = true },
                        iconSize = cliModalHeaderIconSizeFor(CliSheetHeaderIconRole.DEFAULT),
                    )
                }
                )
        },
    ) {
        CliToggleRow(
            label = stringResource(R.string.cli_updates_check),
            icon = R.drawable.lin_update,
            checked = checkUpdates,
            onToggle = { checkUpdates = it },
        )
        CliRowDivider()
        CliToggleRow(
            label = stringResource(R.string.cli_updates_auto),
            icon = R.drawable.lin_restart,
            checked = checkUpdates && autoUpdate,
            enabled = checkUpdates,
            onToggle = { autoUpdate = it },
        )
        CliRowDivider()
        CliUpdateChannelRow(
            label = stringResource(R.string.cli_foxdb_title),
            value = databaseRow.value,
            official = databaseRow.official,
            officialLabel = officialLabel,
            editing = databaseOpen,
            onToggleEdit = { databaseOpen = !databaseOpen },
        )
        if (databaseOpen) {
            CliInputRow(
                prompt = "repo",
                value = database,
                onValueChange = { database = it },
                autoFocus = true,
                trailingContent = {
                    UpdateSourceIconButton(
                        R.drawable.lin_restart,
                        stringResource(R.string.cli_updates_sources_reset)
                    ) { database = "" }
                },
            )
        }
        if (appChannelEditable) {
            CliRowDivider()
            CliUpdateChannelRow(
                label = stringResource(R.string.cli_updates_app),
                value = releasesRow.value,
                official = releasesRow.official,
                officialLabel = officialLabel,
                editing = releasesOpen,
                onToggleEdit = { releasesOpen = !releasesOpen },
            )
            if (releasesOpen) {
                CliInputRow(
                    prompt = "repo",
                    value = releases,
                    onValueChange = { releases = it },
                    autoFocus = true,
                    trailingContent = {
                        UpdateSourceIconButton(
                            R.drawable.lin_restart,
                            stringResource(R.string.cli_updates_sources_reset)
                        ) {
                            releases = ""
                            token = ""
                        }
                    },
                )
                CliInputRow(
                    prompt = "token",
                    value = token,
                    onValueChange = { token = it },
                    password = true,
                )
            }
        }
    }
}

private fun updateSourceFooter(
    onApply: (UpdateSourceSettings, Boolean, Boolean) -> Unit,
    checkUpdatesBinding: MutableState<Boolean>,
    autoUpdateBinding: MutableState<Boolean>,
    databaseBinding: MutableState<String>,
    releasesBinding: MutableState<String>,
    tokenBinding: MutableState<String>,
): CliSheetFooterAction {
    val checkUpdates by checkUpdatesBinding
    val autoUpdate by autoUpdateBinding
    val database by databaseBinding
    val releases by releasesBinding
    val token by tokenBinding
    return CliSheetFooterAction.Trailing {
        val dismissAfter = LocalCliBottomSheetDismissAfter.current
        CliButton(
            label = stringResource(R.string.cli_prof_config_save_action),
            modifier = Modifier.weight(1f),
            onClick = {
                dismissAfter {
                    onApply(
                        UpdateSourceSettings(
                            databaseBaseUrl = database,
                            appReleasesUrl = releases,
                            appReleasesToken = token,
                        ),
                        checkUpdates,
                        autoUpdate,
                    )
                }
            },
        )
    }
}
