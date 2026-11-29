package com.foxhole.guard.ui.cli.onboarding

import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.InterfaceMode
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.components.CliBottomSheet
import com.foxhole.guard.ui.cli.components.CliIconTextItem
import com.foxhole.guard.ui.cli.components.CliIconTextItems
import com.foxhole.guard.ui.cli.components.CliPanel
import com.foxhole.guard.ui.cli.components.CliRowDivider
import com.foxhole.guard.ui.cli.components.CliSheetCloseAction
import com.foxhole.guard.ui.cli.settings.CliHideHintsSettingsRow
import com.foxhole.guard.ui.cli.settings.CliInterfaceModeRow
import com.foxhole.guard.ui.onHideHintsChanged
import com.foxhole.guard.ui.onInterfaceModeSelected

@Composable
internal fun CliUpdateNoticeSheet(viewModel: HomeViewModel) {
    val settings by viewModel.container.settingsRepository.settings.collectAsStateWithLifecycle()
    val visible by viewModel.alphaNoticeVisible.collectAsStateWithLifecycle()
    val readOnly by viewModel.updateNoticeState.readOnlyVisible.collectAsStateWithLifecycle()
    val retryGeneration by viewModel.updateNoticeState.retryGeneration.collectAsStateWithLifecycle()
    if ((!visible && !readOnly) || !settings.ui.onboardingCompleted) return
    CliUpdateNoticeSheetContent(
        monochromeEnabled = settings.ui.monochromeEnabled,
        retryGeneration = retryGeneration,
        showInterfaceModeChoice = visible,
        hideHints = settings.ui.hideHints,
        onHideHintsChanged = viewModel::onHideHintsChanged,
        interfaceMode = settings.ui.interfaceMode,
        onInterfaceModeChanged = viewModel::onInterfaceModeSelected,
        onDismiss = {
            if (visible) viewModel.dismissAlphaNotice(it) else viewModel.updateNoticeState.closeReadOnly()
        },
    )
}

@Composable
internal fun CliUpdateNoticeSheetContent(
    monochromeEnabled: Boolean = false,
    retryGeneration: Int = 0,
    showMonochromeChoice: Boolean = true,
    interfaceMode: InterfaceMode = InterfaceMode.USER,
    showInterfaceModeChoice: Boolean = showMonochromeChoice,
    onInterfaceModeChanged: (InterfaceMode) -> Unit = {},
    hideHints: Boolean,
    onHideHintsChanged: (Boolean) -> Unit,
    onDismiss: (Boolean) -> Unit,
) {
    val summaries = releaseNoteKeys(Build.VERSION.SDK_INT).map { stringResource(it) }
    val body = summaries.joinToString("\n")
    val items = remember(body) { updateNoticeItems(body) }
    key(retryGeneration) {
        CliBottomSheet(
            onDismiss = { onDismiss(monochromeEnabled) },
            title = stringResource(R.string.cli_release_notes_title),
            icon = R.drawable.lin_update,
            closeAction = CliSheetCloseAction(visible = false),
        ) {
            CliPanel(modifier = Modifier.fillMaxWidth()) { CliIconTextItems(items = items, framed = false) }
            Spacer(modifier = Modifier.height(CliSpacing.md))
            CliPanel(modifier = Modifier.fillMaxWidth()) {
                if (showInterfaceModeChoice) {
                    CliInterfaceModeRow(interfaceMode, onInterfaceModeChanged, showInfo = false)
                    CliRowDivider()
                }
                CliHideHintsSettingsRow(hideHints, onHideHintsChanged)
            }
            Spacer(modifier = Modifier.height(CliSpacing.sm))
        }
    }
}

@Suppress("UNUSED_PARAMETER")
internal fun releaseNoteKeys(
    apiLevel: Int,
    channel: String = com.foxhole.guard.BuildConfig.UPDATE_CHANNEL
): List<Int> = listOf(
    R.string.cli_release_notes_performance_108,
    R.string.cli_release_notes_home_screen_108,
    R.string.cli_release_notes_night_widgets_108,
    R.string.cli_release_notes_hide_hints_108,
    R.string.cli_release_notes_router_management_108,
    R.string.cli_release_notes_router_wifi_management,
    R.string.cli_release_notes_interface_108,
    R.string.cli_release_notes_widget_design_108,
    R.string.cli_release_notes_compact_widget_108,
)

internal fun updateNoticeItems(body: String): List<CliIconTextItem> =
    body.lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .mapIndexed { index, text ->
            CliIconTextItem(
                text = text,
                icon = UPDATE_NOTICE_ICONS.getOrElse(index) { R.drawable.lin_info },
            )
        }
        .toList()

private val UPDATE_NOTICE_ICONS = listOf(
    R.drawable.lin_update,
)
