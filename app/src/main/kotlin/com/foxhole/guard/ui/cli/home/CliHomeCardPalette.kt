package com.foxhole.guard.ui.cli.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.foxhole.core.model.ThemeMode
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliMonochrome
import com.foxhole.guard.ui.cli.cliMonochromeColors
import com.foxhole.guard.ui.cli.components.LocalCliMonochromeFlags
import com.foxhole.guard.ui.cli.palette.guardUseLegacyOled

@Composable
internal fun CliHomeCardPalette(mode: ThemeMode, card: Boolean = true, content: @Composable () -> Unit) {
    val night = guardUseLegacyOled(mode)
    CompositionLocalProvider(
        LocalCliColors provides if (night) nightHomeColors else LocalCliColors.current,
        LocalCliMonochromeFlags provides (!night && card && LocalCliMonochrome.current),
        LocalCliMonochrome provides (night || LocalCliMonochrome.current),
        content = content,
    )
}

private val nightHomeColors = cliMonochromeColors(light = false)
