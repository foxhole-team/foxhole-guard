package com.foxhole.guard.ui.cli.fox

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun CliFoxHero(
    modifier: Modifier = Modifier,
    size: Dp = 112.dp,
) {
    Image(
        painter = com.foxhole.guard.ui.launcher.foxCoatPainter(),
        contentDescription = null,
        modifier = modifier.size(size),
    )
}
