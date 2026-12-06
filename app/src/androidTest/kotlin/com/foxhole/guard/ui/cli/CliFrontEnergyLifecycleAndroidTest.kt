package com.foxhole.guard.ui.cli

import android.content.pm.ApplicationInfo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.foxhole.guard.ui.cli.settings.CliAboutFox
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.BuildConfig
import com.foxhole.guard.onboardingCompletedRule
import com.foxhole.guard.ui.HomeViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

class CliRouteVisibilityLifecycleAndroidTest {
    private val compose = createAndroidComposeRule<CliMainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ownedDebugTargetRule()).around(onboardingCompletedRule()).around(compose)

    @Test
    fun stoppedHomeReleasesUiPollingAndRestoresVisibilityOnResume() {
        lateinit var viewModel: HomeViewModel
        compose.runOnUiThread { viewModel = ViewModelProvider(compose.activity)[HomeViewModel::class.java] }
        fun flags(): List<Boolean> {
            lateinit var result: List<Boolean>
            compose.runOnUiThread {
                result = listOf(viewModel.dashboardVisible, viewModel.profilesUiVisible, viewModel.trafficUiVisible, viewModel.statisticsVisible)
            }
            return result
        }
        val visible = listOf(true, false, true, false)
        compose.waitUntil(10000) { flags() == visible }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(listOf(false, false, false, false), flags())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(10000) { flags() == visible }
    }
}

class CliAboutMotionLifecycleAndroidTest {
    private val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(ownedDebugTargetRule()).around(compose)

    @Test
    fun reducedMotionKeepsTheAboutFigureStill() {
        compose.setContent { CliAboutFox(Modifier.size(84.dp), reduced = true) }
        compose.waitUntil(5_000L) { compose.onAllNodesWithTag("about-portal-poster").fetchSemanticsNodes().isNotEmpty() }
        val figure = compose.onNodeWithTag("about-portal-poster")
        val first = figure.captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(1200L)
        assertTrue(first.sameAs(figure.captureToImage().asAndroidBitmap()))
    }
}

private fun ownedDebugTargetRule(): TestRule = TestRule { base, _ ->
    object : Statement() {
        override fun evaluate() {
            val target = InstrumentationRegistry.getInstrumentation().targetContext
            assertEquals("com.foxhole.guard.debug", target.packageName)
            assertEquals("debug", BuildConfig.BUILD_TYPE)
            assertTrue(target.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            base.evaluate()
        }
    }
}
