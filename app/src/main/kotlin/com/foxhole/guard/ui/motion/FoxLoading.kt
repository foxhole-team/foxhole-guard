package com.foxhole.guard.ui.motion

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

@Composable
private fun phase(): State<Float>? {
    if (Settings.Global.getFloat(LocalContext.current.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return null
    return rememberInfiniteTransition(label = "progress").animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(1000, easing = LinearEasing)),
        label = "phase",
    )
}

@Composable
internal fun FoxLoadingMark(color: Color, modifier: Modifier = Modifier, mark: LoadingMark = LoadingMark.ORBIT) {
    val animation = phase()
    Canvas(modifier.size(20.dp).progressSemantics()) {
        val side = size.minDimension
        val origin = Offset(center.x - side * .5f, center.y - side * .5f)
        val p = animation?.value ?: .25f
        when (mark) {
            LoadingMark.ORBIT -> {
                val steps = 12
                for (i in 0 until steps) {
                    val angle = Math.PI * 2 * i / steps - Math.PI * .5
                    val behind = ((p * steps - i + steps) % steps) / steps
                    val offset = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (side * .38f)
                    drawCircle(color, side * .072f, center + offset, alpha = .16f + .84f * (1f - behind))
                }
            }
            LoadingMark.APPLY -> {
                for (i in 0 until 4) {
                    val pos = Offset(if (i in 1..2) .55f else .1f, if (i >= 2) .55f else .1f)
                    drawRect(
                        color,
                        origin + pos * side,
                        Size(side * .35f, side * .35f),
                        alpha = if (i == (p * 4).toInt() % 4) 1f else .34f
                    )
                }
            }
            LoadingMark.SCAN -> {
                drawRect(
                    color.copy(alpha = .38f),
                    origin + Offset(side * .08f, side * .08f),
                    Size(side * .84f, side * .84f),
                    style = Stroke(width = side * .065f)
                )
                val y = (.17f + .66f * p) * side
                drawLine(
                    color,
                    origin + Offset(side * .15f, y),
                    origin + Offset(side * .85f, y),
                    strokeWidth = side * .09f
                )
                drawRect(color, origin + Offset(side * .28f, side * .38f), Size(side * .16f, side * .16f), alpha = .6f)
            }
        }
    }
}

@Composable
internal fun FoxProgressTrack(fraction: Float?, color: Color, modifier: Modifier = Modifier) {
    val animation = if (fraction == null) phase() else null
    val progress = fraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val semantics = if (progress == null) Modifier.progressSemantics() else Modifier.progressSemantics(progress)
    Canvas(modifier.fillMaxWidth().height(7.dp).then(semantics)) {
        val count = 24
        val step = size.width / count
        val position = (animation?.value ?: .25f) * count
        for (i in 0 until count) {
            val width = (step - 1.dp.toPx()).coerceAtLeast(0f)
            val left = Offset(step * i, 0f)
            drawRect(color.copy(alpha = .2f), left, Size(width, size.height))
            val amount = progress?.let { (it * count - i).coerceIn(0f, 1f) }
                ?: (1f - kotlin.math.abs(position - i) / 4f).coerceIn(0f, 1f)
            if (amount > 0f) {
                drawRect(
                    color,
                    left,
                    Size(width * if (progress == null) 1f else amount, size.height),
                    alpha = if (progress == null) amount else 1f
                )
            }
        }
    }
}
