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
import com.foxhole.core.model.appearanceUiState
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.components.CliBottomSheet
import com.foxhole.guard.ui.cli.components.CliIconTextItem
import com.foxhole.guard.ui.cli.components.CliIconTextItems
import com.foxhole.guard.ui.cli.components.CliPanel
import com.foxhole.guard.ui.cli.components.CliRowDivider
import com.foxhole.guard.ui.cli.components.CliSheetCloseAction
import com.foxhole.guard.ui.cli.settings.CliInterfaceModeRow
import com.foxhole.guard.ui.onInterfaceModeSelected
import com.foxhole.guard.ui.onThemeSelected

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
        interfaceMode = settings.ui.interfaceMode,
        onInterfaceModeChanged = viewModel::onInterfaceModeSelected,
        paletteControls = {
            com.foxhole.guard.ui.cli.palette.GuardPaletteRow(
                settings.ui.appearanceUiState(),
                viewModel::onThemeSelected
            )
            CliRowDivider()
            if (com.foxhole.guard.ui.cli.palette.LocalGuardPalette.current == null) {
                com.foxhole.guard.ui.cli.settings.CliAccentColorRow(viewModel, settings)
            } else {
                com.foxhole.guard.ui.cli.palette.GuardPaletteAccentRow()
            }
        },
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
    paletteControls: (@Composable () -> Unit)? = null,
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
            CliPanel(modifier = Modifier.fillMaxWidth()) {
                CliIconTextItems(items = items, framed = false)
            }
            if (paletteControls != null || showInterfaceModeChoice) {
                Spacer(modifier = Modifier.height(CliSpacing.md))
                CliPanel(modifier = Modifier.fillMaxWidth()) {
                    paletteControls?.invoke()
                    if (showInterfaceModeChoice) {
                        if (paletteControls != null) CliRowDivider()
                        CliInterfaceModeRow(interfaceMode, onInterfaceModeChanged, showInfo = false)
                    }
                }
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
    R.string.release_110_palette,
    R.string.release_110_nav,
    R.string.release_110_tiles,
    R.string.release_110_appearance,
    R.string.release_110_home,
    R.string.release_110_router,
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
    R.drawable.lin_star,
    R.drawable.lin_router,
    R.drawable.lin_power,
    R.drawable.lin_terminal,
    R.drawable.lin_home,
    R.drawable.lin_router,
)
