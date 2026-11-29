package com.foxhole.guard.ui.cli.home

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.roundToInt

internal fun SemanticsNodeInteraction.displayedPixels(): PixelMap {
    if (Build.VERSION.SDK_INT >= 26) return captureToImage().toPixelMap()
    // PixelCopy's Window overload is unavailable on Android 7.
    val node = fetchSemanticsNode()
    val screen = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
    val bounds = node.positionOnScreen
    return try {
        val crop = Bitmap.createBitmap(screen, bounds.x.roundToInt(), bounds.y.roundToInt(), node.size.width, node.size.height)
        try { crop.asImageBitmap().toPixelMap() } finally { if (crop !== screen) crop.recycle() }
    } finally { screen.recycle() }
}
