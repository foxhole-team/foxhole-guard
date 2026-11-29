package com.foxhole.guard.router

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RouterUpdateNoticesAndroidTest {
    @Test fun manualNoticeHasAnActionAndAOneShotTargetThatSurvivesRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName.endsWith(".debug") || context.packageName.endsWith(".routerlab"))
        val store = "qa-router-update-" + UUID.randomUUID()
        val noticeId = 29632
        val notices = RouterUpdateNotices(context, store, noticeId)
        assumeTrue("Notification permission is required on the isolated QA app", notices.permitted())
        val prefs = context.getSharedPreferences(store, Context.MODE_PRIVATE)
        val system = context.getSystemService(NotificationManager::class.java)
        val pair = "pair-" + "f".repeat(32)
        val status = RouterUpdateStatus(true, "a".repeat(64), 8, "1.0.7-r2", "1.0.9-r2", RouterUpdateAvailability.AVAILABLE,
            System.currentTimeMillis(), null, false, RouterUpdateAuto(false, 86400, null, null, null), emptyList(), null, null, null)
        fun route(token: String) = Intent("com.foxhole.guard.action.REVIEW_ROUTER_UPDATE").setData(Uri.fromParts("foxhole-router-update", token, null))
        try {
            notices.observe(pair, status)
            val first = requireNotNull(prefs.getString("token", null))
            val limit = SystemClock.elapsedRealtime() + 2_000
            while (system.activeNotifications.none { it.id == noticeId } && SystemClock.elapsedRealtime() < limit) SystemClock.sleep(30)
            val actual = system.activeNotifications.single { it.id == noticeId }.notification
            assertTrue(actual.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().contains("FoxHole OpenWRT"))
            assertEquals(1, actual.actions.size)
            assertNotEquals(actual.contentIntent, actual.actions.single().actionIntent)
            assertEquals(RouterUpdateEntry(first, false), notices.readIntent(route(first)))
            assertEquals(RouterUpdateEntry(first, true), notices.readIntent(route(first).setAction("com.foxhole.guard.action.MANUAL_ROUTER_UPDATE")))
            assertTrue(notices.reserveRelay(first, false))
            assertFalse(RouterUpdateNotices(context, store, noticeId).reserveRelay(first, false))
            assertNull(notices.readIntent(route(UUID.randomUUID().toString())))
            notices.observe(pair, status)
            assertEquals(first, prefs.getString("token", null))
            notices.observe(pair, status.copy(autoUpdate = status.autoUpdate.copy(enabled = true)))
            assertNull(notices.readIntent(route(first)))
            notices.observe(pair, status)
            val second = requireNotNull(prefs.getString("token", null))
            assertNotEquals(first, second)
            assertNull(notices.readIntent(route(first)))
            val target = requireNotNull(notices.target(second))
            val plan = RouterUpdatePlan(status.routerId, status.revision, "update-plan-" + "b".repeat(32), "c".repeat(64),
                requireNotNull(status.currentVersion), target.version, emptySet(),
                listOf(RouterUpdateChange("foxhole", requireNotNull(status.currentVersion), target.version, null)), RouterEngineImpact.RECONNECT_REQUIRED,
                12345, "boot-test", RouterEngineBudget(1, 1, 1, 2, 1, 2, 1))
            assertFalse(notices.claim(second, target, status.copy(revision = 9), plan))
            assertTrue(notices.claim(second, target, status, plan))
            val recreated = RouterUpdateNotices(context, store, noticeId)
            assertEquals(plan.planId, recreated.receipt(second)?.plan)
            assertFalse(recreated.claim(second, target, status, plan))
        } finally {
            system.cancel(noticeId)
            prefs.edit().clear().commit()
        }
    }
}
