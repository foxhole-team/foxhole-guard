package com.foxhole.guard.router.scene

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.roundToInt

private const val WAVE_PERIOD_MS = 3100f
private const val PHASE_COUNT = 3
private const val HALF_CELL = .04f
private const val HALF_DEPTH = .032f

// The source model uses nineteen touching .08 × .08 × .064 voxels for one wave.
private val contour = waveContour(
    listOf(
        3 to -5, 4 to -5, 4 to -4, 5 to -4, 5 to -3, 6 to -3, 6 to -2,
        7 to -2, 7 to -1, 7 to 0, 7 to 1, 7 to 2, 6 to 2, 6 to 3, 5 to 3,
        5 to 4, 4 to 4, 4 to 5, 3 to 5,
    )
)

private fun waveContour(cells: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
    val edges = mutableSetOf<Pair<Pair<Int, Int>, Pair<Int, Int>>>()
    for ((col, row) in cells) {
        val x = col * 2
        val y = row * 2
        val corners = listOf((x - 1) to (y - 1), (x + 1) to (y - 1), (x + 1) to (y + 1), (x - 1) to (y + 1))
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            if (!edges.remove(b to a)) edges.add(a to b)
        }
    }
    val next = edges.toMap()
    val start = next.keys.first()
    val points = mutableListOf(start)
    var cursor = next.getValue(start)
    while (cursor != start) {
        points.add(cursor)
        cursor = next.getValue(cursor)
    }
    return points
}

internal fun antennaTip(full: ModelPoint, extension: Float): ModelPoint =
    full.copy(y = antennaSection(2, extension).at(full.y))

private fun smooth(from: Float, to: Float, value: Float): Float {
    val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal data class RadioWaveFrame(val scale: Float, val alpha: Float)

internal fun radioWaveFrame(timeMs: Float, index: Int, progress: Float, light: Boolean): RadioWaveFrame {
    val phase = ((timeMs % WAVE_PERIOD_MS) / WAVE_PERIOD_MS + index.toFloat() / PHASE_COUNT) % 1f
    val gate = smooth(.975f, 1f, progress)
    val fade = (1f - smooth(.68f, 1f, phase)) * smooth(0f, .08f, phase)
    return RadioWaveFrame(.25f + phase * 1.25f, gate * fade * if (light) .90f else .85f)
}

private fun waveColor(colors: RouterSurfaceColors): Int {
    val theme = colors.data.theme
    val bright = theme.optString("accentBright")
    val accent = when {
        colors.data.mono -> colors.fg
        bright.isNotEmpty() -> Color.parseColor(bright)
        theme.optBoolean("original") -> 0xfff07a14.toInt()
        else -> colors.accent
    }
    if (Color.luminance(accent) >= .27f) return accent
    fun lift(channel: Int) = (channel * .40f + 255f * .60f).roundToInt()
    return Color.rgb(lift(Color.red(accent)), lift(Color.green(accent)), lift(Color.blue(accent)))
}

internal fun drawRadioField(
    canvas: Canvas,
    view: RouterProjection,
    model: NativeRouterModel,
    colors: RouterSurfaceColors,
    paint: Paint,
    timeMs: Float
) {
    val state = colors.data
    if (!state.online || view.pose.extension <= .975f) return
    val light = state.theme.opt("light") as? Boolean ?: (Color.luminance(colors.panel) > Color.luminance(colors.fg))
    val phaseTime = if (state.root.optBoolean("reduce")) 0f else timeMs
    val ink = waveColor(colors)
    val path = Path()
    val coordinates = FloatArray(contour.size * 4)
    paint.style = Paint.Style.FILL
    paint.color = ink
    for (radio in 0..1) {
        val full = model.anchors["radio$radio"]
        if (full == null || !state.radioActive(radio)) continue
        val tip = antennaTip(full, view.pose.extension)
        val side = if (radio == 0) -1f else 1f
        for (index in 0 until PHASE_COUNT) {
            val frame = radioWaveFrame(phaseTime, index, view.pose.extension, light)
            if (frame.alpha <= 0f) continue
            wavePath(view, tip, side, frame.scale, coordinates, path)
            paint.alpha = (frame.alpha * 255f).roundToInt()
            canvas.drawPath(path, paint)
        }
    }
    paint.alpha = 255
}

private fun wavePath(view: RouterProjection, tip: ModelPoint, side: Float, scale: Float, vertices: FloatArray, path: Path) {
    val n = contour.size
    val front = if (view.cy >= 0f) 1f else -1f
    for ((i, cell) in contour.withIndex()) {
        val x = tip.x + side * cell.first * HALF_CELL * scale
        val y = tip.y + cell.second * HALF_CELL * scale
        for (plane in 0..1) {
            val dz = if (plane == 0) front else -front
            val p = view.project(ModelPoint(x, y, tip.z + dz * HALF_DEPTH * scale))
            val j = 2 * (i + plane * n)
            vertices[j] = p.x
            vertices[j + 1] = p.y
        }
    }
    path.rewind()
    val clockwise = side * front < 0f
    val face = if (clockwise) contour.indices else contour.indices.reversed()
    for ((i, index) in face.withIndex()) {
        val j = 2 * index
        if (i == 0) path.moveTo(vertices[j], vertices[j + 1]) else path.lineTo(vertices[j], vertices[j + 1])
    }
    path.close()
    for (i in contour.indices) {
        val j = (i + 1) % n
        // Extrude only the visible outline. Shared cell edges do not introduce seams or extra opacity.
        val a = 2 * i
        val b = 2 * j
        val k = 2 * n
        val cross = (vertices[b] - vertices[a]) * (vertices[b + k + 1] - vertices[a + 1]) -
            (vertices[b + 1] - vertices[a + 1]) * (vertices[b + k] - vertices[a])
        val visible = if (clockwise) cross < 0f else cross > 0f
        if (visible) appendSide(path, vertices, a, b, k, cross)
    }
}

private fun appendSide(path: Path, v: FloatArray, a: Int, b: Int, k: Int, cross: Float) {
    val first = if (cross > 0f)a else b
    val second = if (cross > 0f)b else a
    path.moveTo(v[first], v[first + 1])
    path.lineTo(v[second], v[second + 1])
    path.lineTo(v[second + k], v[second + k + 1])
    path.lineTo(v[first + k], v[first + k + 1])
    path.close()
}
