package com.foxhole.guard.ui.cli.map

import android.os.Trace
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.foxhole.core.model.PanelAppearance
import com.foxhole.core.model.TrafficMapEdge
import com.foxhole.core.model.TrafficMapEdgeRole
import com.foxhole.core.model.TrafficMapPoint
import com.foxhole.guard.ui.cli.CliColors
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.LocalCliBottomChromeClearance
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPanelAppearance
import com.foxhole.guard.ui.cli.cliMonochromeColors
import com.foxhole.guard.ui.trafficmap.TrafficMapAssetState
import com.foxhole.guard.ui.trafficmap.TrafficMapAssets
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.hypot

private const val GRID_W = 192
private const val GRID_H = 96

@Composable
internal fun CliPixelMap(
    origin: Pair<Double, Double>,
    originAvailable: Boolean,
    vpnRoute: TrafficMapPoint?,
    torExit: TrafficMapPoint?,
    dnsServer: TrafficMapPoint?,
    destinations: List<TrafficMapPoint>,
    edges: List<TrafficMapEdge>,
    modifier: Modifier = Modifier,
    horizontalInset: Dp = 0.dp,
    prewarmAssets: Boolean = true,
    nightMarkers: Boolean = false,
    viewportTop: Dp = 0.dp,
) {
    val colors = LocalCliColors.current
    val panelAppearance = LocalCliPanelAppearance.current
    val context = LocalContext.current
    val assetState by TrafficMapAssets.state.collectAsStateWithLifecycle()
    if (prewarmAssets) {
        CliPixelMapAssetPrewarmEffect(
            assetState = assetState,
            prewarm = { TrafficMapAssets.prewarm(context) },
        )
    }
    val landFillColor = cliMapLandFillColor(
        appearance = panelAppearance,
        standardFill = colors.map.land,
    )
    val landBoundaryColor = colors.map.coast

    val canvasPxBinding = remember { mutableStateOf(IntSize.Zero) }
    var canvasPx by canvasPxBinding
    val landBitmapBinding = produceState<ImageBitmap?>(
        null,
        assetState,
        landFillColor,
        landBoundaryColor,
        canvasPx,
    ) {
        val ready = assetState as? TrafficMapAssetState.Ready ?: return@produceState
        if (canvasPx.width == 0 || canvasPx.height == 0) return@produceState
        value = CliMapLandCache.bitmap(
            shapes = ready.shapes,
            canvasSize = canvasPx,
            fillColor = landFillColor,
            boundaryColor = landBoundaryColor,
            pointStride = 1,
            antiAlias = true,
        )
    }
    val landBitmap by landBitmapBinding

    val geometryInput = remember(origin, originAvailable, vpnRoute, torExit, dnsServer, destinations, edges) {
        cliMapGeometryInput(
            origin = origin,
            originAvailable = originAvailable,
            vpnRoute = vpnRoute,
            torExit = torExit,
            dnsServer = dnsServer,
            destinations = destinations,
            edges = edges,
        )
    }
    val geometry = remember(canvasPx, geometryInput) {
        buildCliMapGeometryOrNull(
            canvasSize = canvasPx,
            input = geometryInput,
        )
    }

    val visibleBinding = remember { mutableStateOf(false) }
    var visible by visibleBinding
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    val topPx = with(density) { viewportTop.toPx() }
    val dock = LocalCliBottomChromeClearance.current
    val bottomPx = window.containerSize.height - with(density) { dock.toPx() }
    val frame =
        rememberCliMapFrame(
            visible && window.isWindowFocused && landBitmap != null && geometry != null && geometryInput.hasMotionContent
        )
    val markerPaints = remember(colors, nightMarkers) {
        CliMapMarkerPaints(if (nightMarkers) cliMonochromeColors(light = false) else colors)
    }
    CliMapCanvas(modifier, horizontalInset, colors, canvasPxBinding, landBitmapBinding, geometry, visibleBinding, topPx, bottomPx, frame, markerPaints)
}

@Composable
private fun rememberCliMapFrame(active: Boolean): IntState {
    val frame = remember { mutableIntStateOf(MAP_STATIC_FRAME) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(active, lifecycle) {
        if (!active) {
            frame.intValue = MAP_STATIC_FRAME
            return@LaunchedEffect
        }
        val scale = currentCoroutineContext()[MotionDurationScale]
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { (scale?.scaleFactor ?: 1f) > 0f }.collectLatest { enabled ->
                if (!enabled) {
                    frame.intValue = MAP_STATIC_FRAME
                    return@collectLatest
                }
                try {
                    val started = withFrameMillis { it }
                    while (currentCoroutineContext().isActive) {
                        withFrameMillis { now ->
                            frame.intValue = ((now - started) % MAP_CLOCK_PERIOD_MS).toInt()
                        }
                        delay(MAP_FRAME_DELAY_MS)
                    }
                } finally {
                    frame.intValue = MAP_STATIC_FRAME
                }
            }
        }
    }
    return frame
}

@Composable
internal fun CliPixelMapAssetPrewarmEffect(
    assetState: TrafficMapAssetState,
    prewarm: () -> Unit,
) {
    val currentPrewarm by rememberUpdatedState(prewarm)
    LaunchedEffect(assetState) {
        if (assetState is TrafficMapAssetState.Idle) currentPrewarm()
    }
}

private data class CliMapCoordinate(
    val lat: Double,
    val lon: Double,
)

private data class CliMapEdgeGeometryInput(
    val from: CliMapCoordinate,
    val to: CliMapCoordinate,
    val role: TrafficMapEdgeRole,
)

private data class CliMapGeometryInput(
    val origin: CliMapCoordinate?,
    val vpnRoute: CliMapCoordinate?,
    val torExit: CliMapCoordinate?,
    val dnsServer: CliMapCoordinate?,
    val dnsFrom: CliMapCoordinate?,
    val destinations: List<CliMapCoordinate>,
    val edges: List<CliMapEdgeGeometryInput>,
    val hasMotionContent: Boolean,
)

private data class CliMapLine(
    val from: Offset,
    val to: Offset,
    val role: TrafficMapEdgeRole,
)

private data class CliMapDestination(val center: Offset, val role: TrafficMapEdgeRole?)

private class CliMapMarkerPaint(val color: Color) {
    val glow = Brush.radialGradient(
        0f to color,
        .20f to color.copy(alpha = .9f),
        .55f to color.copy(alpha = .33f),
        1f to color.copy(alpha = 0f),
        center = Offset.Zero,
        radius = 1f,
    )
}

private class CliMapMarkerPaints(colors: CliColors) {
    val origin = colors.map.marker
    val direct = CliMapMarkerPaint(colors.info)
    val vpn = CliMapMarkerPaint(colors.vpn)
    val tor = CliMapMarkerPaint(colors.tor)

    fun destination(role: TrafficMapEdgeRole?) = when (role) {
        TrafficMapEdgeRole.VPN_ROUTE, TrafficMapEdgeRole.VPN_DESTINATION -> vpn
        TrafficMapEdgeRole.TOR_ROUTE, TrafficMapEdgeRole.TOR_DESTINATION -> tor
        TrafficMapEdgeRole.DIRECT, null -> direct
    }
}

private data class CliMapGeometry(
    val unit: Float,
    val edgeLines: List<CliMapLine>,
    val dnsLine: Pair<Offset, Offset>?,
    val dnsArrowHead: Path?,
    val destinations: List<CliMapDestination>,
    val origin: Offset?,
    val vpnRoute: Offset?,
    val torExit: Offset?,
    val dnsServer: Offset?,
    val dashEffects: List<PathEffect>,
    val originStroke: Stroke,
    val markerStroke: Stroke,
)

@Suppress("LongParameterList")
private fun cliMapGeometryInput(
    origin: Pair<Double, Double>,
    originAvailable: Boolean,
    vpnRoute: TrafficMapPoint?,
    torExit: TrafficMapPoint?,
    dnsServer: TrafficMapPoint?,
    destinations: List<TrafficMapPoint>,
    edges: List<TrafficMapEdge>,
): CliMapGeometryInput {
    val originCoordinate = origin.takeIf { originAvailable }?.let { CliMapCoordinate(it.first, it.second) }
    val vpnCoordinate = vpnRoute?.let { CliMapCoordinate(it.lat, it.lon) }
    val torCoordinate = torExit?.let { CliMapCoordinate(it.lat, it.lon) }
    return CliMapGeometryInput(
        origin = originCoordinate,
        vpnRoute = vpnCoordinate,
        torExit = torCoordinate,
        dnsServer = dnsServer?.let { CliMapCoordinate(it.lat, it.lon) },
        dnsFrom = vpnCoordinate ?: torCoordinate ?: originCoordinate,
        destinations = destinations.map { point -> CliMapCoordinate(point.lat, point.lon) },
        edges = edges.map { edge ->
            CliMapEdgeGeometryInput(
                from = CliMapCoordinate(edge.fromLat, edge.fromLon),
                to = CliMapCoordinate(edge.toLat, edge.toLon),
                role = edge.role,
            )
        },
        hasMotionContent = cliMapHasMotionContent(
            vpnRoute = vpnRoute,
            torExit = torExit,
            dnsServer = dnsServer,
            destinations = destinations,
            edges = edges,
            originAvailable = originCoordinate != null,
        ),
    )
}

internal fun cliMapHasMotionContent(
    vpnRoute: TrafficMapPoint?,
    torExit: TrafficMapPoint?,
    dnsServer: TrafficMapPoint?,
    destinations: List<TrafficMapPoint>,
    edges: List<TrafficMapEdge>,
    originAvailable: Boolean = false,
): Boolean =
    originAvailable ||
        vpnRoute != null ||
        torExit != null ||
        dnsServer != null ||
        destinations.isNotEmpty() ||
        edges.isNotEmpty()

private fun buildCliMapGeometry(
    canvasSize: IntSize,
    input: CliMapGeometryInput,
): CliMapGeometry = buildMapGeometry(canvasSize, input)

private fun buildCliMapGeometryOrNull(
    canvasSize: IntSize,
    input: CliMapGeometryInput,
): CliMapGeometry? {
    if (canvasSize.width <= 0 || canvasSize.height <= 0) return null
    return traceTrafficMapSection(TRAFFIC_MAP_BUILD_ROUTES_TRACE) {
        buildCliMapGeometry(
            canvasSize = canvasSize,
            input = input,
        )
    }
}

private fun buildMapGeometry(
    canvasSize: IntSize,
    input: CliMapGeometryInput,
): CliMapGeometry {
    val size = Size(canvasSize.width.toFloat(), canvasSize.height.toFloat())
    val unit = size.width / GRID_W
    val dnsLine =
        input.dnsFrom?.let { from ->
            input.dnsServer?.let { to ->
                cliProjectMap(from.lat, from.lon, size) to cliProjectMap(to.lat, to.lon, size)
            }
        }
    val dashIntervals = floatArrayOf(unit * 1.4f, unit * 1.4f)
    val destinationRoles = input.edges.associate { it.to to it.role }
    return CliMapGeometry(
        unit = unit,
        edgeLines = input.edges.map { edge ->
            CliMapLine(
                from = cliProjectMap(edge.from.lat, edge.from.lon, size),
                to = cliProjectMap(edge.to.lat, edge.to.lon, size),
                role = edge.role,
            )
        },
        dnsLine = dnsLine,
        dnsArrowHead = dnsLine?.let { (from, to) -> buildArrowHead(from, to, unit) },
        destinations = input.destinations.map { point ->
            CliMapDestination(cliProjectMap(point.lat, point.lon, size), destinationRoles[point])
        },
        origin = input.origin?.let { point -> cliProjectMap(point.lat, point.lon, size) },
        vpnRoute = input.vpnRoute?.let { point -> cliProjectMap(point.lat, point.lon, size) },
        torExit = input.torExit?.let { point -> cliProjectMap(point.lat, point.lon, size) },
        dnsServer = input.dnsServer?.let { point -> cliProjectMap(point.lat, point.lon, size) },
        dashEffects = List(DASH_STEPS) { i ->
            PathEffect.dashPathEffect(dashIntervals, i * dashIntervals[0] * 2f / DASH_STEPS)
        },
        originStroke = Stroke(width = unit * 0.5f),
        markerStroke = Stroke(width = unit * 0.45f),
    )
}

internal fun cliMapLandFillColor(
    appearance: PanelAppearance,
    standardFill: Color,
): Color? = standardFill.takeIf { appearance != PanelAppearance.DARK }

private fun DrawScope.drawMap(
    bitmap: ImageBitmap,
    colors: CliColors,
    geometry: CliMapGeometry,
    markerPaints: CliMapMarkerPaints,
    frame: Int,
) {
    drawRect(color = colors.map.water)
    drawImage(
        image = bitmap,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(bitmap.width, bitmap.height),
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
        filterQuality = FilterQuality.High,
    )
    val elapsed = frame.coerceAtLeast(0)
    val phase = (elapsed % MARKER_PERIOD_MS).toFloat() / MARKER_PERIOD_MS
    val glow = cliDestinationGlow(phase)
    val glowRadius = cliDestinationGlowRadius(glow).toPx()
    val glowOpacity = .15f + .23f * glow
    geometry.destinations.forEach { drawMapGlow(it.center, markerPaints.destination(it.role), glowRadius, glowOpacity) }
    geometry.vpnRoute?.let { drawMapGlow(it, markerPaints.vpn, glowRadius, glowOpacity) }
    geometry.torExit?.let { drawMapGlow(it, markerPaints.tor, glowRadius, glowOpacity) }
    geometry.dnsServer?.let { drawMapGlow(it, markerPaints.direct, glowRadius, glowOpacity) }
    if (frame >= 0 && geometry.origin != null && phase < MARKER_PULSE_END) {
        val spread = cliOriginPulseSpread(phase)
        drawCircle(
            color = markerPaints.origin,
            radius = geometry.unit + 8.dp.toPx() * spread,
            center = geometry.origin,
            alpha = .42f * (1f - spread),
            style = geometry.originStroke
        )
    }
    drawMapRoutes(geometry, colors, elapsed)
    geometry.destinations.forEach { point ->
        drawCircle(markerPaints.destination(point.role).color, radius = geometry.unit * .65f, center = point.center)
    }
    geometry.origin?.let { center ->
        drawCircle(
            markerPaints.origin,
            radius = geometry.unit * 1.35f,
            center = center,
            alpha = .45f,
            style = geometry.originStroke
        )
        drawCircle(markerPaints.origin, radius = geometry.unit * .8f, center = center)
    }
    geometry.vpnRoute?.let { drawMarker(it, markerPaints.vpn.color, geometry) }
    geometry.torExit?.let { drawMarker(it, markerPaints.tor.color, geometry) }
    geometry.dnsServer?.let { drawMarker(it, markerPaints.direct.color, geometry) }
}

private fun DrawScope.drawMapGlow(center: Offset, paint: CliMapMarkerPaint, radius: Float, opacity: Float) {
    // Reuse one unit gradient per palette color across points, sizes and frames.
    withTransform({
        translate(center.x, center.y)
        scale(radius, radius, pivot = Offset.Zero)
    }) {
        drawCircle(brush = paint.glow, radius = 1f, center = Offset.Zero, alpha = opacity)
    }
}

private fun DrawScope.drawMarker(center: Offset, color: Color, geometry: CliMapGeometry) {
    drawCircle(color, radius = geometry.unit * 1.3f, center = center, alpha = .38f, style = geometry.markerStroke)
    drawCircle(color, radius = geometry.unit * .8f, center = center)
}

internal fun cliOriginPulseSpread(phase: Float): Float {
    val remaining = 1f - (phase / MARKER_PULSE_END).coerceIn(0f, 1f)
    return 1f - remaining * remaining
}

internal fun cliDestinationGlow(phase: Float): Float = (1f - cos(phase * TWO_PI)) / 2f

internal fun cliDestinationGlowRadius(glow: Float): Dp = (2f + 4.25f * glow).dp

private fun buildArrowHead(from: Offset, to: Offset, unit: Float): Path? {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val len = hypot(dx, dy)
    if (len < unit) return null
    val ux = dx / len
    val uy = dy / len
    val headLen = unit * 2.2f
    val headHalf = unit * 1.1f
    val baseX = to.x - ux * headLen
    val baseY = to.y - uy * headLen
    return Path().apply {
        moveTo(to.x, to.y)
        lineTo(baseX - uy * headHalf, baseY + ux * headHalf)
        lineTo(baseX + uy * headHalf, baseY - ux * headHalf)
        close()
    }
}

private const val TWO_PI = (Math.PI * 2).toFloat()

private fun edgeColor(role: TrafficMapEdgeRole, colors: com.foxhole.guard.ui.cli.CliColors): Color =
    when (role) {
        TrafficMapEdgeRole.VPN_ROUTE, TrafficMapEdgeRole.VPN_DESTINATION -> colors.vpn
        TrafficMapEdgeRole.TOR_ROUTE, TrafficMapEdgeRole.TOR_DESTINATION -> colors.tor
        TrafficMapEdgeRole.DIRECT -> colors.map.grid
    }

private inline fun <T> traceTrafficMapSection(sectionName: String, block: () -> T): T {
    Trace.beginSection(sectionName)
    return try {
        block()
    } finally {
        Trace.endSection()
    }
}

private const val MAP_STATIC_FRAME = -1
private const val MARKER_PERIOD_MS = 2_000
private const val MARKER_PULSE_END = .7f
private const val MAP_FRAME_DELAY_MS = 24L
private const val DASH_STEPS = 24
private const val DASH_PERIOD_MS = 2_400

// Both animations wrap at phase zero.
private const val MAP_CLOCK_PERIOD_MS = 12_000L
internal const val TRAFFIC_MAP_BUILD_ROUTES_TRACE = "TrafficMap/buildRoutes"
internal const val TRAFFIC_MAP_DRAW_TRACE = "TrafficMap/draw"

@Composable
private fun CliMapCanvas(
    modifier: Modifier,
    horizontalInset: Dp,
    colors: CliColors,
    canvasPxBinding: MutableState<IntSize>,
    landBitmapBinding: State<ImageBitmap?>,
    geometry: CliMapGeometry?,
    visibleBinding: MutableState<Boolean>,
    topPx: Float,
    bottomPx: Float,
    frame: IntState,
    markerPaints: CliMapMarkerPaints,
) {
    var canvasPx by canvasPxBinding
    val landBitmap by landBitmapBinding
    var visible by visibleBinding
    Canvas(
        modifier = modifier
            .padding(horizontal = horizontalInset)
            .fillMaxWidth()
            .aspectRatio(GRID_W.toFloat() / GRID_H.toFloat())
            .clip(RoundedCornerShape(CliRadius.panel))
            .onSizeChanged { canvasPx = it }
            .onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                visible = !bounds.isEmpty && bounds.bottom > topPx && bounds.top < bottomPx
            },
    ) {
        val bitmap = landBitmap ?: return@Canvas
        val currentGeometry = geometry ?: return@Canvas
        traceTrafficMapSection(TRAFFIC_MAP_DRAW_TRACE) {
            drawMap(
                bitmap = bitmap,
                colors = colors,
                geometry = currentGeometry,
                markerPaints = markerPaints,
                frame = frame.intValue,
            )
        }
    }
}

private fun DrawScope.drawMapRoutes(geometry: CliMapGeometry, colors: CliColors, elapsed: Int) {
    val dashEffect = geometry.dashEffects[(elapsed % DASH_PERIOD_MS) * DASH_STEPS / DASH_PERIOD_MS]
    geometry.edgeLines.forEach { edge ->
        drawLine(
            color = edgeColor(edge.role, colors).copy(alpha = 0.75f),
            start = edge.from,
            end = edge.to,
            strokeWidth = geometry.unit * 0.5f,
            cap = StrokeCap.Round,
            pathEffect = dashEffect,
        )
    }
    geometry.dnsLine?.let { (from, to) ->
        drawLine(
            color = colors.info.copy(alpha = 0.75f),
            start = from,
            end = to,
            strokeWidth = geometry.unit * 0.5f,
            cap = StrokeCap.Round,
            pathEffect = dashEffect,
        )
        geometry.dnsArrowHead?.let { head -> drawPath(path = head, color = colors.info) }
    }
}
