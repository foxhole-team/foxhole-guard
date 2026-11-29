package com.foxhole.guard.router.ui

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.round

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
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor
        ?: Settings.Global.getFloat(LocalContext.current.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    val phase = if (scale.isFinite() && scale > 0f) {
        rememberInfiniteTransition(label = "router-loading").animateFloat(
            0f,
            16f,
            infiniteRepeatable(tween(1000, easing = LinearEasing)),
            label = "router-pixel-phase"
        )
    } else {
        null
    }

    Canvas(
        modifier.size(24.dp).progressSemantics().then(
            if (label != null) Modifier.semantics { contentDescription = label } else Modifier
        )
    ) {
        val side = size.minDimension
        val cell = side / 7f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val frame = phase?.value ?: 0f
        routerPixelCells.forEachIndexed { i, position ->
            val alpha = routerPixelAlpha(i, frame)
            if (alpha > 0f) {
                val x = round(left + position.x * cell)
                val y = round(top + position.y * cell)
                val width = round(left + (position.x + 1) * cell) - x
                val height = round(top + (position.y + 1) * cell) - y
                drawRect(color, Offset(x, y), Size(width, height), alpha)
            }
        }
    }
}
