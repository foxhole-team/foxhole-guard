package com.foxhole.guard.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Process
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.foxhole.guard.R
import kotlinx.coroutines.CancellationException

// Address launcher-owned instances directly, including widgets placed before the current process started.
internal suspend fun refreshPlacedWidgets(context: Context, night: Boolean) {
    updateQuickConnectWidgets(context)
    val platform = AppWidgetManager.getInstance(context)
    if (Build.VERSION.SDK_INT >= 35) {
        try {
            updatePickerPreviews(context, platform, night)
        } catch (failure: RuntimeException) {
            Log.w("GuardWidgets", "Picker preview update failed: " + failure.javaClass.simpleName)
        }
    }
    val glance = GlanceAppWidgetManager(context)
    for ((receiver, widget) in listOf(
        StatusWidgetReceiver::class.java to StatusWidget(),
        FoxStatusWidgetReceiver::class.java to FoxStatusWidget(),
        WebAppsWidgetReceiver::class.java to WebAppsWidget(),
    )) {
        for (id in platform.getAppWidgetIds(ComponentName(context, receiver))) {
            try {
                widget.update(context, glance.getGlanceIdBy(id))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("GuardWidgets", "Widget refresh failed: " + failure.javaClass.simpleName)
            }
        }
    }
}

@RequiresApi(35)
private fun updatePickerPreviews(context: Context, manager: AppWidgetManager, night: Boolean) {
    for (info in manager.getInstalledProvidersForPackage(context.packageName, Process.myUserHandle())) {
        val preview = nightWidgetPickerPreview(context, info.provider) ?: continue
        val published = info.generatedPreviewCategories and WIDGET_CATEGORY_HOME_SCREEN != 0
        if (night && !published) manager.setWidgetPreview(info.provider, WIDGET_CATEGORY_HOME_SCREEN, preview)
        if (!night && published) manager.removeWidgetPreview(info.provider, WIDGET_CATEGORY_HOME_SCREEN)
    }
}

internal fun nightWidgetPickerPreview(context: Context, provider: ComponentName): RemoteViews? {
    val layout = when (provider.className) {
        StatusWidgetReceiver::class.java.name -> R.layout.widget_status_preview
        FoxStatusWidgetReceiver::class.java.name -> R.layout.widget_fox_status_preview
        WebAppsWidgetReceiver::class.java.name -> R.layout.widget_webapps_preview
        else -> return null
    }
    return RemoteViews(context.packageName, layout).apply {
        setInt(R.id.widget_preview_root, "setBackgroundColor", Color.BLACK)
        setImageViewBitmap(R.id.widget_preview_logo, nightWidgetFoxBitmap(context))
        if (layout == R.layout.widget_fox_status_preview) return@apply
        setTextColor(R.id.widget_preview_heading, Color.WHITE)
        setTextColor(R.id.widget_preview_label, Color.LTGRAY)
        if (layout == R.layout.widget_status_preview) {
            setInt(R.id.widget_preview_globe, "setColorFilter", Color.LTGRAY)
            setInt(R.id.widget_preview_power, "setColorFilter", Color.WHITE)
            setInt(R.id.widget_preview_action, "setBackgroundResource", R.drawable.widget_power_outline)
        } else {
            for (tile in listOf(
                R.id.widget_preview_tile_one,
                R.id.widget_preview_tile_two,
                R.id.widget_preview_tile_three,
                R.id.widget_preview_tile_four
            )) {
                setInt(tile, "setBackgroundColor", Color.DKGRAY)
            }
        }
    }
}
