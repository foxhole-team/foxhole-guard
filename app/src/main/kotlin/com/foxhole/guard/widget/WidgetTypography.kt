package com.foxhole.guard.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.layout.height
import androidx.glance.layout.width
import com.foxhole.guard.R
import com.foxhole.guard.flags.capitalLetterHeightPx
import com.foxhole.guard.flags.countryFlagSizePx
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal val LocalWidgetPixelArtEnabled = staticCompositionLocalOf { true }

@Composable
internal fun StyledWidgetText(
    context: Context,
    text: String,
    color: Color,
    fontSize: Int,
    modifier: GlanceModifier = GlanceModifier,
    uppercase: Boolean = false,
    maxWidth: Dp? = null,
) {
    val pixelArtEnabled = LocalWidgetPixelArtEnabled.current
    val displayText = if (uppercase) text.uppercase(context.resources.configuration.locales[0]) else text
    val textColor = widgetInk(color, LocalWidgetNight.current)
    val rendered = remember(
        context,
        displayText,
        textColor,
        fontSize,
        pixelArtEnabled,
        maxWidth,
        context.resources.configuration.fontScale,
        context.resources.displayMetrics.densityDpi,
    ) {
        renderStyledWidgetText(
            context = context,
            text = displayText,
            color = textColor,
            fontSizeSp = fontSize,
            pixelArtEnabled = pixelArtEnabled,
            maxWidth = maxWidth,
        )
    }
    Image(
        provider = ImageProvider(rendered.bitmap),
        contentDescription = text,
        modifier = modifier.width(rendered.width).height(rendered.height),
    )
}

internal fun styledWidgetFlagSize(
    context: Context,
    bitmap: Bitmap,
    fontSizeSp: Int,
    pixelArtEnabled: Boolean,
): DpSize {
    val font = if (pixelArtEnabled) R.font.tiny5_regular else R.font.jetbrains_mono_bold
    val paint = widgetTextPaint(context, font, Color.Transparent, fontSizeSp, pixelArtEnabled)
    val size = countryFlagSizePx(capitalLetterHeightPx(paint), bitmap.width, bitmap.height) ?: return DpSize.Zero
    val density = context.resources.displayMetrics.density
    return DpSize((size.width / density).dp, (size.height / density).dp)
}

internal fun measureStyledWidgetTextWidth(
    context: Context,
    text: String,
    fontSize: Int,
): Dp {
    val metrics = context.resources.displayMetrics
    if (text.hasArabicGlyphs()) {
        val paint = arabicWidgetPaint(context, Color.Transparent, fontSize)
        return ((ceil(paint.measureText(text)) + ceil(metrics.density) * 2) / metrics.density).dp
    }
    val pixelPaint = widgetTextPaint(context, R.font.tiny5_regular, Color.Transparent, fontSize, pixelArt = true)
    val monoPaint = widgetTextPaint(context, R.font.jetbrains_mono_bold, Color.Transparent, fontSize, pixelArt = false)
    val horizontalPadding = ceil(metrics.density).toInt().coerceAtLeast(1)
    val widthPx = ceil(widgetTextWidth(text, pixelPaint, monoPaint)).toInt() + horizontalPadding * 2
    return (widthPx / metrics.density).dp
}

internal fun measureStyledWidgetTextHeight(context: Context, fontSize: Int): Dp {
    val pixel = widgetTextPaint(context, R.font.tiny5_regular, Color.Transparent, fontSize, pixelArt = true).fontMetrics
    val mono = widgetTextPaint(
        context,
        R.font.jetbrains_mono_bold,
        Color.Transparent,
        fontSize,
        pixelArt = false
    ).fontMetrics
    return (
        ceil(max(pixel.descent, mono.descent) - min(pixel.ascent, mono.ascent)) /
            context.resources.displayMetrics.density
        ).dp
}

private data class RenderedWidgetText(
    val bitmap: Bitmap,
    val width: Dp,
    val height: Dp,
)

private fun renderStyledWidgetText(
    context: Context,
    text: String,
    color: Color,
    fontSizeSp: Int,
    pixelArtEnabled: Boolean,
    maxWidth: Dp?,
): RenderedWidgetText {
    if (text.hasArabicGlyphs()) return renderArabicWidgetText(context, text, color, fontSizeSp, maxWidth)
    val metrics = context.resources.displayMetrics
    val pixelPaint = widgetTextPaint(context, R.font.tiny5_regular, color, fontSizeSp, pixelArt = true)
    val monoPaint = widgetTextPaint(context, R.font.jetbrains_mono_bold, color, fontSizeSp, pixelArt = false)
    val horizontalPadding = ceil(metrics.density).toInt().coerceAtLeast(1)
    val maximumTextWidthPx = maxWidth
        ?.let { width -> (width.value * metrics.density).toInt() - horizontalPadding * 2 }
        ?.coerceAtLeast(1)
    val fittedText = fitWidgetText(text, pixelPaint, monoPaint, maximumTextWidthPx)
    val pixelMetrics = pixelPaint.fontMetrics
    val monoMetrics = monoPaint.fontMetrics
    val ascent = min(pixelMetrics.ascent, monoMetrics.ascent)
    val descent = max(pixelMetrics.descent, monoMetrics.descent)
    val measuredWidth = max(pixelPaint.measureText(fittedText), monoPaint.measureText(fittedText))
    val widthPx = (ceil(measuredWidth).toInt() + horizontalPadding * 2)
        .let { width ->
            maxWidth
                ?.let { limit -> min(width, (limit.value * metrics.density).toInt()) }
                ?: width
        }
        .coerceAtLeast(1)
    val heightPx = ceil(descent - ascent).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888).apply {
        density = metrics.densityDpi
    }
    val activePaint = if (pixelArtEnabled) pixelPaint else monoPaint
    Canvas(bitmap).drawText(fittedText, horizontalPadding.toFloat(), -ascent, activePaint)
    return RenderedWidgetText(
        bitmap = bitmap,
        width = (widthPx / metrics.density).dp,
        height = (heightPx / metrics.density).dp,
    )
}

private fun widgetTextPaint(
    context: Context,
    fontRes: Int,
    color: Color,
    fontSizeSp: Int,
    pixelArt: Boolean,
): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ResourcesCompat.getFont(context, fontRes) ?: Typeface.MONOSPACE
        textSize = fontSizeSp * context.resources.displayMetrics.density *
            context.resources.configuration.fontScale
        this.color = color.toArgb()
        isDither = true
        isSubpixelText = !pixelArt
    }

private fun fitWidgetText(
    text: String,
    firstPaint: Paint,
    secondPaint: Paint,
    maximumWidthPx: Int?,
): String {
    if (maximumWidthPx == null || widgetTextWidth(text, firstPaint, secondPaint) <= maximumWidthPx) {
        return text
    }
    val ellipsis = "…"
    if (widgetTextWidth(ellipsis, firstPaint, secondPaint) > maximumWidthPx) return ""
    var low = 0
    var high = text.length
    while (low < high) {
        val candidateLength = (low + high + 1) / 2
        val candidate = text.take(candidateLength).trimEnd() + ellipsis
        if (widgetTextWidth(candidate, firstPaint, secondPaint) <= maximumWidthPx) {
            low = candidateLength
        } else {
            high = candidateLength - 1
        }
    }
    return text.take(low).trimEnd() + ellipsis
}

private fun widgetTextWidth(text: String, firstPaint: Paint, secondPaint: Paint): Float =
    max(firstPaint.measureText(text), secondPaint.measureText(text))

private fun String.hasArabicGlyphs(): Boolean = any {
    it in '\u0600'..'\u06ff' || it in '\u0750'..'\u077f' || it in '\u08a0'..'\u08ff'
}

private fun arabicWidgetPaint(context: Context, color: Color, fontSizeSp: Int): TextPaint =
    TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textSize = fontSizeSp * context.resources.displayMetrics.density * context.resources.configuration.fontScale
        this.color = color.toArgb()
        isSubpixelText = true
    }

private fun renderArabicWidgetText(
    context: Context,
    text: String,
    color: Color,
    fontSizeSp: Int,
    maxWidth: Dp?,
): RenderedWidgetText {
    val metrics = context.resources.displayMetrics
    val paint = arabicWidgetPaint(context, color, fontSizeSp)
    val padding = ceil(metrics.density).toInt().coerceAtLeast(1)
    val width = (ceil(paint.measureText(text)).toInt() + padding * 2)
        .coerceAtMost(maxWidth?.let { (it.value * metrics.density).toInt() } ?: Int.MAX_VALUE)
        .coerceAtLeast(padding * 2 + 1)
    // StaticLayout shapes joined glyphs and resolves mixed Arabic/Latin runs before drawing.
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width - padding * 2)
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_RTL)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setIncludePad(true)
        .setMaxLines(1)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
    val bitmap = Bitmap.createBitmap(width, layout.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        .apply { density = metrics.densityDpi }
    val canvas = Canvas(bitmap)
    canvas.translate(padding.toFloat(), 0f)
    layout.draw(canvas)
    return RenderedWidgetText(bitmap, (width / metrics.density).dp, (bitmap.height / metrics.density).dp)
}
