package com.foxhole.guard.router.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class GuardRouterPressHapticsAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val events = mutableListOf<HapticFeedbackType>()
    private val feedback = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { events += hapticFeedbackType }
    }

    @Test fun routerPrimarySendsOneClickForTouchAndAccessibilityAndNoneWhenDisabled() {
        val enabled = mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                GuardRouterTestTheme {
                    RouterPrimaryActionButton("QA", { clicks++ }, Modifier.testTag("primary"), enabled = enabled.value)
                }
            }
        }
        val button = compose.onNodeWithTag("primary")
        button.assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertTrue(events.isEmpty()); assertEquals(0, clicks); enabled.value = true }
        button.performTouchInput { click() }
        button.performClick()
        compose.runOnIdle { assertEquals(List(2) { HapticFeedbackType.VirtualKey }, events); assertEquals(2, clicks) }
    }
}
