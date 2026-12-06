package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

@Composable
internal fun RouterArtworkFrame(
    modifier: Modifier,
    reserveRadioSpace: Boolean = true,
    scene: @Composable (Modifier) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Allow for raised antennas and tilt at the default full-width framing.
        val aspect = if (reserveRadioSpace) 1.235f else 1.55f
        val height = minOf(maxWidth / aspect, maxHeight)
        scene(Modifier.fillMaxWidth().height(height).testTag("router-management-vector"))
    }
}
