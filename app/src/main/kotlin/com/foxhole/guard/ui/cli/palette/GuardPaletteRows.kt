package com.foxhole.guard.ui.cli.palette

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.AppearanceUiState
import com.foxhole.core.model.ThemeMode
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.cliColorsFor
import com.foxhole.guard.ui.cli.cliColorsFromDynamicScheme
import com.foxhole.guard.ui.cli.components.CliDropdownOption
import com.foxhole.guard.ui.cli.components.CliDropdownRow
import kotlinx.coroutines.launch

private const val SYSTEM_CHOICE = "system"

@Composable
internal fun GuardViewStyleRow() {
    val context = LocalContext.current
    val store = remember(context.applicationContext) { GuardPaletteStore.get(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val outline = com.foxhole.guard.ui.cli.LocalCliOutlineMode.current
    val gui = stringResource(R.string.guard_view_gui)
    val cli = stringResource(R.string.guard_view_cli)
    val error = stringResource(R.string.cli_palette_save_error)
    CliDropdownRow(
        label = stringResource(R.string.guard_view_style),
        value = if (outline) cli else gui,
        options = listOf(
            CliDropdownOption("gui", gui, icon = R.drawable.lin_apps),
            CliDropdownOption("cli", cli, icon = R.drawable.lin_terminal),
        ),
        showSelectedOptionIcon = true,
        selectedId = if (outline) "cli" else "gui",
        icon = R.drawable.lin_terminal,
        onSelect = { id ->
            scope.launch {
                if (!store.selectOutlineMode(id == "cli")) Toast.makeText(context, error, Toast.LENGTH_LONG).show()
            }
        },
    )
}

@Composable
internal fun GuardPaletteRow(appearance: AppearanceUiState, onMode: (ThemeMode) -> Unit) {
    val context = LocalContext.current
    val store = remember(context.applicationContext) { GuardPaletteStore.get(context.applicationContext) }
    val selection by store.selection.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val saveError = stringResource(R.string.cli_palette_save_error)
    val legacy = selection.paletteId == EXISTING_FOXHOLE_PALETTE
    val system = legacy && appearance.themeMode == ThemeMode.SYSTEM
    val fixed = appearance.themeMode.takeUnless { it == ThemeMode.SYSTEM }
        ?: if (isSystemInDarkTheme()) ThemeMode.DARK else ThemeMode.LIGHT
    val systemChoice = CliDropdownOption(
        SYSTEM_CHOICE,
        stringResource(R.string.cli_cfg_appearance_system),
        preview = originalSwatches(ThemeMode.SYSTEM, appearance)
    )
    val originalChoice = CliDropdownOption(
        EXISTING_FOXHOLE_PALETTE,
        stringResource(R.string.cli_palette_existing),
        preview = originalSwatches(fixed, appearance)
    )
    val choices = listOf(systemChoice, originalChoice) + GuardPaletteCatalog.all.map { item ->
        CliDropdownOption(
            item.id, item.label,
            preview = with(item.colors) {
                listOf(bg, panelAlt, dim, fg, item.accentFor(selection.accentIdFor(item.id)).accent)
            }
        )
    }
    val selected = if (system) SYSTEM_CHOICE else selection.paletteId
    val selectedChoice = choices.firstOrNull { it.id == selected }
    CliDropdownRow(
        label = stringResource(R.string.cli_palette_label),
        icon = R.drawable.lin_star,
        showSelectedOptionIcon = true,
        value = selectedChoice?.label ?: originalChoice.label,
        options = choices,
        selectedId = selectedChoice?.id,
        note = if (selectedChoice == null) stringResource(R.string.cli_palette_unavailable) else null,
        onSelect = { id ->
            scope.launch {
                val mode = mapOf(SYSTEM_CHOICE to ThemeMode.SYSTEM, EXISTING_FOXHOLE_PALETTE to fixed)[id]
                val target = if (mode != null) EXISTING_FOXHOLE_PALETTE else id
                if (store.selectPalette(target)) {
                    mode?.let(onMode)
                } else {
                    Toast.makeText(context, saveError, Toast.LENGTH_LONG).show()
                }
            }
        },
    )
    if (legacy && !system) {
        com.foxhole.guard.ui.cli.components.CliRowDivider()
        GuardOriginalModeRow(appearance, fixed, onMode)
    }
}

@Composable
private fun GuardOriginalModeRow(appearance: AppearanceUiState, fixed: ThemeMode, onMode: (ThemeMode) -> Unit) {
    val modes = listOf(
        ThemeMode.DARK to R.string.cli_cfg_appearance_dark,
        ThemeMode.OLED to R.string.cli_cfg_appearance_oled,
        ThemeMode.LIGHT to R.string.cli_cfg_appearance_light
    )
    val options = modes.map { (mode, label) ->
        CliDropdownOption(
            mode.name,
            stringResource(label),
            preview = originalSwatches(mode, appearance)
        )
    }
    CliDropdownRow(
        label = stringResource(R.string.cli_palette_legacy_mode),
        icon = R.drawable.lin_star,
        showSelectedOptionIcon = true,
        value = options.first { it.id == fixed.name }.label,
        options = options,
        selectedId = fixed.name,
        onSelect = { onMode(ThemeMode.valueOf(it)) },
    )
}

@Composable
private fun originalSwatches(mode: ThemeMode, appearance: AppearanceUiState): List<androidx.compose.ui.graphics.Color> {
    val dark = isSystemInDarkTheme()
    val fixed = if (mode == ThemeMode.SYSTEM) { if (dark) ThemeMode.DARK else ThemeMode.LIGHT } else mode
    if (mode == ThemeMode.SYSTEM && Build.VERSION.SDK_INT < 31) return emptyList()
    val colors = if (mode == ThemeMode.SYSTEM && Build.VERSION.SDK_INT >= 31) {
        val context = LocalContext.current
        cliColorsFromDynamicScheme(
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
            !dark
        )
    } else {
        cliColorsFor(fixed, appearance.accentColor)
    }
    return listOf(colors.bg, colors.panelAlt, colors.dim, colors.fg, colors.accent)
}

@Composable
internal fun GuardPaletteAccentRow() {
    val context = LocalContext.current
    val store = remember(context.applicationContext) { GuardPaletteStore.get(context.applicationContext) }
    val selection by store.selection.collectAsStateWithLifecycle()
    val palette = selection.palette ?: return
    val scope = rememberCoroutineScope()
    val rawId = selection.accentIdFor(palette.id)
    val effectiveId = rawId.takeIf { it in GUARD_PALETTE_ACCENT_IDS } ?: DEFAULT_PALETTE_ACCENT
    val labels = mapOf(
        "default" to stringResource(R.string.cli_palette_accent_default),
        "mint" to stringResource(R.string.cli_palette_accent_mint),
        "coral" to stringResource(R.string.cli_palette_accent_coral),
        "gold" to stringResource(R.string.cli_palette_accent_gold),
        "blue" to stringResource(R.string.cli_palette_accent_blue),
    )
    val saveError = stringResource(R.string.cli_palette_save_error)
    CliDropdownRow(
        label = stringResource(R.string.cli_cfg_accent),
        icon = R.drawable.lin_star,
        showSelectedOptionIcon = true,
        value = labels.getValue(effectiveId),
        options = GUARD_PALETTE_ACCENT_IDS.map { id ->
            CliDropdownOption(
                id,
                labels.getValue(id),
                preview = listOf(palette.accentFor(id).accent)
            )
        },
        selectedId = effectiveId,
        onSelect = { id ->
            scope.launch {
                if (!store.selectAccent(palette.id, id)) {
                    Toast.makeText(context, saveError, Toast.LENGTH_LONG).show()
                }
            }
        },
    )
}
