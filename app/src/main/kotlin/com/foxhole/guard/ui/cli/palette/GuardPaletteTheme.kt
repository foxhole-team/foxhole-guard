package com.foxhole.guard.ui.cli.palette

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.foxhole.core.model.AccentColor
import com.foxhole.core.model.PanelAppearance
import com.foxhole.core.model.ThemeMode
import com.foxhole.guard.ui.cli.CliColors
import com.foxhole.guard.ui.cli.CliTheme
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliDynamicColors
import com.foxhole.guard.ui.cli.LocalCliMonochrome
import com.foxhole.guard.ui.cli.LocalCliNight
import com.foxhole.guard.ui.cli.LocalCliOutlineOnly
import com.foxhole.guard.ui.cli.LocalCliPanelAppearance
import com.foxhole.guard.ui.motion.outlineSurfaces

/** Color-only wrapper: original fonts, shapes, layout and motion remain owned by CliTheme/UI. */
@Composable
internal fun GuardPaletteTheme(
    selection: GuardPaletteSelection,
    themeMode: ThemeMode = ThemeMode.DARK,
    accentColor: AccentColor = AccentColor.AUTO,
    pixelArtEnabled: Boolean = true,
    hideHints: Boolean = true,
    content: @Composable () -> Unit,
) {
    // Always use one composition path; selecting a palette must not recreate screen state.
    CliTheme(
        themeMode = themeMode,
        accentColor = accentColor,
        pixelArtEnabled = pixelArtEnabled,
        hideHints = hideHints,
        outlineMode = selection.outlineMode,
    ) {
        val palette = selection.palette
        val accentId = selection.accentIdFor(selection.paletteId)
        val paletteColors = remember(palette, accentId) { palette?.colorsFor(accentId) }
        val paletteScheme = remember(palette, paletteColors) {
            if (palette != null && paletteColors != null) {
                guardPaletteScheme(palette.light, paletteColors)
            } else {
                null
            }
        }
        val panelAppearance = when {
            palette == null -> LocalCliPanelAppearance.current
            palette.light -> PanelAppearance.LIGHT
            else -> PanelAppearance.STANDARD
        }
        CompositionLocalProvider(
            LocalGuardPalette provides palette,
            LocalCliOutlineOnly provides (selection.outlineMode && (palette != null || themeMode != ThemeMode.SYSTEM)),
            LocalCliColors provides (paletteColors ?: LocalCliColors.current),
            LocalCliMonochrome provides (if (palette == null) LocalCliMonochrome.current else false),
            LocalCliNight provides (if (palette == null) LocalCliNight.current else false),
            LocalCliPanelAppearance provides panelAppearance,
            LocalCliDynamicColors provides (if (palette == null) LocalCliDynamicColors.current else false),
        ) {
            MaterialTheme(
                colorScheme = paletteScheme?.outlineSurfaces(selection.outlineMode, LocalCliColors.current.bg) ?: MaterialTheme.colorScheme,
                typography = MaterialTheme.typography,
                shapes = MaterialTheme.shapes,
            ) {
                com.foxhole.guard.ui.launcher.FoxCoatTheme(
                    selection.paletteId,
                    accentId,
                    LocalCliColors.current.accent,
                    LocalCliNight.current,
                    LocalCliPanelAppearance.current == PanelAppearance.LIGHT,
                    content
                )
            }
        }
    }
}

internal fun guardEffectiveThemeMode(
    selection: GuardPaletteSelection,
    resolvedLegacyMode: ThemeMode,
): ThemeMode = selection.palette?.let { if (it.light) ThemeMode.LIGHT else ThemeMode.DARK }
    ?: resolvedLegacyMode

internal fun guardEffectiveMonochrome(
    selection: GuardPaletteSelection,
    legacyMonochrome: Boolean,
): Boolean = selection.palette == null && legacyMonochrome

@Composable
@ReadOnlyComposable
internal fun guardUseLegacyOled(mode: ThemeMode): Boolean =
    LocalGuardPalette.current == null && mode == ThemeMode.OLED

@Composable
@ReadOnlyComposable
internal fun guardUseLegacyDarkBrand(mode: ThemeMode, monochrome: Boolean): Boolean =
    LocalGuardPalette.current == null && !monochrome && mode == ThemeMode.DARK

private fun onSolid(color: Color): Color {
    val luminance = color.luminance()
    return if ((luminance + 0.05f) / 0.05f >= 1.05f / (luminance + 0.05f)) Color.Black else Color.White
}

private fun guardPaletteScheme(light: Boolean, c: CliColors): ColorScheme {
    val base = if (light) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = c.accent, onPrimary = c.onAccent,
        primaryContainer = c.panelAlt, onPrimaryContainer = c.fg,
        inversePrimary = c.onAccent,
        secondary = c.status.information, onSecondary = onSolid(c.status.information),
        secondaryContainer = c.panelAlt, onSecondaryContainer = c.fg,
        tertiary = c.status.data, onTertiary = onSolid(c.status.data),
        tertiaryContainer = c.panelAlt, onTertiaryContainer = c.fg,
        background = c.bg, onBackground = c.fg,
        surface = c.panel, onSurface = c.fg,
        surfaceVariant = c.panelAlt, onSurfaceVariant = c.dim,
        surfaceTint = c.accent,
        inverseSurface = c.fg, inverseOnSurface = c.bg,
        error = c.status.error, onError = onSolid(c.status.error),
        errorContainer = c.panelAlt, onErrorContainer = c.status.error,
        outline = c.border, outlineVariant = c.border, scrim = Color.Black,
        surfaceBright = c.panelAlt, surfaceDim = c.bg,
        surfaceContainerLowest = c.bg, surfaceContainerLow = c.panel,
        surfaceContainer = c.panel, surfaceContainerHigh = c.panelAlt,
        surfaceContainerHighest = c.panelAlt,
    )
}
