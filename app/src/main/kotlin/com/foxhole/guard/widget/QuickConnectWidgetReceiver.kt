package com.foxhole.guard.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.widget.RemoteViews
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.ThemeMode
import com.foxhole.core.model.networkUp
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.R

class QuickConnectWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateQuickConnectWidgets(context, ids)
    }
}

internal fun updateQuickConnectWidgets(context: Context, ids: IntArray? = null) {
    val manager = AppWidgetManager.getInstance(context)
    val targets = ids ?: manager.getAppWidgetIds(ComponentName(context, QuickConnectWidgetReceiver::class.java))
    if (targets.isEmpty()) return
    val graph = (context.applicationContext as FoxholeApplication).appGraph
    val settings = graph.settingsRepository.settings.value
    val mode = settings.ui.themeMode
    val opacity = settings.widgets.statusAppearanceForWidget(context, mode).alphaPercent.coerceIn(0, 100)
    val snapshot = graph.connectionController.snapshot.value
    val active = widgetHasPrimaryConnection(snapshot)
    val enabled = snapshot.state != ConnectionState.DISCONNECTING
    val presentation = statusWidgetPresentation(
        snapshot,
        settings,
        null,
        null,
        graph.connectionController.i2pPhase.value.phase.networkUp
    )
    val label = quickWidgetLabel(snapshot.state, active)
    val dark = mode == ThemeMode.DARK || mode == ThemeMode.SYSTEM &&
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val surface = when {
        mode == ThemeMode.OLED -> R.drawable.widget_quick_night
        dark -> R.drawable.widget_quick_dark
        else -> R.drawable.widget_quick_light
    }
    val pending = label == R.string.widget_vpn_pending
    val connected = label == R.string.widget_vpn_on
    val ink = quickWidgetInk(mode == ThemeMode.OLED, dark, connected, pending)
    targets.forEach { id ->
        val views = RemoteViews(context.packageName, R.layout.widget_quick_connection).apply {
            setImageViewResource(R.id.quick_connection_background, surface)
            setInt(R.id.quick_connection_background, "setImageAlpha", opacity * 255 / 100)
            setViewVisibility(
                R.id.quick_connection_progress,
                if (pending) android.view.View.VISIBLE else android.view.View.GONE
            )
            setImageViewResource(
                R.id.quick_connection_icon,
                if (active) R.drawable.lin_player_stop else R.drawable.lin_power
            )
            setInt(R.id.quick_connection_icon, "setColorFilter", ink)
            setTextViewText(R.id.quick_connection_state, context.getString(label))
            setTextColor(R.id.quick_connection_state, ink)
            setContentDescription(
                R.id.quick_connection_action,
                presentation.widgetConnectionLabel(context) + ". " + context.getString(
                    if (active) R.string.widget_status_disconnect_action else R.string.widget_status_connect_action
                )
            )
            setOnClickPendingIntent(
                R.id.quick_connection_action,
                quickWidgetAction(context, id, active, enabled)
            )
            setBoolean(R.id.quick_connection_action, "setEnabled", enabled)
        }
        manager.updateAppWidget(id, views)
    }
}

private fun quickWidgetInk(night: Boolean, dark: Boolean, connected: Boolean, pending: Boolean): Int =
    when {
        night -> if (connected) android.graphics.Color.WHITE else 0xFFAAAAAA.toInt()
        pending -> if (dark) 0xFFF0E6D6.toInt() else 0xFF2A2118.toInt()
        connected -> if (dark) 0xFF7FB34A.toInt() else 0xFF27723B.toInt()
        else -> if (dark) 0xFFE0562A.toInt() else 0xFFB83224.toInt()
    }

private fun quickWidgetLabel(state: ConnectionState, active: Boolean): Int =
    when {
        active && state == ConnectionState.CONNECTED -> R.string.widget_vpn_on
        state in setOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING, ConnectionState.DISCONNECTING) -> R.string.widget_vpn_pending
        else -> R.string.widget_vpn_off
    }

private fun quickWidgetAction(context: Context, id: Int, active: Boolean, enabled: Boolean): PendingIntent? {
    if (!enabled) return null
    val command = Intent(context, StatusWidgetCommandReceiver::class.java).setAction(
        if (active) StatusWidgetCommandReceiver.ACTION_STOP else StatusWidgetCommandReceiver.ACTION_START,
    )
    return PendingIntent.getBroadcast(
        context,
        id,
        command,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
