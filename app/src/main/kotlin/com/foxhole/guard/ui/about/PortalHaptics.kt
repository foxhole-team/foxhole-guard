package com.foxhole.guard.ui.about

import android.os.Build
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View
import com.foxhole.guard.ui.motion.MotionHapticRamp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal class PortalHaptics(private val view: View, start: Long) {
    private val duration = PORTAL_ENTRANCE_MS - start
    private val motor = view.context.getSystemService(Vibrator::class.java)
    private val wave = if (duration > 0 && Build.VERSION.SDK_INT >= 26 && motor?.hasAmplitudeControl() == true) {
        MotionHapticRamp(view, duration, amplitudeAt = { t -> portalAmplitude(start + (t * duration).toLong()) })
    } else {
        null
    }
    private var last = start

    fun start() { wave?.start() }

    fun at(time: Long) {
        val contact = duration > 0L && contacts.any { it > last && it <= time }
        val touchEnabled = view.hasWindowFocus() && view.isHapticFeedbackEnabled
        if (wave == null && contact && touchEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        last = time
    }

    fun cancel() { wave?.cancel() }

    private companion object {
        val contacts = listOf(1_830L, 3_310L, 4_640L, 6_560L)
    }
}

private fun ramp(t: Long, begin: Long, end: Long): Float {
    val p = ((t - begin).toFloat() / (end - begin)).coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}

private fun contact(t: Long, at: Long, duration: Long, strength: Float): Float {
    val distance = t - at
    return if (distance in 0L until duration) strength * (1f - ramp(t, at, at + duration)) else 0f
}

internal fun portalAmplitude(t: Long): Int {
    val opening = 6f * ramp(t, 100, 1_800) * (1f - ramp(t, 1_830, 2_040))
    val phase = (t - 2_040).coerceAtLeast(0) % 340L
    val oscillation = if (t in 2_040L..5_350L && phase < 116L) {
        2f * sin(Math.PI * phase / 116.0).toFloat()
    } else {
        0f
    }
    val close = 8f * ramp(t, 5_350, 6_560) * (1f - ramp(t, 6_560, 7_080))
    val footfall = max(contact(t, 3_310, 58, 87f), contact(t, 4_640, 62, 94f))
    return maxOf(opening, oscillation, close, footfall, contact(t, 1_830, 52, 64f)).roundToInt()
}
