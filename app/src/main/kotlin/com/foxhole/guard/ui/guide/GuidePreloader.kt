package com.foxhole.guard.ui.guide

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.foxhole.guard.R
import com.foxhole.guard.ui.about.aboutMotionReduced
import com.foxhole.guard.ui.launcher.foxCoatPainter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private data class LoaderColors(val bg: Color, val ink: Color, val accent: Color, val muted: Color, val border: Color)

private val wordmarkFont = FontFamily(Font(R.font.tiny5_regular))
private val labelFont = FontFamily(Font(R.font.guide_jetbrains_regular))
private val emblemEasing = CubicBezierEasing(.18f, .72f, .20f, 1f)
private val passEasing = CubicBezierEasing(.22f, .61f, .36f, 1f)

// Percent coordinates and half-pixel diameters from the Guide startup constellation.
private val stars = intArrayOf(
    7, 17, 2, 13, 32, 3, 5, 72, 2, 11, 91, 2, 22, 9, 2,
    18, 52, 4, 24, 66, 2, 30, 29, 2, 35, 14, 2, 37, 82, 3,
    27, 92, 2, 44, 5, 2, 48, 22, 2, 53, 13, 3, 59, 37, 2,
    63, 6, 2, 69, 25, 4, 76, 12, 2, 88, 23, 2, 95, 9, 2,
    93, 42, 2, 83, 51, 3, 74, 73, 2, 91, 83, 3, 81, 94, 2,
    65, 88, 2, 56, 76, 2, 49, 94, 3, 40, 65, 2, 29, 44, 2,
    4, 47, 3, 96, 65, 2, 16, 79, 3, 58, 59, 2, 72, 44, 2,
    44, 48, 2,
)

@Composable
internal fun GuidePreloader(offline: Boolean, modifier: Modifier = Modifier, loadError: Boolean = false) {
    val theme = com.foxhole.guard.ui.cli.LocalCliColors.current
    val colors = LoaderColors(theme.bg, theme.fg, theme.accent, theme.dim, theme.border)
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val animate = !aboutMotionReduced() && LocalWindowInfo.current.isWindowFocused && life.isAtLeast(Lifecycle.State.RESUMED)
    val stateTitle = when {
        offline -> R.string.guide_device_offline
        loadError -> R.string.guide_load_error
        else -> R.string.router_loader_data
    }
    val locale = LocalConfiguration.current.locales[0]
    val sky = if (animate) {
        rememberInfiniteTransition(label = "guide-sky").animateFloat(
            0f,
            16f,
            infiniteRepeatable(tween(16_000, easing = LinearEasing)),
            label = "twinkle"
        )
    } else {
        null
    }
    BoxWithConstraints(modifier.fillMaxSize().background(colors.bg).guideSky(colors, sky)) {
        val emblem = minOf(186.dp, maxWidth * .65f, maxHeight * .48f)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .offset(y = (-8).dp).padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            GuideEmblem(emblem, animate, colors)
            Spacer(Modifier.height(24.dp))
            Text(
                "FOXHOLE",
                color = colors.ink,
                style = TextStyle(
                    fontFamily = if (com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled.current) wordmarkFont else labelFont,
                    fontSize = 32.sp,
                    lineHeight = 38.sp,
                    letterSpacing = 2.24.sp
                )
            )
            Spacer(Modifier.height(18.dp))
            Column(
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    stringResource(stateTitle).uppercase(locale),
                    color = colors.muted,
                    textAlign = TextAlign.Center,
                    style = TextStyle(
                        fontFamily = labelFont,
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                        letterSpacing = 2.64.sp
                    )
                )
                Spacer(Modifier.height(15.dp))
                if (offline) {
                    Text(
                        stringResource(R.string.guide_offline_detail),
                        color = colors.ink,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                }
            }
            if (!offline && !loadError) GuideLoadingTrack(animate, colors)
        }
    }
}

private fun Modifier.guideSky(colors: LoaderColors, clock: State<Float>?): Modifier = drawWithCache {
    val first = Offset(size.width * .5f, size.height * .43f)
    val second = Offset(size.width * .79f, size.height * .76f)
    val glow = Brush.radialGradient(
        listOf(colors.accent.copy(alpha = .12f), Color.Transparent),
        first,
        (size.maxDimension * .43f).coerceAtLeast(1f)
    )
    val haze = Brush.radialGradient(
        listOf(colors.muted.copy(alpha = .05f), Color.Transparent),
        second,
        (size.maxDimension * .36f).coerceAtLeast(1f)
    )
    onDrawBehind {
        drawRect(glow)
        drawRect(haze)
        for (i in stars.indices step 3) {
            val radius = (stars[i + 2] * .25f).dp.toPx()
            val point = Offset(size.width * stars[i] / 100f, size.height * stars[i + 1] / 100f)
            val index = i / 3
            if (index % 4 == 3 && clock != null) {
                val alpha = .465f - .185f * cos((clock.value + index % 10) * PI / 8).toFloat()
                drawCircle(colors.ink.copy(alpha = .10f * alpha), radius + 2.dp.toPx(), point)
                drawCircle(colors.muted.copy(alpha = alpha), radius, point)
            } else {
                drawCircle(colors.muted.copy(alpha = .46f), radius, point)
            }
        }
    }
}

@Composable
private fun GuideEmblem(size: Dp, animate: Boolean, colors: LoaderColors) {
    val motion = if (animate) rememberInfiniteTransition(label = "guide-orbits") else null
    val inner = motion?.animateFloat(0f, 1f, infiniteRepeatable(tween(8_000, easing = LinearEasing)), label = "inner")
    val outer = motion?.animateFloat(0f, -1f, infiniteRepeatable(tween(15_000, easing = LinearEasing)), label = "outer")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.requiredSize(size * (216f / 186f))) {
            val scale = this.size.minDimension / 216f
            drawOrbit(84.5f * scale, inner?.value ?: 0f, 2.5f * scale, colors, 1f)
            drawOrbit(107.5f * scale, outer?.value ?: 0f, 1.5f * scale, colors, .55f)
        }
        GuideMark(size * (112f / 186f), animate)
    }
}

@Composable
private fun GuideMark(size: Dp, animate: Boolean) {
    val opacity = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(animate) {
        if (animate) opacity.animateTo(1f, tween(600, easing = emblemEasing)) else opacity.snapTo(1f)
    }
    val fox = foxCoatPainter()
    Box(
        Modifier.size(size).graphicsLayer {
            alpha = opacity.value
            scaleX = .92f + .08f * opacity.value
            scaleY = scaleX
        }
    ) {
        Image(
            fox,
            null,
            Modifier.fillMaxSize().offset(y = 10.dp).blur(26.dp, BlurredEdgeTreatment.Unbounded),
            colorFilter = ColorFilter.tint(Color.Black.copy(alpha = .13f))
        )
        Image(fox, null, Modifier.fillMaxSize())
    }
}

private fun DrawScope.drawOrbit(radius: Float, fraction: Float, dot: Float, colors: LoaderColors, opacity: Float) {
    drawCircle(colors.muted.copy(alpha = if (opacity == 1f) .18f else .08f), radius, style = Stroke(1.dp.toPx()))
    val angle = (fraction * 2 - .5) * PI
    val point = center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
    val shine = Brush.radialGradient(
        listOf(colors.accent.copy(alpha = .23f * opacity), Color.Transparent),
        point,
        (dot * 4).coerceAtLeast(1f)
    )
    drawCircle(shine, dot * 4, point)
    drawCircle(colors.accent.copy(alpha = opacity), dot, point)
}

@Composable
private fun GuideLoadingTrack(animate: Boolean, colors: LoaderColors) {
    val position = if (animate) {
        rememberInfiniteTransition(label = "guide-track").animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(1_200, easing = passEasing)),
            label = "pass"
        )
    } else {
        null
    }
    Canvas(Modifier.size(116.dp, 2.dp).clip(CircleShape)) {
        drawRect(colors.border)
        if (position == null) {
            drawRect(colors.accent.copy(alpha = .6f))
        } else {
            val width = size.width * .45f
            val x = width * (-1.05f + 4.3f * position.value)
            drawRect(colors.accent, Offset(x, 0f), Size(width, size.height))
        }
    }
}
