package com.foxhole.guard.widget

import android.Manifest
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.ImageView
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.core.model.ThemeMode
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.R
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

@SdkSuppress(minSdkVersion = 29)
class GuardBoundWidgetThemeAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val sizeX = 320
    private val sizeY = 210
    private data class Delivery(val sequence: Long, val views: RemoteViews)
    private class RecordingView(context: Context) : AppWidgetHostView(context) {
        @Volatile var latest: Delivery? = null
        override fun updateAppWidget(remoteViews: RemoteViews?) {
            super.updateAppWidget(remoteViews)
            if (remoteViews != null) latest = Delivery((latest?.sequence ?: 0L) + 1, remoteViews)
        }
    }

    @Test fun placedStatusFoxAndWebAppsReceiveGlobalNightAndRestoreDayWithoutRebinding() = runBlocking {
        org.junit.Assume.assumeTrue("Requires the isolated review package",
            context.packageName in setOf("com.foxhole.guard.reviewhelp1120.debug", "com.foxhole.guard.reviewactivity1121.debug"))
        val app = context.applicationContext as FoxholeApplication
        val repository = app.appGraph.settingsRepository
        val original = repository.current().ui
        val originals = listOf(StatusWidgetReceiver::class.java, FoxStatusWidgetReceiver::class.java,
            WebAppsWidgetReceiver::class.java).map { ComponentName(context, it) }
        val manager = AppWidgetManager.getInstance(context)
        val before = originals.associateWith { manager.getAppWidgetIds(it).toSet() }
        val host = object : AppWidgetHost(context, 0x46480000 or (android.os.Process.myPid() and 0xffff)) {
            override fun onCreateView(ctx: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo): AppWidgetHostView =
                RecordingView(ctx)
        }
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, sizeX)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, sizeX)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, sizeY)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, sizeY)
            if (Build.VERSION.SDK_INT >= 31) putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES,
                arrayListOf(SizeF(sizeX.toFloat(), sizeY.toFloat())))
        }
        val allocated = mutableListOf<Int>()
        val views = linkedMapOf<ComponentName, RecordingView>()
        try {
            repository.updateThemeMode(ThemeMode.DARK)
            host.startListening()
            instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.BIND_APPWIDGET)
            try {
                for (provider in originals) {
                    val id = host.allocateAppWidgetId()
                    allocated.add(id)
                    check(manager.bindAppWidgetIdIfAllowed(id, provider, options)) { "QA widget bind unavailable: ${provider.shortClassName}" }
                    val info = requireNotNull(manager.getAppWidgetInfo(id))
                    instrumentation.runOnMainSync { views[provider] = host.createView(context, id, info) as RecordingView }
                }
            } finally {
                instrumentation.uiAutomation.dropShellPermissionIdentity()
            }

            awaitTheme(views, night = false, after = emptyMap())
            for (mode in listOf(ThemeMode.OLED, ThemeMode.DARK)) {
                val beforeSelection = views.mapValues { (_, hostView) -> hostView.latest?.sequence ?: 0L }
                repository.updateThemeMode(mode)
                awaitTheme(views, night = mode == ThemeMode.OLED, after = beforeSelection)
            }
        } finally {
            try {
                host.stopListening()
            } finally {
                allocated.forEach(host::deleteAppWidgetId)
                repository.update { current -> current.copy(ui = current.ui.copy(
                    themeMode = original.themeMode, panelAppearance = original.panelAppearance)) }
            }
        }
        assertEquals(before, originals.associateWith { manager.getAppWidgetIds(it).toSet() })
    }

    @Test fun allThreeNightPickerPreviewsInflateWithTheNightSurfaceAndVisibleForeground() {
        for (provider in listOf(StatusWidgetReceiver::class.java, FoxStatusWidgetReceiver::class.java,
            WebAppsWidgetReceiver::class.java)) {
            val remote = requireNotNull(nightWidgetPickerPreview(context, ComponentName(context, provider)))
            val sample = pixels(remote)
            assertTrue("$provider picker: $sample", sample.black > sample.total / 3 &&
                sample.otherColor < 4 && sample.light > 40)
        }
    }

    private suspend fun awaitTheme(views: Map<ComponentName, RecordingView>, night: Boolean,
        after: Map<ComponentName, Long>) {
        val matched = mutableSetOf<ComponentName>()
        val last = after.toMutableMap()
        val samples = mutableMapOf<String, Sample>()
        val complete = withTimeoutOrNull(60_000) {
            while (matched.size != views.size) {
                for ((provider, hostView) in views) {
                    val delivery = hostView.latest ?: continue
                    if (provider in matched || delivery.sequence <= (last[provider] ?: 0L)) continue
                    last[provider] = delivery.sequence
                    val fox = provider.className == FoxStatusWidgetReceiver::class.java.name
                    val sample = pixels(delivery.views, inspectFox = fox, hosted = hostView)
                    samples[provider.shortClassName] = sample
                    val visible = when {
                        night -> sample.black > sample.total / 3 && sample.light > 40 && sample.otherColor < 4 &&
                            (!fox || nightFox in sample.images)
                        fox -> sample.transparent > sample.total / 3 && sample.light > 40 && dayFox in sample.images
                        else -> sample.otherColor > 16
                    }
                    if (visible) matched.add(provider)
                }
                if (matched.size != views.size) delay(120)
            }
            true
        }
        assertTrue("night=$night after=$after last=$last delivered=${matched.map { it.shortClassName }} samples=$samples", complete == true)
    }

    private val dayFox by lazy { fingerprint(requireNotNull(context.getDrawable(R.drawable.ic_launcher_openwrt))) }
    private val nightFox by lazy {
        fingerprint(android.graphics.drawable.BitmapDrawable(context.resources, nightWidgetFoxBitmap(context)))
    }

    private fun fingerprint(drawable: Drawable): String {
        val previous = Rect(drawable.bounds)
        val side = 64
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        try {
            drawable.setBounds(0, 0, side, side)
            drawable.draw(Canvas(bitmap))
            val pixels = IntArray(side * side)
            bitmap.getPixels(pixels, 0, side, 0, 0, side, side)
            val bytes = ByteBuffer.allocate(pixels.size * Int.SIZE_BYTES)
            bytes.asIntBuffer().put(pixels)
            return MessageDigest.getInstance("SHA-256").digest(bytes.array()).joinToString("") { "%02x".format(it) }
        } finally {
            drawable.bounds = previous
            bitmap.recycle()
        }
    }

    private fun pixels(remote: RemoteViews, inspectFox: Boolean = false, hosted: RecordingView? = null): Sample {
        val density = context.resources.displayMetrics.density
        val w = (sizeX * density).roundToInt()
        val h = (sizeY * density).roundToInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val flags = mutableListOf<Rect>()
        val images = mutableSetOf<String>()
        try {
            instrumentation.runOnMainSync {
                val view = hosted ?: remote.apply(context, FrameLayout(context))
                view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, w, h)
                view.draw(Canvas(bitmap))
                fun visit(child: View) {
                    val desc = child.contentDescription?.toString().orEmpty()
                    if (inspectFox && child is ImageView && child.visibility == View.VISIBLE && child.width > 0 && child.height > 0) {
                        child.drawable?.let { images += fingerprint(it) }
                    }
                    if (child !== view && view is ViewGroup && desc.length == 2 && desc.all { it in 'A'..'Z' }) {
                        val r = Rect(0, 0, child.width, child.height)
                        view.offsetDescendantRectToMyCoords(child, r)
                        flags.add(r)
                    }
                    if (child is ViewGroup) for (i in 0 until child.childCount) visit(child.getChildAt(i))
                }
                visit(view)
            }
            val row = IntArray(w)
            var black = 0
            var light = 0
            var colored = 0
            var transparent = 0
            for (y in 0 until h step 2) {
                bitmap.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w step 2) {
                    val pixel = row[x]
                    if (Color.alpha(pixel) < 32) {
                        transparent++
                        continue
                    }
                    val min = minOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
                    val max = maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
                    if (min > 110) light++
                    if (max < 5 && Color.alpha(pixel) == 255) black++
                    if (max - min > 6 && flags.none { it.contains(x, y) }) colored++
                }
            }
            return Sample((w + 1) / 2 * ((h + 1) / 2), black, light, colored, transparent, images)
        } finally {
            bitmap.recycle()
        }
    }

    private data class Sample(val total: Int, val black: Int, val light: Int, val otherColor: Int,
        val transparent: Int, val images: Set<String>)
}
