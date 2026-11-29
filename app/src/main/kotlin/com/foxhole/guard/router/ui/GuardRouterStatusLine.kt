package com.foxhole.guard.router.ui

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import kotlin.math.ceil

@Composable
internal fun RouterHubStatusLine(
    @StringRes value: Int,
    modifier: Modifier = Modifier,
    pending: Boolean = false,
    tint: Color = LocalGuardRouterColors.current.muted
) {
    val locale = LocalConfiguration.current.locales[0]
    val unavailable = listOf(
        R.string.router_management_unavailable_title,
        R.string.router_management_unavailable_home_network,
        R.string.router_management_unavailable_mobile
    )
    val label = stringResource(value).let { if (value in unavailable) it.uppercase(locale) else it }
    val labels = listOf(
        stringResource(R.string.router_loader_connecting),
        stringResource(R.string.router_vpn_updating_status),
        stringResource(R.string.router_status_connected),
        stringResource(R.string.router_status_disconnected),
        stringResource(R.string.router_management_unavailable_title).uppercase(locale),
        stringResource(R.string.router_management_unavailable_home_network).uppercase(locale),
        stringResource(R.string.router_management_unavailable_mobile).uppercase(locale),
        stringResource(R.string.guard_router_router_review_status_unknown)
    )
    val style = LocalTextStyle.current.merge(MaterialTheme.typography.bodyMedium).copy(textAlign = TextAlign.Center)
    val density = LocalDensity.current
    val capHeights = rememberLabelCapHeights(labels, style, density)
    val measurer = rememberTextMeasurer()
    val icon = painterResource(R.drawable.lin_globe)
    val iconTint = LocalGuardRouterColors.current.muted
    val color = animateColorAsState(tint, tween(160), label = "router-status-color")
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor
        ?: Settings.Global.getFloat(LocalContext.current.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    var shown by remember(labels) { mutableStateOf(label) }
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(label, scale) {
        if (scale <= 0f) {
            shown = label
            opacity.snapTo(1f)
        } else {
            if (shown != label) {
                opacity.animateTo(.65f, tween(70))
                shown = label
            }
            opacity.animateTo(1f, tween(150))
        }
    }
    val sweep = rememberStatusSweep(pending, shown, label, scale)
    BoxWithConstraints(
        modifier.fillMaxWidth().clearAndSetSemantics {
            text = AnnotatedString(label)
            liveRegion = LiveRegionMode.Polite
        }
    ) {
        val gap = with(density) { 5.dp.toPx() }
        val room = (constraints.maxWidth - ceil(gap).toInt() - capHeights.values.max()).coerceAtLeast(1)
        val layouts = remember(labels, style, room, measurer) {
            labels.associateWith {
                measurer.measure(
                    it,
                    style,
                    constraints = Constraints(maxWidth = room),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        val above = maxOf(capHeights.values.max().toFloat(), layouts.values.maxOf { it.firstBaseline })
        val below = layouts.values.maxOf { it.size.height - it.firstBaseline }
        val rowHeight = maxOf(with(density) { 36.dp.toPx() }, ceil(above + below))
        Canvas(Modifier.fillMaxWidth().height(with(density) { rowHeight.toDp() })) {
            val layout = layouts.getValue(shown)
            val cap = capHeights.getValue(shown).toFloat()
            val baseline = (size.height - above - below) / 2f + above
            val groupLeft = (size.width - cap - gap - layout.size.width) / 2f
            val rtl = layoutDirection == LayoutDirection.Rtl
            val glyphX = if (rtl) groupLeft + layout.size.width + gap else groupLeft
            val textX = if (rtl) groupLeft else groupLeft + cap + gap
            val diameter = cap * 24f / 20f
            val pad = (diameter - cap) / 2f
            val ink = color.value
            translate(glyphX - pad, baseline - cap - pad) {
                with(icon) { draw(Size(diameter, diameter), opacity.value, ColorFilter.tint(iconTint)) }
            }
            val origin = Offset(textX, baseline - layout.firstBaseline)
            val phase = sweep?.value
            // Paint exactly one layout. The pending highlight colors glyphs without masking their descenders.
            if (phase == null) {
                drawText(layout, color = ink, topLeft = origin, alpha = opacity.value)
            } else {
                val width = layout.size.width.coerceAtLeast(1).toFloat()
                val start = (phase * 2f - 1f) * width
                val highlight = lerp(ink, if (ink.luminance() < .5f) Color.White else Color.Black, .28f)
                drawText(
                    layout,
                    brush = Brush.horizontalGradient(listOf(ink, highlight, ink), start, start + width),
                    topLeft = origin,
                    alpha = opacity.value
                )
            }
        }
    }
}

@Composable
private fun rememberLabelCapHeights(labels: List<String>, style: TextStyle, density: Density): Map<String, Int> {
    val typeface = LocalFontFamilyResolver.current.resolve(
        style.fontFamily, style.fontWeight ?: FontWeight.Normal,
        style.fontStyle ?: FontStyle.Normal, style.fontSynthesis ?: FontSynthesis.All
    ).value as? Typeface ?: Typeface.DEFAULT
    val fontPx = with(density) { style.fontSize.toPx() }
    return remember(labels, typeface, fontPx, style.fontFeatureSettings) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = fontPx
            fontFeatureSettings = style.fontFeatureSettings
        }
        labels.associateWith { line ->
            val first = line.firstOrNull { it.isLetter() }?.toString() ?: "H"
            val bounds = Rect()
            paint.getTextBounds(first, 0, first.length, bounds)
            (-bounds.top).coerceAtLeast(1)
        }
    }
}

@Composable
private fun rememberStatusSweep(
    pending: Boolean,
    shown: String,
    label: String,
    scale: Float
): androidx.compose.runtime.State<Float>? =
    if (pending && shown == label && scale > 0f) {
        rememberInfiniteTransition(label = "router-status-pending").animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
            label = "router-status-sweep"
        )
    } else {
        null
    }
