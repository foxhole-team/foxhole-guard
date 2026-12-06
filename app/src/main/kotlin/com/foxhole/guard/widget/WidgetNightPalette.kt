package com.foxhole.guard.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.glance.ImageProvider
import com.foxhole.core.model.WidgetKindAppearance
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.cliMonochromeColors
import com.foxhole.guard.ui.cli.components.LocalCliMonochromeFlags

internal val LocalWidgetNight = staticCompositionLocalOf { false }

internal fun widgetLogo(night: Boolean, original: Int): Int =
    if (night) R.drawable.fox_mark_night else original

internal fun widgetLogoImage(context: Context, night: Boolean, original: Int): ImageProvider =
    if (night) ImageProvider(nightWidgetFoxBitmap(context)) else ImageProvider(original)

internal fun nightWidgetFoxBitmap(context: Context): Bitmap = NightWidgetFox.bitmap(context)

private object NightWidgetFox {
    private var cached: Bitmap? = null

    @Synchronized
    fun bitmap(context: Context): Bitmap {
        cached?.let { return it }
        return requireNotNull(
            BitmapFactory.decodeResource(context.resources, R.drawable.fox_mark_night)
        ).also { cached = it }
    }
}

internal fun widgetInk(color: Color, night: Boolean): Color = when {
    !night || color.red == color.green && color.green == color.blue -> color
    color == WIDGET_ERROR || color == WIDGET_TOR -> Color.LightGray.copy(alpha = color.alpha)
    else -> Color.White.copy(alpha = color.alpha)
}

@Composable
internal fun widgetImageBitmap(source: Bitmap, night: Boolean): Bitmap =
    if (night) remember(source, source.generationId) { grayscaleWidgetBitmap(source) } else source

internal fun grayscaleWidgetBitmap(source: Bitmap): Bitmap =
    Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).apply {
        density = source.density
        Canvas(this).drawBitmap(
            source,
            0f,
            0f,
            Paint().apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            }
        )
    }

internal fun WidgetKindAppearance.forWidgetPreview(night: Boolean): WidgetKindAppearance =
    if (night) copy(blackBackground = true) else this

@Composable
internal fun WidgetPreviewPalette(night: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalWidgetNight provides night,
        LocalCliMonochromeFlags provides (!night && LocalCliMonochromeFlags.current),
        LocalCliColors provides if (night) nightColors else LocalCliColors.current,
        content = content,
    )
}

private val nightColors = cliMonochromeColors(light = false)
