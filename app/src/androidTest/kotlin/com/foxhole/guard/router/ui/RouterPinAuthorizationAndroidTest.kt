package com.foxhole.guard.router.ui

import org.junit.Assert.assertTrue
import androidx.test.filters.SdkSuppress
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ViewCompat
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.remember
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterWizardError

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RouterPinAuthorizationAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test @SdkSuppress(minSdkVersion = 30)
    fun sixDotsAndCancelSitDirectlyAboveTheKeyboard() {
        lateinit var view: android.view.View
        compose.setContent { GuardRouterTestTheme {

                view = LocalView.current
                GuardRouterPinEntry("192.168.1.1", "1.0.9-r2", remember { TextFieldState() },
                    active = true, enabled = true, onClose = {})

        } }
        compose.waitUntil(8_000) {
            ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        compose.waitForIdle()
        val keyboardTop = compose.runOnIdle {
            val manager = requireNotNull(view.context.getSystemService(android.view.WindowManager::class.java))
            val insets = requireNotNull(ViewCompat.getRootWindowInsets(view))
            manager.currentWindowMetrics.bounds.bottom - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        }
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.guard_router_vpn_cancel)
        val cancel = compose.onNode(hasText(label, ignoreCase = true) and hasClickAction()).assertIsDisplayed().fetchSemanticsNode()
        val gap = keyboardTop - cancel.positionOnScreen.y - cancel.size.height
        assertTrue("Cancel to IME gap is $gap px", gap >= -1f && gap <= with(compose.density) { 12.dp.toPx() } + 1)
        val dots = compose.onNodeWithTag("router-pin-dots", useUnmergedTree = true).captureToImage().toPixelMap()
        val bg = dots[0, 0]
        fun hasInk(x: Int, y: Int): Boolean {
            val c = dots[x,y]
            return maxOf(kotlin.math.abs(c.red-bg.red), kotlin.math.abs(c.green-bg.green), kotlin.math.abs(c.blue-bg.blue)) > .14f
        }
        assertTrue("Unexpected cell outlines above the dots",
            (0 until dots.width).none { x -> hasInk(x, dots.height / 5) })
        var marks = 0
        var previous = false
        for (x in 0 until dots.width) {
            val ink = (dots.height / 3..dots.height * 2 / 3).any { y -> hasInk(x, y) }
            if (ink && !previous) marks++
            previous = ink
        }
        assertEquals(6, marks)
    }

    @Test fun onlySubmittedPinShowsAuthorizationUntilTheRouterResponds() {
        val response = CompletableDeferred<Unit>()
        var calls = 0
        var error by mutableStateOf<RouterWizardError?>(null)
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.router_authorizing).uppercase()
        compose.setContent { GuardRouterTestTheme {
            GuardRouterLoginSheet(installed = true, gateway = "192.168.1.1", busy = false,
                onSubmit = { _, _ -> calls++; response.await(); error = RouterWizardError.PIN },
                pinError = error, onFailure = { throw AssertionError("Unexpected failure") })
        } }
        compose.onNode(hasSetTextAction()).performTextInput("12345")
        compose.onNodeWithText(label).assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("6")
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, calls); response.complete(Unit) }
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText(label).assertDoesNotExist()
    }
}
