package com.foxhole.guard.router.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RouterClientsLoadingAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun buttonWaitsForBothMinimumDurationAndResponse() {
        val response = CompletableDeferred<Unit>()
        var fastOpened = false
        var slowOpened = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LaunchedEffect(Unit) { 
                withRouterButtonLoading {}
                fastOpened = true
            }
            LaunchedEffect(response) { 
                withRouterButtonLoading { response.await() }
                slowOpened = true
            }
        }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { assertFalse(fastOpened) }
        compose.mainClock.advanceTimeBy(350)
        compose.runOnIdle {
            assertTrue(fastOpened)
            assertFalse(slowOpened)
            response.complete(Unit)
        }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertTrue(slowOpened) }
    }
}
