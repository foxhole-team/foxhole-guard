package com.foxhole.guard.ui.motion

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.foxhole.guard.ui.cli.CliRadius

internal val LocalSoftHeader = staticCompositionLocalOf { false }

@Composable
internal fun SheetHeaderActions(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSoftHeader provides true, content = content)
}

@Composable
internal fun SheetIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!LocalSoftHeader.current) {
        IconButton(onClick, modifier, enabled, shape = CliRadius.shape, content = content)
        return
    }
    val inset = com.foxhole.guard.ui.cli.components.CliHeaderEdgeOffset
    val palette = com.foxhole.guard.ui.cli.LocalCliColors.current
    val face = softButtonTone(palette.panelAlt, palette.fg)
    val ink = if (enabled) palette.fg else palette.dim
    SoftActionSurface(
        onClick,
        face,
        ink,
        modifier.size(48.dp),
        enabled,
        CliRadius.shape,
        inset = PaddingValues(start = inset * 2, end = 0.dp, top = inset, bottom = inset)
    ) { Box(contentAlignment = Alignment.Center) { content() } }
}
