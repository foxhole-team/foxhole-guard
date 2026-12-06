package com.foxhole.guard.ui.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliDynamicColors
import com.foxhole.guard.ui.cli.palette.LocalGuardPalette

internal data class ModalAppearance(val surface: Color, val scrim: Color, val edge: Color, val secondary: Color, val faint: Color)

internal val LocalModalSurface = staticCompositionLocalOf<Color?> { null }

@Composable
internal fun modalAppearance(): ModalAppearance {
    val colors = LocalCliColors.current
    val system = LocalCliDynamicColors.current
    val custom = LocalGuardPalette.current != null || system
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val parent = LocalModalSurface.current
    val nested = parent != null
    return remember(colors, custom, system, scheme, nested) {
        val surface = if (system) scheme.surface else colors.panel
        val light = colors.bg.luminance() > .5f
        val dim = when {
            nested -> .32f
            light || custom -> .48f
            else -> .64f
        }
        val edge = if (ratio(colors.border, surface) >= 3f) colors.border else colors.fg
        ModalAppearance(
            surface,
            (if (system) scheme.scrim else Color.Black).copy(alpha = dim),
            edge,
            readableModalInk(colors.dim, colors.fg, surface),
            readableModalInk(colors.faint, colors.fg, surface)
        )
    }
}

private fun ratio(a: Color, b: Color): Float {
    val x = a.luminance() + .05f
    val y = b.luminance() + .05f
    return maxOf(x, y) / minOf(x, y)
}

private fun tint(base: Color, target: Color, step: Int): Color =
    target.copy(alpha = step / 32f).compositeOver(base)

internal fun readableModalInk(ink: Color, foreground: Color, surface: Color): Color =
    (0..32).asSequence().map { tint(ink, foreground, it) }.firstOrNull { ratio(it, surface) >= 4.5f } ?: foreground

@Composable
internal fun ModalStatusBarIcons(scrim: Color) {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
    val backdrop = LocalModalSurface.current ?: LocalCliColors.current.bg
    val dimmed = scrim.compositeOver(backdrop)
    val darkIcons = ratio(Color.Black, dimmed) > ratio(Color.White, dimmed)
    DisposableEffect(window, darkIcons) {
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val previous = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = darkIcons
        onDispose { if (previous != null) controller.isAppearanceLightStatusBars = previous }
    }
}

@Composable
internal fun ModalWindowDim(scrim: Color) {
    ModalStatusBarIcons(scrim)
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window, scrim) {
        val prior = window?.attributes?.dimAmount
        window?.setDimAmount(scrim.alpha)
        onDispose { if (prior != null) window?.setDimAmount(prior) }
    }
}
