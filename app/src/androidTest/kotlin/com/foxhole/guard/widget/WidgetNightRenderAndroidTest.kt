package com.foxhole.guard.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.preferencesOf
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.IpInfo
import com.foxhole.core.model.Settings
import com.foxhole.core.model.WidgetKindAppearance
import com.foxhole.guard.R
import com.foxhole.guard.core.data.WebAppEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

@OptIn(ExperimentalGlanceRemoteViewsApi::class)
class WidgetNightRenderAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val size = DpSize(310.dp, 345.dp)
    private val defaults = WidgetKindAppearance(blackBackground = true, alphaPercent = 80)
    private val prefs = preferencesOf(WIDGET_BG_BLACK_KEY to false, WIDGET_ALPHA_KEY to 37, WIDGET_OUTLINE_KEY to true)
    private val sampleIcon = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }

    @Test fun nightWidgetsUseConfiguredBackgroundOpacityAndRestoreDayColors() = runBlocking {
        val day = widgetBackground(prefs, defaults)
        for (kind in Kind.entries) {
            val night = render(kind, true)
            assertTrue("$kind retains colored pixels: $night", night.otherColored < 4)
            if (kind == Kind.SIMPLE || kind == Kind.EXPANDED) {
                assertTrue("$kind country flag must stay colored in Night: $night", night.flagRed > 0 && night.flagBlue > 0)
            }
            assertTrue("$kind has no black surface or no visible content: $night", night.blackAtExpectedAlpha > night.total / 3 && night.light > 40)
            val restored = render(kind, false)
            assertTrue("$kind lost its normal colors: $restored", restored.otherColored > 16)
            if (kind == Kind.SIMPLE || kind == Kind.EXPANDED) {
                assertTrue("$kind did not restore flag colors: $restored", restored.flagRed > 0 && restored.flagBlue > 0)
            }
        }
        assertEquals(day, widgetBackground(prefs, defaults, night = false))
        assertEquals(37, prefs[WIDGET_ALPHA_KEY])
        assertEquals(false, prefs[WIDGET_BG_BLACK_KEY])
        assertEquals(true, prefs[WIDGET_OUTLINE_KEY])
        assertEquals(Color.RED, sampleIcon.getPixel(0, 0))
    }

    @Test fun outlinedStatusRestoresItsDayPaletteOnTheSameView() = runBlocking {
        val composer = GlanceRemoteViews()
        val day = widgetViews(Kind.SIMPLE, false, composer, i2pConnected = false)
        val night = widgetViews(Kind.SIMPLE, true, composer, i2pConnected = false)
        instrumentation.runOnMainSync {
            val root = day.apply(context, FrameLayout(context))
            val w = (size.width.value * context.resources.displayMetrics.density).roundToInt()
            val h = (size.height.value * context.resources.displayMetrics.density).roundToInt()
            for (isNight in listOf(false, true, false)) {
                (if (isNight) night else day).reapply(context, root)
                root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, w, h)
                assertTrue(root.findViewById<android.widget.ImageView>(R.id.widget_split_device_image) == null)
                val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    root.draw(Canvas(frame))
                    val border = (0 until h).flatMap { y -> (0 until (12 * context.resources.displayMetrics.density).roundToInt()).map { x -> frame.getPixel(x, y) } }
                    val green = border.count { Color.alpha(it) > 160 && Color.green(it) > Color.red(it) + 24 &&
                        Color.green(it) > Color.blue(it) + 40 }
                    if (isNight) assertEquals(0, green) else assertTrue("Normal dashed border must regain its original green", green > 4)
                } finally { frame.recycle() }
            }
        }
    }

    private suspend fun widgetViews(kind: Kind, night: Boolean, composer: GlanceRemoteViews = GlanceRemoteViews(),
        i2pConnected: Boolean = true): android.widget.RemoteViews {
        val ip = IpInfo("203.0.113.9", countryCode = "NL", countryName = "Netherlands", city = "Amsterdam",
            isp = null, fetchedAt = 1L)
        val presentation = statusWidgetPresentation(
            ConnectionSnapshot(state = ConnectionState.CONNECTED, profileId = 1L, torActive = true),
            Settings(), ip, ip, i2pConnected = i2pConnected, deviceIpInfo = ip,
        )
        val background = widgetBackground(prefs, defaults, night)
        val app = WebAppEntity(1L, "https://example.test", "Example", null, 0, badgeCount = 3, createdAtMs = 1)
        return composer.compose(context, size) {
            CompositionLocalProvider(LocalWidgetNight provides night) {
                when (kind) {
                    Kind.SIMPLE, Kind.EXPANDED -> StatusWidgetContent(context, presentation, background, true,
                        if (kind == Kind.SIMPLE) StatusWidgetLayoutMode.SIMPLE else StatusWidgetLayoutMode.EXPANDED,
                        expanded = true, refreshPhase = StatusWidgetRefreshPhase.IDLE, refreshFrame = 0)
                    Kind.WEB -> WebAppsWidgetContent(context, listOf(app, app.copy(id = 2, name = "Fallback")),
                        mapOf(1L to sampleIcon), background, outlined = true, compact = false)
                    Kind.FOX -> FoxStatusWidgetContent(context, R.drawable.ic_launcher_openwrt, night)
                }
            }
        }.remoteViews
    }

    private suspend fun render(kind: Kind, night: Boolean): PixelCounts {
        val views = widgetViews(kind, night)
        val density = context.resources.displayMetrics.density
        val width = (size.width.value * density).roundToInt()
        val height = (size.height.value * density).roundToInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val flagBounds = mutableListOf<Rect>()
        try {
            instrumentation.runOnMainSync {
                val parent = FrameLayout(context)
                val root = views.apply(context, parent)
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, width, height)
                root.draw(Canvas(bitmap))
                fun visit(view: View) {
                    if (view.contentDescription?.toString() == "NL" && view !== root && root is ViewGroup) {
                        val bounds = Rect(0, 0, view.width, view.height)
                        root.offsetDescendantRectToMyCoords(view, bounds)
                        flagBounds.add(bounds)
                    }
                    if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                }
                visit(root)
            }
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val surfaceAlpha = if (kind == Kind.FOX) 255 else (requireNotNull(prefs[WIDGET_ALPHA_KEY]) * 255 / 100f).roundToInt()
            var blackAtExpectedAlpha = 0
            var light = 0
            var otherColored = 0
            var flagColored = 0
            var flagRed = 0
            var flagBlue = 0
            for ((index, pixel) in pixels.withIndex()) {
                if (Color.alpha(pixel) < 32) continue
                val min = minOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
                val max = maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
                if (max - min > 6) {
                    if (flagBounds.none { it.contains(index % width, index / width) }) otherColored++
                    else {
                        flagColored++
                        if (Color.red(pixel) > Color.blue(pixel) + 30) flagRed++
                        else if (Color.blue(pixel) > Color.red(pixel) + 30) flagBlue++
                    }
                }
                if (max <= 5 && kotlin.math.abs(Color.alpha(pixel) - surfaceAlpha) <= 1) blackAtExpectedAlpha++
                if (min >= 110) light++
            }
            return PixelCounts(pixels.size, blackAtExpectedAlpha, light, otherColored, flagColored, flagRed, flagBlue)
        } finally {
            bitmap.recycle()
        }
    }

    private enum class Kind { SIMPLE, EXPANDED, WEB, FOX }
    private data class PixelCounts(val total: Int, val blackAtExpectedAlpha: Int, val light: Int, val otherColored: Int,
        val flagColored: Int, val flagRed: Int, val flagBlue: Int)
}
