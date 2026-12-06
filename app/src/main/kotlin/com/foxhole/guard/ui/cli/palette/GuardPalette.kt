package com.foxhole.guard.ui.cli.palette

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.foxhole.guard.ui.cli.CliColors

/** Stable UI-only identifiers. Never serialize enum ordinals or change core UiSettings. */
internal const val EXISTING_FOXHOLE_PALETTE = "foxhole.existing"
internal const val DEFAULT_PALETTE_ACCENT = "default"
internal val GUARD_PALETTE_ACCENT_IDS = listOf("default", "mint", "coral", "gold", "blue")

@Immutable
internal data class GuardPaletteSelection(
    val paletteId: String = EXISTING_FOXHOLE_PALETTE,
    val accentOverrides: Map<String, String> = emptyMap(),
    val outlineMode: Boolean = false,
) {
    // Unknown raw IDs remain in storage; rendering falls back without rewriting them.
    val palette: GuardPalette? get() = GuardPaletteCatalog.find(paletteId)
    fun accentIdFor(id: String): String = accentOverrides[id] ?: DEFAULT_PALETTE_ACCENT
}

@Immutable
internal data class GuardPaletteAccent(
    val source: Color,
    val accent: Color,
    val onAccent: Color,
)

@Immutable
internal data class GuardPalette(
    val id: String,
    val label: String,
    val light: Boolean,
    val colors: CliColors,
    val accents: Map<String, GuardPaletteAccent>,
) {
    fun accentFor(rawId: String): GuardPaletteAccent =
        accents[rawId] ?: accents.getValue(DEFAULT_PALETTE_ACCENT)

    fun colorsFor(rawAccentId: String): CliColors {
        val choice = accentFor(rawAccentId)
        // These are action/focus roles only. Status, channel and map never follow an override.
        // Reuse the vetted value for the variants instead of darkening readable light accents.
        return colors.copy(
            accent = choice.accent,
            accentBright = choice.accent,
            accentDim = choice.accent,
            onAccent = choice.onAccent,
            borderBright = choice.accent,
        )
    }
}

internal val LocalGuardPalette = staticCompositionLocalOf<GuardPalette?> { null }
