package com.foxhole.guard.router.scene

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal data class RouterPose(
    val yaw: Float = 0f,
    val tilt: Float = .31f,
    val extension: Float = 1f,
    val screenPower: Float = 1f,
    val homeFraming: Boolean = extension < 1f,
)

internal class RouterProjection(val size: IntSize, val pose: RouterPose, private val model: NativeRouterModel, reserveRadioSpace: Boolean = true) {
    private val antennaSections = Array(3) { antennaSection(it, pose.extension) }

    fun section(group: String): AntennaSection = when (group) {
        "antenna/1" -> antennaSections[0]
        "antenna/2" -> antennaSections[1]
        "antenna/3" -> antennaSections[2]
        else -> fixedSection
    }

    val cy = cos(pose.yaw)
    val sy = sin(pose.yaw)
    val ct = cos(pose.tilt)
    val st = sin(pose.tilt)
    val focusY = 1.43f
    val scale: Float
    val originX: Float
    val originY: Float

    init {
        val bounds = android.graphics.RectF(
            Float.POSITIVE_INFINITY,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
            Float.NEGATIVE_INFINITY
        )
        // The entrance uses its settled framing while the shell rotates and the antennas extend.
        val framing = if (pose.homeFraming) RouterPose() else pose
        val yawCos = cos(framing.yaw)
        val yawSin = sin(framing.yaw)
        val tiltCos = cos(framing.tilt)
        val tiltSin = sin(framing.tilt)
        fun include(x: Float, y: Float, z: Float) {
            val zz = -yawSin * x + yawCos * z
            val dy = y - focusY
            val inv = 1f / (1f - .023f * (tiltSin * dy + tiltCos * zz))
            val screenX = (yawCos * x + yawSin * z) * inv
            val screenY = (tiltCos * dy - tiltSin * zz) * inv
            bounds.left = min(bounds.left, screenX)
            bounds.right = max(bounds.right, screenX)
            bounds.top = min(bounds.top, screenY)
            bounds.bottom = max(bounds.bottom, screenY)
        }
        for (extent in model.envelope) {
            for (corner in 0 until 8) {
                val x = if ((corner and 1) == 0) extent.min[0] else extent.max[0]
                val y = if ((corner and 2) == 0) extent.min[1] else extent.max[1]
                val z = if ((corner and 4) == 0) extent.min[2] else extent.max[2]
                include(x, y, z)
            }
        }
        if (reserveRadioSpace) {
            for (radio in 0..1) {
                val tip = model.anchors["radio$radio"] ?: continue
                val outerX = tip.x + if (tip.x < 0f) -.90f else .90f
                for (y in listOf(tip.y - .66f, tip.y + .66f)) {
                    include(outerX, y, tip.z - .048f)
                    include(outerX, y, tip.z + .048f)
                }
            }
        }
        scale = min(size.width * .954f / bounds.width(), size.height * .968f / bounds.height())
        originX = size.width * .5f - scale * bounds.centerX()
        originY = size.height * .5f + scale * bounds.centerY()
    }

    fun project(p: ModelPoint): Offset {
        val relY = p.y - focusY
        val z = -sy * p.x + cy * p.z
        val depth = st * relY + ct * z
        val unit = scale / (1f - depth * .023f)
        return Offset(originX + (cy * p.x + sy * p.z) * unit, originY - (ct * relY - st * z) * unit)
    }

    fun lcdCorners() = model.mainGlass.map(::project)

    fun uptimeCorners() = model.smallGlass.map(::project)

    fun lcdCoordinates(small: Boolean, target: FloatArray) {
        val corners = if (small) model.smallGlass else model.mainGlass
        for (i in corners.indices) {
            val point = project(corners[i])
            target[i * 2] = point.x
            target[i * 2 + 1] = point.y
        }
    }

    fun smallLcdContains(tap: Offset): Boolean = cy > .12f &&
        RouterHit("clock", Offset.Zero, scale * .20f, corners = uptimeCorners()).contains(tap)

    fun lcdContains(tap: Offset): Boolean = cy > .12f && containsQuad(tap, lcdCorners())

    fun chassisContains(tap: Offset): Boolean {
        val corners = buildList {
            for (plane in listOf(-1.65f, 1.60f)) {
                add(ModelPoint(-3.24f, -.69f, plane))
                add(ModelPoint(3.24f, -.69f, plane))
                add(ModelPoint(3.24f, .80f, plane))
                add(ModelPoint(-3.24f, .80f, plane))
            }
        }
        val faces = listOf(
            listOf(0, 1, 2, 3),
            listOf(4, 5, 6, 7),
            listOf(0, 1, 5, 4),
            listOf(3, 2, 6, 7),
            listOf(0, 3, 7, 4),
            listOf(1, 2, 6, 5)
        )
        return faces.any { q -> quadContains(tap, corners[q[0]], corners[q[1]], corners[q[2]], corners[q[3]]) }
    }

    private fun quadContains(tap: Offset, a: ModelPoint, b: ModelPoint, c: ModelPoint, d: ModelPoint): Boolean {
        return containsQuad(tap, listOf(project(a), project(b), project(c), project(d)))
    }

    private fun containsQuad(tap: Offset, points: List<Offset>): Boolean {
        val cross = points.indices.map { i ->
            val start = points[i]
            val edge = points[(i + 1) % 4] - start
            val delta = tap - start
            edge.x * delta.y - edge.y * delta.x
        }
        return (cross.all { it >= 0f } || cross.all { it <= 0f }) && cross.any { abs(it) > .1f }
    }
}

internal class NativeRouterData(val root: JSONObject, displayReady: Boolean = true) {
    fun forDisplay(linked: Boolean): NativeRouterData {
        if (linked) return this
        return NativeRouterData(root, displayReady = false)
    }

    val online = root.optString("status") == "ONLINE"
    val verifiedLink = root.opt("verifiedLink") as? Boolean
    val supported = online && root.optBoolean("supported")
    val sample: JSONObject = root.optJSONObject("sample") ?: JSONObject()
    val labels: JSONObject = root.optJSONObject("labels") ?: JSONObject()
    val ports: Map<String, JSONObject>
    val radios: List<JSONObject> = objects("radios")
    private val activeRadios = radios.filter { it.opt("active") == true && it.optString("id").isNotBlank() }
        .sortedBy { it.optString("id") }
        .distinctBy { it.optString("name").ifBlank { it.optString("id") } to radioBand(it) }
    private val antennaRadios = selectAntennaRadios(activeRadios)
    val large: Boolean
    val vpn: Boolean? = if (displayReady) root.opt("vpn") as? Boolean else null
    val exclusions: Boolean? = root.opt("exclusions") as? Boolean
    val gameMode: Boolean? = root.opt("gameMode") as? Boolean
    val theme: JSONObject = root.getJSONObject("theme")
    val mono: Boolean = theme.optBoolean("mono")

    init {
        val all = objects("ports")
        val lans = all.filter { it.optString("role") == "lan" }
        val validDsa = Regex("lan[1-8]")
        val numbered = lans.map { listOf(it.optString("name"), it.optString("id")).firstOrNull(validDsa::matches) }
        val useDsa = numbered.none { it == null } && numbered.distinct().size == lans.size
        ports = buildMap {
            all.firstOrNull { it.optString("role") == "wan" }?.let { put("wan", it) }
            lans.forEachIndexed { i, value -> put(if (useDsa) numbered[i]!! else "lan" + (i + 1), value) }
        }
        large = ports.keys.any { it.startsWith("lan") && (it.drop(3).toIntOrNull() ?: 0) in 5..8 }
    }

    val pairedFraming = root.optBoolean("pairedFraming")
    val meshState = listOf(
        pairedFraming,
        theme.toString(),
        online,
        supported,
        vpn,
        sample.has("uptime"),
        ports.mapValues { it.value.opt("connected") },
        antennaRadios.map { it?.optString("id") },
    )

    fun active(key: String): Boolean = online && ports[key]?.opt("connected") == true
    fun valid(key: String): Boolean = !supported || key in ports
    fun radioActive(key: Int): Boolean = supported && antennaRadios.getOrNull(key) != null

    fun radioCardId(side: Int): String? = when {
        !online -> null
        !supported -> "radio/legacy"
        else -> antennaRadios.getOrNull(side)?.let { "radio/" + it.getString("id") }
    }

    fun radioForCard(id: String): JSONObject? = if (supported) {
        activeRadios.firstOrNull { "radio/" + it.getString("id") == id }
    } else {
        null
    }

    private fun objects(key: String): List<JSONObject> {
        val rows = root.optJSONArray(key) ?: return emptyList()
        return List(rows.length()) { rows.getJSONObject(it) }
    }
}

private fun selectAntennaRadios(active: List<JSONObject>): List<JSONObject?> {
    val low = active.firstOrNull { radioBand(it) == 24 }
    val high = active.firstOrNull { radioBand(it) == 5 }
    val left = low ?: active.firstOrNull { it !== high } ?: high
    return listOf(left, high ?: active.firstOrNull { it !== left } ?: left)
}

private fun radioBand(radio: JSONObject): Int {
    val raw = radio.optString("band").lowercase(java.util.Locale.ROOT).replace(" ", "").replace(',', '.')
    val frequency = (radio.opt("frequencyMHz") as? Number)?.toDouble() ?: raw.removeSuffix("mhz").toDoubleOrNull()
    if (frequency != null) {
        if (frequency in 2400.0..2500.0) return 24
        if (frequency in 4900.0..5924.999) return 5
    }
    return when (raw.removeSuffix("hz").removeSuffix("g")) {
        "2", "2.4" -> 24
        "5" -> 5
        "6" -> 6
        else -> 0
    }
}

private val materialColors = mapOf(
    "inset" to 0x10171d, "darkMetal" to 0x36434c, "body" to 0x263039, "edge" to 0x77868c,
    "topShade" to 0x99502a, "top" to 0xcf682d, "edgeHi" to 0xa6b4b5, "rubber" to 0x202b32,
    "metal" to 0x596970, "screw" to 0x95a3a5, "displayFrame" to 0x141c22, "ink" to 0xbcc8c8,
    "contact" to 0xc59851, "accent" to 0xf08a3b, "cable" to 0x3a4a53, "lcd" to 0x19160e, "clock" to 0x19160e,
)

private fun opaque(c: Int) = c or (255 shl 24)
private fun dim(c: Int, f: Float): Int {
    val r = min(255, ((c shr 16 and 255) * f).toInt())
    val g = min(255, ((c shr 8 and 255) * f).toInt())
    val b = min(255, ((c and 255) * f).toInt())
    return opaque((r shl 16) or (g shl 8) or b)
}
private fun mixColor(a: Int, b: Int, f: Float): Int {
    fun channel(s: Int): Int = (((a shr s and 255) * (1 - f)) + (b shr s and 255) * f).toInt()
    return opaque((channel(16) shl 16) or (channel(8) shl 8) or channel(0))
}
private fun gray(c: Int) = ((c shr 16 and 255) * .2126f + (c shr 8 and 255) * .7152f + (c and 255) * .0722f).toInt()

internal class RouterSurfaceColors(val data: NativeRouterData) {
    val panel = android.graphics.Color.parseColor(data.theme.getString("panel"))
    val fg = android.graphics.Color.parseColor(data.theme.getString("fg"))
    val accent = android.graphics.Color.parseColor(data.theme.getString("accent"))
    val lit = when {
        data.mono -> fg
        data.theme.optBoolean("original") -> opaque(0xffb55b)
        else -> accent
    }
    val indicatorGlow = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.RadialGradient(
            0f, 0f, 1f,
            intArrayOf(mixColor(lit, android.graphics.Color.WHITE, .58f), lit, lit and 0x00ffffff),
            floatArrayOf(0f, .27f, 1f), android.graphics.Shader.TileMode.CLAMP
        )
    }
    private val unlit = mixColor(panel, lit, .16f)
    private val resolved = materialColors.mapValues { (role, raw) ->
        when {
            role == "lcd" || role == "clock" -> data.lcdGlass.off
            data.mono -> opaque(gray(raw) * 0x010101)
            data.theme.optBoolean("original") -> opaque(raw)
            role in setOf("top", "topShade", "accent", "contact") -> mixColor(
                panel,
                accent,
                if (role == "topShade") .58f else .9f
            )
            else -> mixColor(panel, fg, (gray(raw) / 255f).coerceIn(.04f, .84f))
        }
    }

    fun color(name: String): Int {
        resolved[name.removePrefix("pixel:")]?.let { return it }
        val active = when {
            !data.online -> false
            name.startsWith("Status_wan") -> data.active("wan")
            name.startsWith("Status_lan") -> data.ports.keys.any { it.startsWith("lan") && data.active(it) }
            name.startsWith("Status_vpn") -> data.vpn == true
            "Terminal" in name -> data.radioActive(if ("_-1_" in name) 0 else 1)
            else -> data.active(name.substringBefore('_'))
        }
        return if (active) lit else unlit
    }
}

internal fun routerGroupVisible(group: String, view: RouterProjection, state: NativeRouterData): Boolean = when {
    group.startsWith("cable/") -> view.cy < -.12f && state.active(group.substringAfter('/'))
    group.startsWith("blank/") -> state.supported && !state.valid(group.substringAfter('/'))
    group.startsWith("port/") -> state.valid(group.substringAfter('/'))
    else -> true
}

internal class NativeRouterCanvas(private val model: NativeRouterModel) {
    private var width = 0
    private var height = 0
    private var pixels = IntArray(0)
    private var zBuffer = FloatArray(0)
    private var resolved = IntArray(0)
    private val projected = FloatArray(model.meshes.maxOf { it.xyz.size })

    /** Only meter changes, camera motion and antenna extension invalidate this frame. */
    fun render(size: IntSize, pose: RouterPose, data: NativeRouterData): Bitmap {
        width = size.width * 2
        height = size.height * 2
        val samples = width * height
        if (pixels.size < samples) {
            pixels = IntArray(samples)
            zBuffer = FloatArray(samples)
        }
        pixels.fill(0, 0, samples)
        zBuffer.fill(Float.NEGATIVE_INFINITY, 0, samples)
        val camera = RouterProjection(IntSize(width, height), pose, model, data.pairedFraming)
        val colors = RouterSurfaceColors(data)
        for (mesh in model.meshes) {
            if (!routerGroupVisible(mesh.group, camera, data)) continue
            transform(mesh, camera)
            triangles(mesh, camera, colors.color(mesh.material))
        }
        val outputSize = size.width * size.height
        if (resolved.size < outputSize) resolved = IntArray(outputSize)
        val output = resolved
        for (y in 0 until size.height) {
            var top = 2 * y * width
            var i = y * size.width
            repeat(size.width) {
                output[i++] = resolveSamples(pixels[top], pixels[top + 1], pixels[top + width], pixels[top + width + 1])
                top += 2
            }
        }
        return Bitmap.createBitmap(output, size.width, size.height, Bitmap.Config.ARGB_8888)
    }

    private fun transform(mesh: RouterMesh, c: RouterProjection) {
        val section = c.section(mesh.group)
        val xyz = mesh.xyz
        for (i in xyz.indices step 3) {
            val x = xyz[i]
            val y = section.at(xyz[i + 1]) - c.focusY
            val z = xyz[i + 2]
            val zz = -c.sy * x + c.cy * z
            val d = c.st * y + c.ct * zz
            val s = c.scale / (1 - d * .023f)
            projected[i] = c.originX + (c.cy * x + c.sy * z) * s
            projected[i + 1] = c.originY - (c.ct * y - c.st * zz) * s
            projected[i + 2] = d
        }
    }

    private fun triangles(mesh: RouterMesh, c: RouterProjection, rgb: Int) {
        val indices = mesh.indices
        for (i in indices.indices step 3) {
            val ia = 3 * indices[i]
            val ib = 3 * indices[i + 1]
            val ic = 3 * indices[i + 2]
            val n = mesh.normal
            val nx = c.cy * n[ia] + c.sy * n[ia + 2]
            val ny = n[ia + 1]
            val nz = -c.sy * n[ia] + c.cy * n[ia + 2]
            if (c.st * ny + c.ct * nz <= -.02f) continue
            val light = max(
                0f,
                (-.5f * nx + .8f * ny + .65f * nz) / max(.001f, sqrt(nx * nx + ny * ny + nz * nz) * 1.15f)
            )
            fillTriangle(ia, ib, ic, dim(rgb, .72f + .30f * light))
        }
    }

    private fun fillTriangle(a: Int, b: Int, c: Int, color: Int) {
        val p = projected
        val ax = p[a]
        val ay = p[a + 1]
        val az = p[a + 2]
        val bx = p[b]
        val by = p[b + 1]
        val bz = p[b + 2]
        val cx = p[c]
        val cy = p[c + 1]
        val cz = p[c + 2]
        val determinant = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
        if (abs(determinant) < .02f) return
        val left = max(0, floor(minOf(ax, bx, cx)).toInt())
        val right = min(width - 1, ceil(maxOf(ax, bx, cx)).toInt())
        val top = max(0, floor(minOf(ay, by, cy)).toInt())
        val bottom = min(height - 1, ceil(maxOf(ay, by, cy)).toInt())
        val ux = (by - cy) / determinant
        val vx = (cy - ay) / determinant
        val uy = (cx - bx) / determinant
        val vy = (ax - cx) / determinant
        val u0 = ux * (left + .5f - cx)
        val v0 = vx * (left + .5f - cx)
        for (y in top..bottom) {
            var u = u0 + uy * (y + .5f - cy)
            var v = v0 + vy * (y + .5f - cy)
            var idx = y * width + left
            for (x in left..right) {
                val inside = u >= -.00001f && v >= -.00001f && u + v <= 1.00001f
                val z = cz + u * (az - cz) + v * (bz - cz)
                if (inside && z >= zBuffer[idx]) {
                    pixels[idx] = color
                    zBuffer[idx] = z
                }
                idx++
                u += ux
                v += vx
            }
        }
    }
}

/** Transparent samples contribute coverage without darkening a silhouette against the current theme. */
private fun resolveSamples(a: Int, b: Int, c: Int, d: Int): Int {
    if (a == b && a == c && a == d) return a
    val count = (a ushr 31) + (b ushr 31) + (c ushr 31) + (d ushr 31)
    fun channel(shift: Int): Int = (
        ((a ushr shift) and 255) + ((b ushr shift) and 255) +
            ((c ushr shift) and 255) + ((d ushr shift) and 255) + count / 2
        ) / count
    return (((count * 255 + 2) / 4) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}
