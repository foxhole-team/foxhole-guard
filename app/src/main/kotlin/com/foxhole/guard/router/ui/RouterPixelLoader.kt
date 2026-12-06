package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

internal val routerPixelCells = listOf(
    IntOffset(3, 0), IntOffset(4, 0), IntOffset(5, 1), IntOffset(6, 2),
    IntOffset(6, 3), IntOffset(6, 4), IntOffset(5, 5), IntOffset(4, 6),
    IntOffset(3, 6), IntOffset(2, 6), IntOffset(1, 5), IntOffset(0, 4),
    IntOffset(0, 3), IntOffset(0, 2), IntOffset(1, 1), IntOffset(2, 0),
)

// At each sixteenth of a turn only the leading and trailing squares change opacity.
internal fun routerPixelAlpha(index: Int, phase: Float): Float {
    val step = phase.toInt()
    val fraction = phase - step
    return when ((index - step + 16) % 16) {
        0 -> 1f - fraction
        in 1..7 -> 1f
        8 -> fraction
        else -> 0f
    }
}

@Composable
internal fun RouterPixelLoader(modifier: Modifier = Modifier, label: String? = null) {
    val color = LocalGuardRouterColors.current.foreground
    com.foxhole.guard.ui.motion.FoxLoadingMark(
        color,
        modifier.size(24.dp).then(
            if (label != null) Modifier.semantics { contentDescription = label } else Modifier
        )
    )
}
