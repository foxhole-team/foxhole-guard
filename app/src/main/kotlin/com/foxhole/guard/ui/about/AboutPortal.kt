package com.foxhole.guard.ui.about

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.io.IOException
import kotlin.math.min

private class PortalDrawing(val bitmap: Bitmap, val frame: PortalFrame)
private const val PORTAL_CLOSING_FRAME = 135

@Composable
internal fun AboutPortal(
    modifier: Modifier,
    accent: Color,
    bright: Color,
    fallback: Int,
    reduced: Boolean = aboutMotionReduced(),
    onClosing: (() -> Unit)? = null,
    allowNightToggle: Boolean = false,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val focused = LocalWindowInfo.current.isWindowFocused
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val colors = PortalColors(accent.toArgb(), bright.toArgb())
    val frames = remember(context.applicationContext, colors) { PortalFrames(context.assets, colors) }
    var elapsed by rememberSaveable { mutableLongStateOf(0L) }
    var visible by remember { mutableStateOf(false) }
    var failed by remember(frames) { mutableStateOf(false) }
    var drawing by remember { mutableStateOf<PortalDrawing?>(null) }
    LaunchedEffect(frames, focused, visible, reduced, lifecycle) {
        if (reduced) elapsed = PORTAL_ENTRANCE_MS
        if (!visible || !focused) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                playPortal(frames, elapsed, view) { time, frame ->
                    elapsed = time
                    drawing = frame
                }
            } catch (_: IOException) {
                failed = true
            }
        }
    }
    PortalClosingEffect(failed || reduced || drawing?.frame?.isClosing == true, focused, onClosing)
    val region = nightFoxGesture(modifier, allowNightToggle).clipToBounds().onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow()
        visible = bounds.width > 0f && bounds.height > 0f
    }
    if (failed || (drawing == null && reduced)) {
        Image(painterResource(fallback), contentDescription = null, modifier = region)
    } else {
        PortalCanvas(region, drawing)
    }
}

@Composable
private fun PortalClosingEffect(closing: Boolean, focused: Boolean, onClosing: (() -> Unit)?) {
    val notifyClosing by androidx.compose.runtime.rememberUpdatedState(onClosing)
    LaunchedEffect(closing, focused) {
        if (closing && focused) notifyClosing?.invoke()
    }
}

private val PortalFrame.isClosing: Boolean get() = idle || index >= PORTAL_CLOSING_FRAME

@Composable
private fun PortalCanvas(modifier: Modifier, drawing: PortalDrawing?) {
    val coat = com.foxhole.guard.ui.launcher.LocalFoxCoat.current
    val monochrome = coat.night && coat.monoFur
    val paint = remember(monochrome) {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            if (monochrome) {
                colorFilter = android.graphics.ColorMatrixColorFilter(
                    android.graphics.ColorMatrix().apply { setSaturation(0f) }
                )
            }
        }
    }
    val dest = remember { RectF() }
    val region = if (drawing?.frame?.idle == true) modifier.testTag("about-portal-poster") else modifier
    Canvas(region) {
        val image = drawing ?: return@Canvas
        val scale = min(size.width / PORTAL_WIDTH, size.height / PORTAL_HEIGHT)
        val w = PORTAL_WIDTH * scale
        val h = PORTAL_HEIGHT * scale
        dest.set(center.x - w / 2f, center.y - h / 2f, center.x + w / 2f, center.y + h / 2f)
        drawContext.canvas.nativeCanvas.drawBitmap(image.bitmap, image.frame.source, dest, paint)
    }
}

private suspend fun playPortal(
    frames: PortalFrames,
    initial: Long,
    view: View,
    show: (Long, PortalDrawing) -> Unit,
) = coroutineScope {
    val feedback = PortalHaptics(view, initial)
    try {
        playPortalFrames(frames, initial, onFirstFrame = feedback::start) { at, drawing ->
            feedback.at(at)
            show(at, drawing)
        }
    } finally {
        feedback.cancel()
    }
}

private suspend fun playPortalFrames(
    frames: PortalFrames,
    initial: Long,
    onFirstFrame: () -> Unit,
    show: (Long, PortalDrawing) -> Unit,
) = coroutineScope {
    var playhead = initial
    var key = -1
    var nextKey = -1
    var pending: Deferred<Bitmap>? = null
    var sheet: Bitmap? = null
    var previous = withFrameMillis { it }
    while (true) {
        val frame = PortalFrame.at(playhead)
        if (frame.sheetKey != key) {
            sheet = if (frame.sheetKey == nextKey) pending?.await() else null
            if (sheet == null) sheet = frames.sheet(frame)
            pending = null
            nextKey = -1
            key = frame.sheetKey
        }
        show(playhead, PortalDrawing(requireNotNull(sheet), frame))
        if (playhead == initial) onFirstFrame()
        if (frame.idle) break
        if (frame.cell >= 6 && pending == null) {
            val next = frame.nextSheet()
            nextKey = next.sheetKey
            pending = async { frames.sheet(next) }
        }
        val interval = 40L
        delay((interval - playhead % interval - 5L).coerceAtLeast(1L))
        val now = withFrameMillis { it }
        val step = (now - previous).coerceIn(1L, 100L)
        previous = now
        val after = playhead + step
        playhead = after.coerceAtMost(PORTAL_ENTRANCE_MS)
    }
}

@Composable
internal fun aboutMotionReduced(): Boolean {
    val scale = androidx.compose.runtime.rememberCoroutineScope().coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor
    return (scale ?: Settings.Global.getFloat(LocalContext.current.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)) <= 0f
}
