package com.foxhole.guard.ui.motion

import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import java.lang.ref.WeakReference
import kotlin.math.ceil
import kotlin.math.roundToInt

/** One continuous touch waveform, with accents at the visual detents. Called on the UI thread. */
internal class MotionHapticRamp(
    private val view: View,
    private val durationMillis: Long,
    private val detents: List<Float> = emptyList(),
    private val amplitudeAt: ((Float) -> Int)? = null,
) {
    private val motor = view.context.getSystemService(Vibrator::class.java)

    fun start() {
        if (durationMillis <= 0L || !view.isHapticFeedbackEnabled || !view.hasWindowFocus()) return
        val settings = view.context.contentResolver
        if (Settings.System.getInt(settings, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0 ||
            Settings.Global.getFloat(settings, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        ) {
            return
        }
        val vibrator = motor ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT < 26 || !vibrator.hasAmplitudeControl()) {
            if (amplitudeAt == null) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            } else if (detents.isNotEmpty()) {
                val pulses = binaryContactPattern(durationMillis, detents)
                active?.get()?.cancel()
                vibrator.vibrate(pulses, -1)
                active = WeakReference(this)
            }
            return
        }
        val sampleMillis = if (detents.isEmpty()) 16.0 else 8.0
        val count = ceil(durationMillis / sampleMillis).toInt()
        val times = LongArray(count) { i -> (i + 1L) * durationMillis / count - i * durationMillis / count }
        val amplitudes = IntArray(count) { i ->
            val fraction = (i + .5f) / count
            amplitudeAt?.invoke(fraction) ?: amplitude(fraction)
        }
        active?.get()?.cancel()
        val effect = VibrationEffect.createWaveform(times, amplitudes, -1)
        val usage = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build()
        vibrator.vibrate(effect, usage)
        active = WeakReference(this)
    }

    private fun binaryContactPattern(duration: Long, times: List<Float>): LongArray {
        var end = 0L
        return LongArray(times.size * 2) { index ->
            if (index % 2 == 0) {
                val start = (duration * times[index / 2]).toLong().coerceAtLeast(end)
                (start - end).also { end = start }
            } else {
                val length = minOf(12L, duration - end).coerceAtLeast(1L)
                end += length
                length
            }
        }
    }

    private fun amplitude(t: Float): Int {
        val previous = detents.lastOrNull { it <= t } ?: 0f
        val next = detents.firstOrNull { it > t } ?: 1f
        val ramp = ((t - previous) / (next - previous).coerceAtLeast(.001f)).coerceIn(0f, 1f)
        val accent = if (previous > 0f) (1f - (t - previous) * durationMillis / 32f).coerceAtLeast(0f) else 0f
        return (18f + 40f * ramp + 50f * accent).roundToInt()
    }

    fun cancel() {
        if (active?.get() === this) {
            active = null
            motor?.cancel()
        }
    }

    private companion object {
        // A cancelled entrance must not stop the new exit waveform.
        var active: WeakReference<MotionHapticRamp>? = null
    }
}
