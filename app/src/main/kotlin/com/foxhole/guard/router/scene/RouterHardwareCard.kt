package com.foxhole.guard.router.scene

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foxhole.guard.R
import com.foxhole.guard.router.ui.RouterPixelLoader
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
internal fun RouterHardwareCard(
    id: String,
    state: NativeRouterData,
    spot: Offset,
    index: Int,
    area: IntSize,
    fetched: Boolean?,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val width = with(density) {
        val preferred = if (id == "wan") 208.dp else 188.dp
        minOf(preferred * fontScale.coerceIn(1f, 1.3f), area.width.toDp())
    }
    val height = with(density) {
        val rows = if (id == "wan") 7 else 5
        val contentHeight = 35.dp + maxOf(16.dp, 14.sp.toDp()) * rows
        minOf(area.height.toDp(), 158.dp, contentHeight)
    }
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) { entrance.animateTo(1f, tween(180)) }
    val colors = remember(state) { RouterSurfaceColors(state) }
    val shape = com.foxhole.guard.ui.cli.CliRadius.shape
    Box(
        Modifier.absoluteOffset {
            val side = if (index % 2 == 0) 4.dp.roundToPx() else -width.roundToPx() - 4.dp.roundToPx()
            val offset = (index % 3 * 6).dp.roundToPx()
            IntOffset(
                (spot.x.roundToInt() + side).coerceIn(0, (area.width - width.roundToPx()).coerceAtLeast(0)),
                (spot.y.roundToInt() - height.roundToPx() + offset).coerceIn(
                    0,
                    (area.height - height.roundToPx()).coerceAtLeast(0)
                )
            )
        }.size(width, height).graphicsLayer {
            alpha = entrance.value
            translationY = 6.dp.toPx() * (1f - entrance.value)
        }.clip(shape).background(Color(colors.panel)).border(1.dp, Color(colors.lit), shape)
            .semantics {
                dismiss {
                    onDismiss()
                    true
                }
            }.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Final).changes.forEach { change ->
                        if (change.previousPressed && !change.pressed) change.consume()
                    }
                }
            }
    ) {
        Crossfade(fetched, Modifier.fillMaxSize(), tween(160), label = "router-card-data") { result ->
            if (result == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    RouterPixelLoader(Modifier.size(22.dp), state.labels.optString("updating"))
                }
            } else {
                HardwareCardContent(id, state, colors, width, result)
            }
        }
    }
}

@Composable
private fun HardwareCardContent(
    id: String,
    state: NativeRouterData,
    colors: RouterSurfaceColors,
    width: Dp,
    refreshed: Boolean
) {
    val radio = id.startsWith("radio")
    val speedUnit = stringResource(R.string.router_speed_unit_mbit)
    val rows = remember(id, state, speedUnit) { hardwareRows(id, state, speedUnit) }
    val notice = cardNotice(refreshed, state.supported, state.root.optBoolean("legacyHardware"))
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 28.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                painterResource(if (radio) R.drawable.router_cellular_antenna else R.drawable.router_ethernet_port),
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = Color(colors.lit)
            )
            val name = if (radio) state.labels.optString("radio") else state.ports[id]?.optString("name").orEmpty()
            Text(
                name.takeUnless { it.isBlank() || it == "null" } ?: id.uppercase(java.util.Locale.ROOT),
                modifier = Modifier.weight(1f),
                color = Color(colors.fg),
                fontSize = 13.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (notice != null) {
            Text(
                state.labels.optString(notice),
                Modifier.padding(horizontal = 8.dp),
                color = Color(colors.fg),
                fontSize = 11.sp,
                lineHeight = 14.sp
            )
        } else {
            rows.forEachIndexed { index, (label, value) ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                        .then(if (index == 0) Modifier else Modifier.rowDashes(Color(colors.fg)))
                        .padding(vertical = 1.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        state.labels.optString(label),
                        Modifier.widthIn(max = width * .56f),
                        color = Color(colors.fg).copy(alpha = .82f),
                        fontSize = 10.sp,
                        lineHeight = 13.sp
                    )
                    Text(
                        value,
                        Modifier.weight(1f),
                        textAlign = TextAlign.End,
                        color = Color(colors.fg),
                        fontSize = 10.sp,
                        lineHeight = 13.sp
                    )
                }
            }
        }
    }
}

private fun Modifier.rowDashes(ink: Color): Modifier = drawWithCache {
    val dashes = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()))
    onDrawBehind {
        drawLine(ink.copy(alpha = .28f), Offset.Zero, Offset(size.width, 0f), 1f, pathEffect = dashes)
    }
}

private fun cardNotice(fetched: Boolean, supported: Boolean, legacy: Boolean): String? = when {
    !supported && legacy -> "support"
    !fetched || !supported -> "missing"
    else -> null
}

private fun hardwareRows(id: String, data: NativeRouterData, speedUnit: String): List<Pair<String, String>> {
    if (!data.supported)return emptyList()
    val radio = id.startsWith("radio")
    val info = if (radio)data.radioForCard(id) else data.ports[id]
    val missing = data.labels.optString("missing")
    fun field(key: String, unit: String = ""): String {
        val raw = info?.opt(key)?.takeUnless { it == JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
        return raw?.let { it + unit } ?: missing
    }
    return if (radio) {
        listOf(
            "ssid" to field(if (info?.has("ssid") == true)"ssid" else "name"),
            "signal" to field("signalDbm", " dBm"),
            "security" to field("encryption"),
            "band" to field("band"),
            "clients" to field("clients")
        )
    } else {
        buildList {
            add("iface" to (info?.optString("role")?.takeIf { it.isNotBlank() }?.uppercase() ?: missing))
            add(if (id == "wan") "protocol" to field("protocol") else "dhcp" to field("dhcpClients"))
            add("zone" to field("firewallZone"))
            add("speed" to field("speedMbps", " $speedUnit"))
            add("ip" to field("address"))
            if (id == "wan") {
                add("country" to field("country"))
                val duration = (info?.opt("uptimeSeconds") as? Number)?.toLong()?.let(::routerDuration)
                add("duration" to (duration ?: missing))
            }
        }
    }
}
