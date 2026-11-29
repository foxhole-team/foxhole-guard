package com.foxhole.guard.ui.cli

import com.foxhole.guard.ui.FoxholeBannerAction
import com.foxhole.guard.ui.FoxholeBannerEvent
import com.foxhole.guard.ui.FoxholeBannerTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class UserNoticePolicyTest {
    @Test
    fun `the same visible banners do not repeat their haptic and an absent banner has none`() {
        val event = FoxholeBannerEvent("Done", FoxholeBannerTone.SUCCESS)
        assertNull(newNoticeHapticTone(event, event, event, 7L, 7L))
        assertNull(newNoticeHapticTone(null, event, null, 7L, 6L))
        assertEquals(FoxholeBannerTone.SUCCESS, newNoticeHapticTone(null, null, event, 8L, 7L))
    }

    @Test
    fun `a new error takes precedence when two banners appear together`() {
        val action = FoxholeBannerEvent("Choose a profile", FoxholeBannerTone.INFO)
        val error = FoxholeBannerEvent("Connection failed", FoxholeBannerTone.ERROR)
        assertEquals(FoxholeBannerTone.ERROR, newNoticeHapticTone(action, null, error, 1L, 0L))
        assertEquals(FoxholeBannerTone.INFO, newNoticeHapticTone(action, null, error, 1L, 1L))
    }

    @Test
    fun `in app notifications use the top notice host`() {
        assertTrue(CLI_EXPERIMENTAL_TOP_NOTICES_ENABLED)
    }

    @Test
    fun `routine mode selection stays out of top notices`() {
        val selection = FoxholeBannerEvent(
            "Routing mode selected",
            FoxholeBannerTone.INFO,
            showInTopNotice = false,
        )
        assertNull(retainUserNotice(null, selection))
        val saved = FoxholeBannerEvent("Profile saved", FoxholeBannerTone.SUCCESS)
        assertSame(saved, retainUserNotice(saved, selection))
    }

    @Test
    fun `routine message presentation cannot hide warnings or errors`() {
        listOf(FoxholeBannerTone.WARNING, FoxholeBannerTone.ERROR).forEach { tone ->
            val critical = FoxholeBannerEvent("Action required", tone, showInTopNotice = false)
            assertSame(critical, retainUserNotice(null, critical))
        }
    }

    @Test
    fun `an error without an action remains visible until dismissed`() {
        val error = FoxholeBannerEvent("Connection failed", FoxholeBannerTone.ERROR)

        assertSame(error, retainUserNotice(null, error))
        assertNull(userNoticeDurationMillis(error))
    }

    @Test
    fun `new notice replaces the previous error immediately`() {
        val error = FoxholeBannerEvent("Connection failed", FoxholeBannerTone.ERROR)
        val update = FoxholeBannerEvent("List refreshed", FoxholeBannerTone.SUCCESS)

        assertSame(update, retainUserNotice(error, update))
    }

    @Test
    fun `action requests remain owned by the separate action surface`() {
        val action = FoxholeBannerEvent(
            "Switch profile",
            FoxholeBannerTone.WARNING,
            action = FoxholeBannerAction.ACCEPT_NETWORK_RULE_PROFILE,
        )
        assertNull(retainUserNotice(null, action))
    }

    @Test
    fun `ordinary notices have fifteen seconds without altering action expiry`() {
        assertEquals(15_000L, userNoticeDurationMillis(FoxholeBannerEvent("Saved", FoxholeBannerTone.SUCCESS)))
        assertEquals(
            15_000L,
            userNoticeDurationMillis(FoxholeBannerEvent("Saved", FoxholeBannerTone.INFO, durationMillis = 1))
        )
        assertEquals(
            15_000L,
            userNoticeDurationMillis(
                FoxholeBannerEvent("Saved", FoxholeBannerTone.INFO, durationMillis = Long.MAX_VALUE)
            )
        )
    }

    @Test
    fun `warning and action notices never get an ordinary notice timer`() {
        assertNull(userNoticeDurationMillis(FoxholeBannerEvent("Warning", FoxholeBannerTone.WARNING)))
        val action = FoxholeBannerEvent(
            "Accept recommendation",
            FoxholeBannerTone.INFO,
            action = FoxholeBannerAction.ACCEPT_PROTOCOL_RECOMMENDATION,
            expiresAtElapsedMs = 90_000L,
        )
        assertNull(userNoticeDurationMillis(action))
        assertEquals(90_000L, action.expiresAtElapsedMs)
    }
}
