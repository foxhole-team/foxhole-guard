package com.foxhole.guard.ui.about

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import com.foxhole.guard.ui.motion.MotionHapticRamp

@Composable
internal fun LicenseHold(content: @Composable (Modifier) -> Unit) {
    val platform = LocalViewConfiguration.current
    val hold = remember(platform) {
        object : ViewConfiguration by platform {
            override val longPressTimeoutMillis = 1_000L
        }
    }
    val view = LocalView.current
    val feedback = Modifier.pointerInput(view, hold) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val ramp = MotionHapticRamp(view, hold.longPressTimeoutMillis, amplitudeAt = { (4 + 38 * it).toInt() })
            ramp.start()
            try {
                waitForUpOrCancellation()
            } finally {
                ramp.cancel()
            }
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides hold) { content(feedback) }
}
