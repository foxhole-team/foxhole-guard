package com.foxhole.guard.router.scene

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

internal class RouterRates {
    private var sample: JSONObject? = null
    var waitingDown: Boolean = false
        private set
    var waitingUp: Boolean = false
        private set
    var down: Double? = null
        private set
    var up: Double? = null
        private set

    fun update(data: NativeRouterData) {
        if (!data.online) {
            sample = null
            down = null
            up = null
            waitingDown = false
            waitingUp = false
            return
        }
        val next = data.sample
        val prev = sample
        if (prev != null && prev.opt("time") == next.opt("time")) return
        down = trafficRate("rx", prev, next)
        up = trafficRate("tx", prev, next)
        waitingDown = awaitingInterval(next, "rx", down)
        waitingUp = awaitingInterval(next, "tx", up)
        sample = next
    }

    private fun awaitingInterval(next: JSONObject, key: String, rate: Double?): Boolean =
        rate == null && next.has(key) && next.has("time")

    private fun trafficRate(key: String, prev: JSONObject?, next: JSONObject): Double? {
        if (prev == null || prev.opt("device") != next.opt("device")) return null
        val delta = next.optDouble("time") - prev.optDouble("time")
        val difference = next.optDouble(key) - prev.optDouble(key)
        val uptime = prev.optDouble("uptime") <= next.optDouble("uptime")
        val validCounter = difference.isFinite() && difference >= 0.0
        return if (uptime && delta in 1.0..120000.0 && validCounter) {
            difference * .008 / delta
        } else {
            null
        }
    }
}

internal class RouterDisplay(private val data: NativeRouterData, rates: RouterRates) {
    private val glass = data.lcdGlass
    private val backlight = android.graphics.Color.parseColor(data.theme.getString("accent"))
    private fun glassTone(base: Int, tint: Float): Int =
        androidx.core.graphics.ColorUtils.blendARGB(base, backlight, tint)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = glass.ink }
    private val pixels = RouterLcdPixels()
    private val main = Picture()
    private val clock = Picture()
    private val vpnClock = Picture()
    private val warp = Matrix()
    private val shade = Paint().apply { color = glass.off }
    private val target = FloatArray(8)
    private val largeFace = lcdFace(600, 144)
    private val smallFace = lcdFace(220, 80)

    private fun lcdFace(width: Int, height: Int): Picture = Picture().apply {
        val face = beginRecording(width, height)
        if (glass == RouterLcdGlass.BACKLIT) {
            val panel = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, width * .18f, height.toFloat(),
                    intArrayOf(
                        glassTone(0xff95bac9.toInt(), .28f),
                        glassTone(0xffe0ecef.toInt(), .18f),
                        glassTone(0xffa7ced9.toInt(), .25f),
                    ),
                    null, Shader.TileMode.CLAMP,
                )
            }
            face.drawRect(0f, 0f, width.toFloat(), height.toFloat(), panel)
            val grid = Paint().apply { color = 0x0c24404b }
            for (y in 3 until height step 6) face.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), grid)
        } else {
            face.drawColor(android.graphics.Color.BLACK)
        }
        endRecording()
    }

    init {
        val lcd = main.beginRecording(600, 144)
        pen.color = glass.ink
        lcd.drawPicture(largeFace)
        if (data.online) drawDashboard(lcd, rates)
        main.endRecording()
        val small = clock.beginRecording(220, 80)
        small.drawPicture(smallFace)
        val live = data.online && data.supported && data.sample.has("uptime")
        val size = if (live) 46f else 48f
        val baseline = (if (live) 55f else 40f) + size * .39f
        val smallValue = when {
            live -> routerDuration(data.sample.getLong("uptime")).uppercase(Locale.ROOT)
            data.online && !data.root.optBoolean("sampleReady") -> if (waitingForData()) "LOADING" else "N/A"
            data.online && data.supported -> "N/A"
            else -> "V." + com.foxhole.guard.BuildConfig.VERSION_NAME
        }
        label(small, smallValue, 110f, baseline, size, 204f)
        clock.endRecording()
        val vpnTime = vpnClock.beginRecording(220, 80)
        vpnTime.drawPicture(smallFace)
        label(vpnTime, "VPN", 126f, 27f, 27f, 82f)
        val seconds = (data.sample.opt("vpnUptimeSeconds") as? Number)?.toLong()
        val duration = when {
            data.vpn == false -> "OFF"
            data.vpn != true || seconds == null -> "N/A"
            seconds < 3600 -> "${seconds / 60}M ${seconds % 60}S"
            else -> routerDuration(seconds).uppercase(Locale.ROOT)
        }
        label(vpnTime, duration, 110f, 68f, 40f, 204f)
        vpnClock.endRecording()
    }

    private fun drawDashboard(lcd: Canvas, rates: RouterRates) {
        drawIndicators(lcd)
        drawMeters(lcd, rates)
        drawStats(lcd)
    }

    private fun drawIndicators(lcd: Canvas) {
        fun column(center: Float, name: String, checked: Boolean?) {
            pen.alpha = if (checked == true) 255 else 176
            label(lcd, "$name ${lcdSwitchLabel(checked)}", center, 26f, LCD_STATUS_TEXT_SIZE, 190f)
        }
        column(100f, "GAME MODE", data.gameMode)
        column(300f, "VPN", data.vpn)
        column(500f, "BYPASS", data.exclusions)
        pen.alpha = 255
        lcd.drawLine(6f, 34f, 594f, 34f, pen)
    }

    private fun drawMeters(lcd: Canvas, rates: RouterRates) {
        val ping = when (data.vpn) {
            true -> data.sample.optDouble("pingVpn")
            false -> data.sample.optDouble("pingWan")
            null -> Double.NaN
        }.takeIf { it.isFinite() }
        listOf(rates.down, rates.up, ping).forEachIndexed { index, value ->
            val x = 100f + index * 200f
            val name = when (index) { 0 -> "↓ MBIT/S"
                1 -> "↑ MBIT/S"
                else -> "PING MS" }
            label(lcd, name, x, 58f, 23f, 190f)
            val reading = value?.let { String.format(Locale.ROOT, if (index == 2 && it >= 1.0) "%.0f" else "%.1f", it) }
            val waiting = meterPending(index, rates)
            label(lcd, reading ?: if (waiting) "LOADING" else "N/A", x, 103f, if (reading == null) 25f else 50f, 188f)
        }
        lcd.drawLine(6f, 113f, 594f, 113f, pen)
    }

    private fun meterPending(index: Int, rates: RouterRates): Boolean = waitingForData() || when (index) {
        0 -> rates.waitingDown
        1 -> rates.waitingUp
        else -> false
    }

    private fun waitingForData() = !data.root.optBoolean("sampleReady") && !data.root.optBoolean("sampleAttempted")

    private fun drawStats(lcd: Canvas) {
        if (waitingForData()) {
            label(lcd, "LOADING DATA", 300f, 136f, 21f, 584f)
            return
        }
        fun metric(title: String, key: String, suffix: String, center: Float) {
            val value = data.sample.intText(key)?.plus(suffix) ?: "N/A"
            label(lcd, "$title $value", center, 136f, LCD_STATUS_TEXT_SIZE, 142f)
        }
        metric("CPU", "cpu", "%", 75f)
        metric("RAM", "ram", "%", 225f)
        metric("FLASH", "flashUsedPercent", "%", 375f)
        metric("TEMP", "temperatureC", "°C", 525f)
    }

    private fun drawStatus(screen: Canvas, phase: String, progress: Float, ms: Float) {
        screen.drawPicture(largeFace)
        val caption = lcdCaption(phase)
        pen.color = glass.ink
        if (phase == "READY" && !data.root.optBoolean("reduce")) {
            pen.alpha = (215f + 40f * kotlin.math.cos(2f * Math.PI.toFloat() * ms / 2300f)).toInt()
        }
        label(screen, phase, 300f, if (caption.isEmpty()) 88f else 58f, if (phase == "SYSTEM DOWN") 50f else 42f, 570f)
        pen.alpha = 255
        if (caption.isEmpty()) return
        val pending = phase == "SEARCHING" || phase == "CONNECTING"
        if (phase != "READY TO CONNECT") drawSegments(screen, progress, pending)
        label(screen, caption, 300f, 130f, 21f, 570f)
    }

    private fun drawSegments(screen: Canvas, progress: Float, pending: Boolean) {
        val filled = (progress.coerceIn(0f, 1f) * 24).toInt()
        for (n in 0 until 24) {
            val distance = (filled - n + 24) % 24
            pen.alpha = when {
                pending -> (255 - distance * 36).coerceAtLeast(58)
                n < filled -> 255
                else -> 58
            }
            val x = 72f + n * 19f
            screen.drawRect(x, 76f, x + 15f, 97f, pen)
        }
        pen.alpha = 255
    }

    private fun drawPulse(c: Canvas, x: Float, y: Float, unit: Float, ms: Float, locked: Boolean = false) {
        val phase = (ms % 1150f) / 1150f
        val pulse = if (data.root.optBoolean("reduce")) {
            .6f
        } else {
            max(
                (1f - kotlin.math.abs(phase - .15f) / .14f).coerceAtLeast(0f),
                .62f * (1f - kotlin.math.abs(phase - .44f) / .12f).coerceAtLeast(0f),
            )
        }
        val size = unit * (.93f + .12f * pulse)
        pen.color = glass.ink
        pen.alpha = (168f + 87f * pulse).toInt()
        pixels.indicator(c, x, y, size, pen, locked)
        pen.alpha = 255
    }

    private fun drawSmall(screen: Canvas, ticks: Float, version: Boolean, loading: Boolean, awaitingAuth: Boolean, showVpnTime: Boolean) {
        val discoveryDisplay = data.root.optBoolean("addScreen") && !version
        if (awaitingAuth || loading || discoveryDisplay) {
            screen.drawPicture(smallFace)
            drawPulse(screen, 110f, 40f, 5.5f, ticks, locked = awaitingAuth)
            val step = if (data.root.optBoolean("reduce")) 3 else ((ticks % 1150f) / 1150f * 7f).toInt()
            for (i in 0..6) {
                pen.alpha = (220 - 53 * kotlin.math.abs(i - step)).coerceIn(38, 220)
                val gap = 30f + i * 10f
                val h = if (i == step) 9f else 4f
                screen.drawRect(110f - gap - 4f, 40f - h, 110f - gap + 2f, 40f + h, pen)
                screen.drawRect(110f + gap - 2f, 40f - h, 110f + gap + 4f, 40f + h, pen)
            }
            pen.alpha = 255
        } else if (showVpnTime && data.online && data.pairedFraming) {
            screen.drawPicture(vpnClock)
            drawPulse(screen, 73f, 17f, 3.9f, ticks)
        } else {
            screen.drawPicture(clock)
            if (data.online && data.supported && data.sample.has("uptime")) {
                drawPulse(screen, 73f, 17f, 3.9f, ticks)
                label(screen, "LIVE", 126f, 27f, 27f, 82f)
            }
        }
    }

    private fun label(c: Canvas, value: String, x: Float, y: Float, size: Float, maxWidth: Float) {
        pixels.label(c, value, x, y, size, maxWidth, pen)
    }

    fun draw(c: Canvas, view: RouterProjection, phase: String, progress: Float, ticks: Float, version: Boolean, showVpnTime: Boolean) {
        if (view.cy <= .24f) return
        val power = view.pose.screenPower
        view.lcdCoordinates(small = true, target = target)
        drawScreen(c, clock, power) {
            val waiting = phase == "CONNECTING" || phase == "LOADING" || phase == "SYSTEM STARTING" || (data.online && waitingForData())
            drawSmall(it, ticks, version, waiting, phase == "READY TO CONNECT", showVpnTime)
        }
        view.lcdCoordinates(small = false, target = target)
        drawScreen(c, main, power) { screen ->
            when {
                phase.isEmpty() -> screen.drawPicture(main)
                else -> drawStatus(screen, phase, progress, ticks)
            }
        }
    }

    private inline fun drawScreen(
        canvas: Canvas,
        surface: Picture,
        power: Float,
        content: (Canvas) -> Unit
    ) {
        val w = surface.width.toFloat()
        val h = surface.height.toFloat()
        val source = if (surface === main) LARGE_LCD_CORNERS else SMALL_LCD_CORNERS
        if (!warp.setPolyToPoly(source, 0, target, 0, 4)) return
        val save = canvas.save()
        canvas.concat(warp)
        canvas.clipRect(0f, 0f, w, h)
        if (power > 0f) content(canvas)
        if (power < 1f) {
            shade.alpha = ((1f - power.coerceIn(0f, 1f)) * 255f).toInt()
            canvas.drawRect(0f, 0f, w, h, shade)
        }
        canvas.restoreToCount(save)
    }
}

private val LARGE_LCD_CORNERS = floatArrayOf(0f, 0f, 600f, 0f, 600f, 144f, 0f, 144f)
private val SMALL_LCD_CORNERS = floatArrayOf(0f, 0f, 220f, 0f, 220f, 80f, 0f, 80f)

private fun lcdCaption(phase: String): String = when (phase) {
    "LOADING", "CONNECTING", "DISCONNECTING" -> "ROUTER LINK"
    "SYSTEM STARTING", "READY", "NOT FOUND", "SEARCHING" -> "DISCOVERY"
    "READY TO CONNECT" -> "WAITING TO AUTH"
    "SYSTEM DOWN" -> "POWER OFF"
    else -> ""
}

internal fun lcdSwitchLabel(checked: Boolean?): String = when (checked) {
    true -> "ON"
    false -> "OFF"
    null -> "N/A"
}

private fun JSONObject.intText(key: String) = (opt(key) as? Number)?.toInt()?.toString()
internal fun routerDuration(seconds: Long): String = when {
    seconds < 0 -> "N/A"
    seconds >= 86400 -> "${seconds / 86400}d ${seconds % 86400 / 3600}h"
    else -> "${seconds / 3600}h ${seconds % 3600 / 60}m"
}

internal data class RouterHit(
    val id: String,
    val spot: Offset,
    val radius: Float,
    val corners: List<Offset> = emptyList(),
    val path: List<Offset> = emptyList(),
    val anchorId: String = id,
) {
    fun distanceTo(tap: Offset): Float = when {
        corners.isNotEmpty() -> if (insideQuad(tap)) {
            0f
        } else {
            corners.indices.minOf { i ->
                segmentDistance(tap, corners[i], corners[(i + 1) % corners.size])
            }
        }
        path.size > 1 -> (1 until path.size).minOf { i -> segmentDistance(tap, path[i - 1], path[i]) }
        else -> (spot - tap).getDistance()
    }

    fun contains(tap: Offset): Boolean =
        distanceTo(tap) <= radius

    private fun insideQuad(tap: Offset): Boolean {
        val signs = corners.indices.map { i ->
            val a = corners[i]
            val edge = corners[(i + 1) % corners.size] - a
            val delta = tap - a
            edge.x * delta.y - edge.y * delta.x
        }
        return signs.all { it >= 0f } || signs.all { it <= 0f }
    }

    private fun segmentDistance(tap: Offset, a: Offset, b: Offset): Float {
        val line = b - a
        val delta = tap - a
        val t = ((delta.x * line.x + delta.y * line.y) / line.getDistanceSquared().coerceAtLeast(.0001f)).coerceIn(
            0f,
            1f
        )
        return (delta - line * t).getDistance()
    }
}

internal fun routerHits(model: NativeRouterModel, camera: RouterProjection, state: NativeRouterData): List<RouterHit> = buildList {
    if (camera.cy > .30f) add(RouterHit("lcd", camera.project(ModelPoint(0f, -.04f, 1.56f)), camera.scale))
    if (!state.online || camera.pose.screenPower < 1f) return@buildList
    val fullyInteractive = camera.pose.extension >= .8f
    for ((key, point) in model.anchors) {
        if (fullyInteractive || key.startsWith("radio")) anchorHit(key, point, camera, state)?.let(::add)
    }
    if (camera.cy < -.18f && fullyInteractive) {
        for ((id, cable) in model.cables) if (state.active(id)) {
            add(
                RouterHit(
                    id,
                    camera.project(cable.at(.55f)),
                    camera.scale * .30f,
                    path = cable.points.map(camera::project)
                )
            )
        }
    }
}

private fun anchorHit(key: String, p: ModelPoint, camera: RouterProjection, data: NativeRouterData): RouterHit? {
    fun hit(id: String, point: ModelPoint, size: Float) = RouterHit(id, camera.project(point), size * camera.scale)
    val rear = camera.cy < -.18f
    return when {
        key.startsWith("radio") -> data.radioCardId(key.last().digitToInt())?.let { card ->
            val top = camera.project(antennaTip(p, camera.pose.extension))
            val foot = camera.project(p.copy(y = .84f))
            RouterHit(card, foot + (top - foot) * .78f, camera.scale * .30f, path = listOf(foot, top), anchorId = key)
        }
        !rear -> null
        key == "reset" || key == "reboot" -> RouterHit(
            key,
            camera.project(p),
            camera.scale * .22f,
            corners = actionQuad(camera, p)
        )
        key.startsWith("wire/") -> null
        data.valid(key) -> hit(key, p, .49f)
        else -> null
    }
}

internal fun flowVisible(camera: RouterProjection, data: NativeRouterData): Boolean {
    val radios = camera.pose.extension > .975f && (data.radioActive(0) || data.radioActive(1))
    val cables = camera.cy < -.18f && data.ports.keys.any(data::active)
    return data.online && camera.pose.extension > .9f && (radios || cables)
}

internal fun drawRouterSignals(
    canvas: Canvas,
    model: NativeRouterModel,
    view: RouterProjection,
    data: NativeRouterData,
    paint: Paint,
    colors: RouterSurfaceColors,
    timeMs: Float,
) {
    if (data.online && view.cy > .20f) drawIndicatorGlow(canvas, model, view, colors)
    if (!data.online || view.pose.extension < .9f) return
    if (view.cy < -.18f) {
        drawPortFrames(canvas, model, view, data, paint, colors)
        val reduce = data.root.optBoolean("reduce")
        for ((id, cable) in model.cables) if (data.active(id)) {
            drawCable(canvas, view, cable, paint, colors.trafficColors(id), (timeMs % 1150f) / 1150f, reduce)
        }
    }
    drawRadioField(canvas, view, model, colors, paint, timeMs)
}

private fun drawIndicatorGlow(canvas: Canvas, model: NativeRouterModel, view: RouterProjection, colors: RouterSurfaceColors) {
    val radius = view.scale * .17f
    val paint = colors.indicatorGlow
    paint.alpha = (195f * view.pose.screenPower * view.cy).toInt().coerceIn(0, 255)
    for ((name, point) in model.indicatorCenters) {
        if (colors.color(name) != colors.lit) continue
        val center = view.project(point)
        val saved = canvas.save()
        canvas.translate(center.x, center.y)
        canvas.scale(radius * view.cy, radius)
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restoreToCount(saved)
    }
}

private val lanDots = intArrayOf(0xff59b96c.toInt())
private val vpnDots = intArrayOf(0xfff09b52.toInt())
private val directDots = intArrayOf(0xffe86d68.toInt())
private val mixedDots = intArrayOf(vpnDots[0], directDots[0])
private val noDots = intArrayOf()

private fun RouterSurfaceColors.trafficColors(key: String): IntArray = when {
    data.mono -> intArrayOf(fg)
    key != "wan" -> when (data.ports[key]?.optString("firewallZone")?.lowercase(Locale.ROOT)) {
        "wan" -> directDots
        "vpn", "foxhole", "foxholevpn", "foxhole_vpn" -> vpnDots
        else -> lanDots
    }
    data.vpn == true && data.exclusions == true -> mixedDots
    data.vpn == true -> vpnDots
    data.vpn == false -> directDots
    else -> noDots
}

private fun drawCable(
    canvas: Canvas,
    view: RouterProjection,
    cable: RouterCable,
    paint: Paint,
    colors: IntArray,
    phase: Float,
    reduced: Boolean
) {
    for ((i, color) in colors.withIndex()) {
        for (direction in -1..1 step 2) {
            val offset = ((i - (colors.size - 1) * .5f) * .043f + direction * .023f)
            val line = android.graphics.Path()
            cable.points.forEachIndexed { index, p ->
                val screen = view.project(p.copy(x = p.x + offset, z = p.z - .012f))
                if (index == 0) line.moveTo(screen.x, screen.y) else line.lineTo(screen.x, screen.y)
            }
            paint.style = Paint.Style.STROKE
            paint.color = color
            paint.alpha = if (reduced)165 else 75
            paint.strokeWidth = max(1f, view.scale * .019f)
            canvas.drawPath(line, paint)
            if (!reduced) drawCablePulses(canvas, view, cable, paint, offset, direction, phase)
        }
    }
    paint.style = Paint.Style.FILL
    paint.alpha = 255
}

private fun drawCablePulses(
    canvas: Canvas,
    view: RouterProjection,
    cable: RouterCable,
    paint: Paint,
    lateral: Float,
    direction: Int,
    phase: Float
) {
    val count = 5
    val pulseLength = .38f / count
    paint.alpha = 255
    paint.strokeWidth = max(1.4f, view.scale * .028f)
    for (i in 0 until count) {
        val f = ((i + if (direction > 0) phase else 1f - phase) / count)
        drawPulseSection(canvas, view, cable, paint, lateral, f, min(1f, f + pulseLength))
        if (f + pulseLength > 1f) drawPulseSection(canvas, view, cable, paint, lateral, 0f, f + pulseLength - 1f)
    }
}

private fun drawPulseSection(
    canvas: Canvas,
    view: RouterProjection,
    cable: RouterCable,
    paint: Paint,
    lateral: Float,
    from: Float,
    to: Float
) {
    val a = view.project(cable.at(from, lateral))
    val b = view.project(cable.at(to, lateral))
    canvas.drawLine(a.x, a.y, b.x, b.y, paint)
}

private fun actionQuad(view: RouterProjection, point: ModelPoint): List<Offset> {
    val x = point.x
    val y = point.y
    val z = REAR_SKIN_Z - .001f
    val w = REAR_KEY_HALF_WIDTH
    val h = REAR_KEY_HALF_HEIGHT
    return listOf(
        ModelPoint(x + w, y + h, z),
        ModelPoint(x - w, y + h, z),
        ModelPoint(x - w, y - h, z),
        ModelPoint(x + w, y - h, z)
    ).map(view::project)
}

private fun drawPortFrames(
    canvas: Canvas,
    model: NativeRouterModel,
    view: RouterProjection,
    data: NativeRouterData,
    paint: Paint,
    colors: RouterSurfaceColors
) {
    val sockets = model.envelope.filter { it.group.startsWith("port/") && data.valid(it.group.substringAfter('/')) }
    drawSocketFrame(
        canvas,
        view,
        paint,
        sockets.filter { it.group == "port/wan" },
        if (data.mono) colors.fg else directDots[0]
    )
    drawSocketFrame(
        canvas,
        view,
        paint,
        sockets.filter { it.group != "port/wan" },
        if (data.mono) colors.fg else lanDots[0]
    )
}

private fun drawSocketFrame(canvas: Canvas, view: RouterProjection, paint: Paint, extents: List<RouterExtent>, color: Int) {
    if (extents.isEmpty()) return
    val margin = .075f
    val left = extents.minOf { it.min[0] } - margin
    val right = extents.maxOf { it.max[0] } + margin
    val top = extents.maxOf { it.max[1] } + margin
    val bottom = extents.minOf { it.min[1] } - margin
    val z = REAR_SKIN_Z - .002f
    val points = listOf(
        ModelPoint(left, top, z),
        ModelPoint(right, top, z),
        ModelPoint(right, bottom, z),
        ModelPoint(left, bottom, z)
    )
    val path = android.graphics.Path()
    points.forEachIndexed { i, p ->
        val xy = view.project(p)
        if (i == 0)path.moveTo(xy.x, xy.y) else path.lineTo(xy.x, xy.y)
    }
    path.close()
    paint.color = color
    paint.alpha = 155
    paint.strokeWidth = max(1f, view.scale * .018f)
    paint.strokeJoin = Paint.Join.ROUND
    paint.style = Paint.Style.STROKE
    canvas.drawPath(path, paint)
    paint.style = Paint.Style.FILL
    paint.alpha = 255
}

// Both dashboard status bands use the same two-pixel cell pitch.
private const val LCD_STATUS_TEXT_SIZE = 16f
