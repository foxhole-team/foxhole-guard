package com.foxhole.guard.router.scene

import android.content.res.AssetManager
import android.opengl.Matrix
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class ModelPoint(val x: Float, val y: Float, val z: Float)

internal class RouterMesh(
    val xyz: FloatArray,
    val indices: IntArray,
    val normal: FloatArray,
    val group: String,
    val material: String,
)

internal class NativeRouterModel(
    val meshes: List<RouterMesh>,
    val anchors: Map<String, ModelPoint>,
    val cables: Map<String, RouterCable>,
) {
    val envelope: List<RouterExtent> = meshExtents(meshes)

    val indicatorCenters = meshes.filter { it.material.startsWith("Status_") && "_LED_" in it.material }
        .associate { mesh ->
            val extent = RouterExtent(mesh.material).apply { add(mesh) }
            mesh.material to ModelPoint((extent.min[0] + extent.max[0]) / 2f, (extent.min[1] + extent.max[1]) / 2f, extent.max[2])
        }

    val mainGlass = glassCorners("lcd")
    val smallGlass = glassCorners("clock")

    private fun glassCorners(material: String): List<ModelPoint> {
        val vertices = meshes.single { it.material == material }.xyz
        val corners = vertices.asList().chunked(3) { ModelPoint(it[0], it[1], it[2]) }
        val leftToRight = corners.sortedBy { it.x }
        val left = leftToRight.take(2).sortedByDescending { it.y }
        val right = leftToRight.takeLast(2).sortedByDescending { it.y }
        return listOf(left.first(), right.first(), right.last(), left.last())
    }

    companion object {
        fun load(assets: AssetManager, ports: Int): NativeRouterModel {
            val bytes = assets.open("router_scene/router$ports.glb").use { it.readBytes() }
            return RouterGlb(bytes, ports).model()
        }
    }
}

private class RouterGlb(private val bytes: ByteArray, private val portCount: Int) {
    private val source = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private val description = JSONObject(String(bytes, 20, source.getInt(12), Charsets.UTF_8))
    private val bufferStart = 28 + source.getInt(12)
    private val nodes = description.getJSONArray("nodes")
    private val meshes = mutableListOf<RouterMesh>()
    private val anchors = mutableMapOf<String, ModelPoint>()
    private val cableNodes = mutableMapOf<String, java.util.SortedMap<Int, ModelPoint>>()
    private val accessors = description.getJSONArray("accessors")
    private val views = description.getJSONArray("bufferViews")

    fun model(): NativeRouterModel {
        val identity = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
        val roots = description.getJSONArray("scenes").getJSONObject(description.getInt("scene")).getJSONArray("nodes")
        for (i in 0 until roots.length()) readNode(roots.getInt(i), identity, "body")
        meshes += makeRearCover(meshes, anchors, portCount)
        val cables = cableNodes.mapValues { (_, steps) -> RouterCable(steps.values.toList()) }
        return NativeRouterModel(meshes, anchors, cables)
    }

    private fun readNode(index: Int, parent: FloatArray, parentGroup: String) {
        val node = nodes.getJSONObject(index)
        val name = node.getString("name")
        if (name.startsWith("Action_") && name.contains("_front")) return
        if (name in REPLACED_REAR_MESHES) return
        val transform = composeTransform(node, parent, portCount)
        val group = renderGroup(name, parentGroup)
        recordAnchor(name, node, transform)
        if (node.has("mesh")) {
            val primitives = description.getJSONArray(
                "meshes"
            ).getJSONObject(node.getInt("mesh")).getJSONArray("primitives")
            for (i in 0 until primitives.length()) readPrimitive(primitives.getJSONObject(i), name, transform, group)
        }
        val children = node.optJSONArray("children") ?: return
        for (i in 0 until children.length()) readNode(children.getInt(i), transform, group)
    }

    private fun recordAnchor(name: String, node: JSONObject, matrix: FloatArray) {
        if ("_Pixel_Cable_Step_" in name || name.endsWith("_Pixel_Cable_Trim")) {
            val steps = cableNodes.getOrPut(name.substringBefore('_')) { sortedMapOf() }
            val n = name.substringAfterLast('_').toIntOrNull() ?: Int.MAX_VALUE
            steps[n] = point(matrix, 0f, 0f, -.065f)
        }
        val action = node.optJSONObject("extras")?.optJSONObject("action")
        if (action?.optString("source") == "rear") anchors[action.getString("type")] = point(matrix, 0f, 0f, .06f)
        when {
            name.endsWith("_Socket") -> anchors[name.substringBefore('_')] = point(matrix, 0f, 0f, -1.7f)
            name.endsWith(
                "_Pixel_Cable_Trim"
            ) -> anchors["wire/" + name.substringBefore('_')] = point(matrix, 0f, .05f, -.06f)
            name.endsWith(
                "_SignalOrigin"
            ) -> anchors[if ("Left" in name) "radio0" else "radio1"] = point(matrix, 0f, 0f, 0f)
        }
    }

    private fun renderGroup(name: String, parentGroup: String): String = when {
        name.endsWith("_Socket") -> "port/" + name.substringBefore('_')
        name.endsWith("_ConnectedCable") -> "cable/" + name.substringBefore('_')
        name.startsWith("Antenna_") && "_Stage_" in name -> "antenna/" + name.substringAfterLast("_Stage_")
        name == "Pixel_Uptime_Display_Assembly" -> "uptime"
        else -> parentGroup
    }

    private fun readPrimitive(primitive: JSONObject, name: String, transform: FloatArray, group: String) {
        val a = primitive.getJSONObject("attributes")
        val coordinates = positions(a.getInt("POSITION"), transform, true)
        val normals = positions(a.getInt("NORMAL"), transform, false)
        val index = primitive.optInt("indices", -1)
        val indices = if (index < 0) IntArray(coordinates.size / 3) { it } else indices(index)
        val material = description.getJSONArray(
            "materials"
        ).getJSONObject(primitive.getInt("material")).optString("name")
        val role = material.ifEmpty { if (name == "Monochrome_Pixel_Display") "lcd" else "clock" }
        meshes += RouterMesh(coordinates, indices, normals, group, role)
    }

    private fun positions(index: Int, transform: FloatArray, translate: Boolean): FloatArray {
        val acc = accessors.getJSONObject(index)
        val offset = offset(acc)
        val stride = views.getJSONObject(acc.getInt("bufferView")).optInt("byteStride", 12)
        val values = FloatArray(acc.getInt("count") * 3)
        val w = if (translate) 1f else 0f
        for (i in values.indices step 3) {
            val cursor = offset + (i / 3) * stride
            val x = source.getFloat(cursor)
            val y = source.getFloat(cursor + 4)
            val z = source.getFloat(cursor + 8)
            for (j in 0..2) values[i + j] = transform[j] * x + transform[4 + j] * y + transform[8 + j] * z + w * transform[12 + j]
        }
        return values
    }

    private fun offset(acc: JSONObject): Int = bufferStart + acc.optInt("byteOffset") +
        views.getJSONObject(acc.getInt("bufferView")).optInt("byteOffset")

    private fun indices(index: Int): IntArray {
        val acc = accessors.getJSONObject(index)
        val offset = offset(acc)
        return when (acc.getInt("componentType")) {
            5121 -> IntArray(acc.getInt("count")) { source.get(offset + it).toInt() and 255 }
            5123 -> IntArray(acc.getInt("count")) { source.getShort(offset + it * 2).toInt() and 65535 }
            else -> IntArray(acc.getInt("count")) { source.getInt(offset + it * 4) }
        }
    }
}

private fun point(m: FloatArray, x: Float, y: Float, z: Float): ModelPoint = ModelPoint(
    m[0] * x + m[4] * y + m[8] * z + m[12],
    m[1] * x + m[5] * y + m[9] * z + m[13],
    m[2] * x + m[6] * y + m[10] * z + m[14],
)

private val REPLACED_REAR_MESHES = setOf(
    "Pixel_Rear_IO_Cassette",
    "Pixel_Rear_Recess",
    "Pixel_Rear_Upper_Rail",
    "Pixel_Rear_Lower_Rail"
)

private fun composeTransform(node: JSONObject, parent: FloatArray, portCount: Int): FloatArray {
    val name = node.getString("name")
    val socket = name.endsWith("_Socket") || name.endsWith("_ConnectedCable")
    val action = node.optJSONObject("extras")?.optJSONObject("action")?.takeIf { it.optString("source") == "rear" }
    val m = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    if (name == "Action_reboot_rear_Label" || name == "Action_reset_rear_Label") {
        // Both labels use the engraved glyph meshes supplied with the front panel.
        Matrix.translateM(m, 0, 0f, -.177f, .089f)
        Matrix.scaleM(m, 0, 1.08f, 2f, 1f)
        return FloatArray(16).also { Matrix.multiplyMM(it, 0, parent, 0, m, 0) }
    }
    applyNodeTranslation(m, node, name, socket, action)
    applyNodeRotation(m, node)
    applyNodeScale(m, node, socket, action != null, portCount)
    return FloatArray(16).also { Matrix.multiplyMM(it, 0, parent, 0, m, 0) }
}

private fun applyNodeTranslation(m: FloatArray, node: JSONObject, name: String, socket: Boolean, action: JSONObject?) {
    node.optJSONArray("translation")?.let { t ->
        val x = when {
            socket -> rearPortX(name.substringBefore('_'))
            action != null -> if (action.optString("type") == "reboot") -2.61f else 2.61f
            else -> t.f(0)
        }
        val fastener = name.startsWith("Pixel_Rear_Fastener_") && !node.has("mesh")
        val y = rearControlHeight(t.f(1), fastener, action != null)
        val z = when {
            socket -> REAR_SKIN_Z + 1.412f
            action != null -> REAR_SKIN_Z + .085f
            fastener -> REAR_SKIN_Z + .029f
            else -> t.f(2)
        }
        Matrix.translateM(m, 0, x, y, z)
    }
}

private fun rearControlHeight(y: Float, fastener: Boolean, action: Boolean): Float = when {
    action -> .01f
    fastener -> y + if (y > 0f) .077f else -.077f
    else -> y
}

private fun applyNodeScale(m: FloatArray, node: JSONObject, socket: Boolean, isAction: Boolean, portCount: Int) {
    when {
        // The exported demo collapses disconnected cable groups to zero. Runtime link state owns visibility.
        socket -> Matrix.scaleM(m, 0, if (portCount == 8) .54f else .60f, if (portCount == 8) .65f else .79f, .80f)
        isAction -> Matrix.scaleM(m, 0, 2.40f, 1.38f, 1f)
        else -> node.optJSONArray("scale")?.let { Matrix.scaleM(m, 0, it.f(0), it.f(1), it.f(2)) }
    }
}

private fun applyNodeRotation(m: FloatArray, node: JSONObject) {
    val q = node.optJSONArray("rotation") ?: return
    val angle = (2.0 * kotlin.math.acos(q.getDouble(3).coerceIn(-1.0, 1.0)) * 180.0 / Math.PI).toFloat()
    if (kotlin.math.abs(angle) > .001f) Matrix.rotateM(m, 0, angle, q.f(0), q.f(1), q.f(2))
}

private fun JSONArray.f(index: Int): Float = getDouble(index).toFloat()

private fun rearPortX(id: String): Float {
    if (id == "wan") return 1.82f
    val column = (id.removePrefix("lan").toInt() - 1) % 4
    return .58f - .79f * column
}

internal class RouterCable(val points: List<ModelPoint>) {
    private val distances = FloatArray(points.size)

    init {
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val x = b.x - a.x
            val y = b.y - a.y
            val z = b.z - a.z
            distances[i] = distances[i - 1] + kotlin.math.sqrt(x * x + y * y + z * z)
        }
    }

    fun at(fraction: Float, lateral: Float = 0f): ModelPoint {
        val distance = fraction.coerceIn(0f, 1f) * distances.last()
        var i = 1
        while (i < distances.lastIndex && distances[i] < distance) i++
        val a = points[i - 1]
        val b = points[i]
        val t = ((distance - distances[i - 1]) / (distances[i] - distances[i - 1]).coerceAtLeast(.0001f))
        return ModelPoint(a.x + (b.x - a.x) * t + lateral, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t - .012f)
    }
}

internal class RouterExtent(val group: String) {
    val min = FloatArray(3) { Float.POSITIVE_INFINITY }
    val max = FloatArray(3) { Float.NEGATIVE_INFINITY }

    fun add(mesh: RouterMesh) {
        for (i in mesh.xyz.indices step 3) {
            for (axis in 0..2) {
                val v = mesh.xyz[i + axis]
                min[axis] = minOf(min[axis], v)
                max[axis] = maxOf(max[axis], v)
            }
        }
    }
}

private fun meshExtents(meshes: List<RouterMesh>): List<RouterExtent> {
    val cells = mutableMapOf<Pair<String, Boolean>, RouterExtent>()
    for (mesh in meshes) {
        val group = if (mesh.group.startsWith("antenna/")) "antenna" else mesh.group
        val key = group to (mesh.xyz[0] > 0f)
        cells.getOrPut(key) { RouterExtent(group) }.add(mesh)
    }
    return cells.values.toList()
}

internal const val REAR_SKIN_Z = -1.60f
internal const val REAR_KEY_HALF_WIDTH = .285f
internal const val REAR_KEY_HALF_HEIGHT = .17f

private data class PanelRect(val left: Float, val bottom: Float, val right: Float, val top: Float) {
    fun inset(by: Float) = PanelRect(left + by, bottom + by, right - by, top - by)
    fun points(z: Float) = listOf(
        ModelPoint(left, bottom, z),
        ModelPoint(left, top, z),
        ModelPoint(right, top, z),
        ModelPoint(right, bottom, z)
    )
}

private data class PanelOpening(val bounds: PanelRect, val port: String? = null)

private fun makeRearCover(meshes: List<RouterMesh>, anchors: Map<String, ModelPoint>, portCount: Int): List<RouterMesh> {
    val outer = if (portCount == 8) PanelRect(-3.06f, -.755f, 3.06f, .675f) else PanelRect(-3.06f, -.475f, 3.06f, .395f)
    val openings = mutableListOf<PanelOpening>()
    meshes.filter {
        it.group.startsWith(
            "port/"
        )
    }.groupBy { it.group.substringAfter('/') }.forEach { (id, components) ->
        val size = RouterExtent(id).apply { components.forEach(::add) }
        openings += PanelOpening(PanelRect(size.min[0], size.min[1], size.max[0], size.max[1]).inset(-.031f), id)
    }
    for (key in listOf("reboot", "reset")) {
        val p = anchors.getValue(key)
        openings += PanelOpening(PanelRect(p.x - REAR_KEY_HALF_WIDTH, p.y - REAR_KEY_HALF_HEIGHT, p.x + REAR_KEY_HALF_WIDTH, p.y + REAR_KEY_HALF_HEIGHT))
    }
    val skin = PanelSurface()
    val wells = PanelSurface()
    val result = mutableListOf<RouterMesh>()
    buildSkin(skin, outer, openings)
    val rim = outer.inset(-.04f)
    skin.band(outer, REAR_SKIN_Z, rim, REAR_SKIN_Z + .044f, inner = false)
    skin.band(rim, REAR_SKIN_Z + .044f, rim, REAR_SKIN_Z + .26f, inner = false)
    skin.plane(rim, REAR_SKIN_Z + .26f, back = true)
    for (opening in openings) {
        val inside = opening.bounds.inset(.018f)
        skin.band(opening.bounds, REAR_SKIN_Z, inside, REAR_SKIN_Z + .031f, inner = true)
        wells.band(inside, REAR_SKIN_Z + .031f, inside, REAR_SKIN_Z + .14f, inner = true)
        wells.plane(inside, REAR_SKIN_Z + .14f)
        opening.port?.let { id ->
            val cap = PanelSurface()
            cap.plane(opening.bounds, REAR_SKIN_Z)
            result += cap.mesh("blank/$id", "pixel:body")
        }
    }
    result += skin.mesh("body", "pixel:body")
    result += wells.mesh("body", "pixel:inset")
    return result
}

private fun buildSkin(surface: PanelSurface, panel: PanelRect, openings: List<PanelOpening>) {
    val holes = openings.map { it.bounds }.sortedBy { it.left }
    val edges = (holes.flatMap { listOf(it.bottom, it.top) } + listOf(panel.bottom, panel.top)).distinct().sorted()
    edges.zipWithNext().forEach { (bottom, top) ->
        val row = (bottom + top) * .5f
        var left = panel.left
        for (hole in holes) if (row > hole.bottom && row < hole.top) {
            if (hole.left > left) surface.plane(PanelRect(left, bottom, hole.left, top), REAR_SKIN_Z)
            left = maxOf(left, hole.right)
        }
        if (left < panel.right) surface.plane(PanelRect(left, bottom, panel.right, top), REAR_SKIN_Z)
    }
}

/** The continuous shell, beveled aperture returns and flush blanking plates all share one front plane. */
private class PanelSurface {
    private val xyz = mutableListOf<Float>()
    private val normals = mutableListOf<Float>()
    private val indices = mutableListOf<Int>()

    fun plane(rect: PanelRect, z: Float, back: Boolean = false) {
        val points = rect.points(z)
        if (back) quad(points[3], points[2], points[1], points[0]) else quad(points[0], points[1], points[2], points[3])
    }

    fun band(front: PanelRect, z1: Float, back: PanelRect, z2: Float, inner: Boolean) {
        val a = front.points(z1)
        val b = back.points(z2)
        for (i in a.indices) {
            val j = (i + 1) % 4
            if (inner) quad(a[i], a[j], b[j], b[i]) else quad(a[i], b[i], b[j], a[j])
        }
    }

    private fun quad(a: ModelPoint, b: ModelPoint, c: ModelPoint, d: ModelPoint) {
        val ux = b.x - a.x
        val uy = b.y - a.y
        val uz = b.z - a.z
        val vx = c.x - a.x
        val vy = c.y - a.y
        val vz = c.z - a.z
        val nx = uy * vz - uz * vy
        val ny = uz * vx - ux * vz
        val nz = ux * vy - uy * vx
        val length = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
        val start = xyz.size / 3
        for (p in listOf(a, b, c, d)) {
            xyz.addAll(listOf(p.x, p.y, p.z))
            normals.addAll(listOf(nx / length, ny / length, nz / length))
        }
        indices.addAll(listOf(start, start + 1, start + 2, start, start + 2, start + 3))
    }

    fun mesh(group: String, material: String) = RouterMesh(
        xyz.toFloatArray(),
        indices.toIntArray(),
        normals.toFloatArray(),
        group,
        material
    )
}
