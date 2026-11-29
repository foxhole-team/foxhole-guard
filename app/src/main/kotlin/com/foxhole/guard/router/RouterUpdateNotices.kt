package com.foxhole.guard.router

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliMainActivity
import com.foxhole.guard.withStoredAppLocale
import java.util.UUID

internal data class RouterUpdateEntry(val token: String, val allowRelay: Boolean)
internal data class RouterUpdateClaim(val plan: String, val revision: Long, val inventory: String)

internal class RouterUpdateNotices(context: Context, storage: String = "paired-router-package-notices", private val notificationId: Int = 19632) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(storage, Context.MODE_PRIVATE)
    private val manager = NotificationManagerCompat.from(app)

    fun channelBlocked(): Boolean = Build.VERSION.SDK_INT >= 26 &&
        app.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE

    fun permitted(): Boolean = manager.areNotificationsEnabled() && !channelBlocked() && (
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )

    fun lastCheck(router: String): Long = prefs.getLong("check.$router", 0L)
    fun reserveCheck(router: String, now: Long): Boolean = synchronized(lock) {
        val last = lastCheck(router)
        (last == 0L || now >= last && now - last >= ROUTER_UPDATE_DAY) && prefs.edit().putLong("check.$router", now).commit()
    }

    fun observe(pair: String, status: RouterUpdateStatus) = synchronized(lock) {
        val target = status.noticeTarget(pair, System.currentTimeMillis())
        if (target == null) {
            val sameRouter = pair == prefs.getString("pair", null) && status.routerId == prefs.getString("router", null)
            val current = status.availability == RouterUpdateAvailability.CURRENT && !status.busy
            if (sameRouter && (status.autoUpdate.enabled || current)) {
                manager.cancel(notificationId)
                prefs.edit().remove("seen.${status.routerId}").apply()
                if (!prefs.contains("plan")) prefs.edit().remove("token").apply()
            }
            return@synchronized
        }
        val key = "seen.${target.routerId}"
        val identity = listOf(pair, target.version.length, target.version, target.cohort.orEmpty()).joinToString("/")
        if (prefs.getString(key, null) == identity || !permitted()) return@synchronized
        val localized = app.withStoredAppLocale()
        if (Build.VERSION.SDK_INT >= 26) {
            val system = app.getSystemService(NotificationManager::class.java)
            system.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    localized.getString(R.string.router_update_notice_title),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
            if (system.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return@synchronized
        }
        val token = UUID.randomUUID().toString()
        val intent = Intent(app, CliMainActivity::class.java).setAction(ACTION)
            .setData(Uri.fromParts("foxhole-router-update", token, null))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val manual = PendingIntent.getActivity(app, 0, Intent(intent).setAction(MANUAL), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_notification_update)
            .setContentTitle(localized.getString(R.string.router_update_notice_title))
            .setContentText(localized.getString(R.string.router_update_notice_action_needed))
            .addAction(R.drawable.ic_notification_update, localized.getString(R.string.router_update_manual), manual)
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        if (!prefs.edit().putString("pair", pair).putString("router", target.routerId)
                .putString("version", target.version).putString("cohort", target.cohort).putString("token", token)
                .remove("plan").remove("rev").remove("inventory").commit()
        ) {
            return@synchronized
        }
        try {
            manager.notify(notificationId, notification)
            prefs.edit().putString(key, identity).apply()
        } catch (_: SecurityException) { /* Notification permission may have changed. */ }
    }

    fun readIntent(intent: Intent?): RouterUpdateEntry? {
        val uri = intent?.takeIf { it.action == ACTION || it.action == MANUAL }?.data ?: return null
        if (uri.scheme != "foxhole-router-update" || !uri.isOpaque || uri.fragment != null) return null
        val token = uri.schemeSpecificPart.takeIf { it.length == 36 && target(it) != null } ?: return null
        return RouterUpdateEntry(token, intent.action == MANUAL)
    }

    fun target(token: String): RouterUpdateTarget? = synchronized(lock) {
        if (token != prefs.getString("token", null)) return@synchronized null
        RouterUpdateTarget(
            prefs.getString("pair", null) ?: return@synchronized null,
            prefs.getString("router", null) ?: return@synchronized null,
            prefs.getString("version", null) ?: return@synchronized null,
            prefs.getString("cohort", null)
        )
    }

    // The notification button authorizes one foreground transfer, even across recreation.
    fun reserveRelay(token: String, explicitRetry: Boolean): Boolean = synchronized(lock) {
        if (target(token) == null || receipt(token) != null) return@synchronized false
        if (!explicitRetry && prefs.getString("relay", null) == token) return@synchronized false
        prefs.edit().putString("relay", token).commit()
    }

    fun receipt(token: String): RouterUpdateClaim? = synchronized(lock) {
        if (target(token) == null) return@synchronized null
        RouterUpdateClaim(
            prefs.getString("plan", null) ?: return@synchronized null,
            prefs.getLong("rev", -1),
            prefs.getString("inventory", null) ?: return@synchronized null
        )
    }

    // Commit before dispatch so activity recreation, a lost reply or a second tap can only read status.
    fun claim(token: String, target: RouterUpdateTarget, status: RouterUpdateStatus, plan: RouterUpdatePlan): Boolean =
        synchronized(lock) {
            if (this.target(token) != target || receipt(token) != null) return@synchronized false
            if (status.noticeTarget(target.pairingId, System.currentTimeMillis()) != target) return@synchronized false
            if (plan.routerId != target.routerId || plan.toVersion != target.version || plan.revision != status.revision) return@synchronized false
            prefs.edit().putString("plan", plan.planId).putLong("rev", plan.revision)
                .putString("inventory", status.installedModules.inventoryHash(plan.expectedModules())).commit()
        }

    companion object {
        private val lock = Any()
        private const val ACTION = "com.foxhole.guard.action.REVIEW_ROUTER_UPDATE"
        private const val MANUAL = "com.foxhole.guard.action.MANUAL_ROUTER_UPDATE"
        internal const val CHANNEL = "paired_router_updates"
    }
}
