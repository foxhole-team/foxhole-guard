package com.foxhole.guard.ui.cli.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.runtime.GeoIpFailure
import com.foxhole.guard.runtime.RemoteDownloadProgress
import com.foxhole.guard.ui.FoxholeUpdatePhase
import com.foxhole.guard.ui.cli.components.CLI_PIXEL_PROGRESS_TAG
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GeoIpMapProgressAndroidTest {
    @get:Rule val ui = createComposeRule()
    @Test fun mapSheetShowsRealByteProgressThenSpecificFailureAndRetry() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val phase = mutableStateOf(FoxholeUpdatePhase.CHECKING)
        var cancelled = false
        var retried = false
        ui.setContent {
            CliFoxholeDbUpdateSheet("GeoIP", false, {}, { retried = true }, {},
                onCancel = { cancelled = true }, progress = RemoteDownloadProgress(1,4), failure = GeoIpFailure.SIGNATURE, phase = phase.value)
        }
        ui.onNodeWithTag("geo_map_indeterminate").assertIsDisplayed()
        ui.runOnIdle { phase.value = FoxholeUpdatePhase.DOWNLOADING }
        ui.onNodeWithTag(CLI_PIXEL_PROGRESS_TAG).assertIsDisplayed()
        ui.onNodeWithText(ctx.getString(R.string.cli_wizard_phase_downloading_percent,25)).assertIsDisplayed()
        ui.onNodeWithText(ctx.getString(R.string.cancel), ignoreCase = true).performClick()
        ui.runOnIdle { assertTrue(cancelled); phase.value = FoxholeUpdatePhase.FAILED }
        ui.onNodeWithText(ctx.getString(R.string.geo_map_signature_failed)).assertIsDisplayed()
        ui.onNodeWithText(ctx.getString(R.string.cli_foxdb_sheet_download), ignoreCase = true).performClick()
        ui.runOnIdle { assertTrue(retried) }
    }
}
