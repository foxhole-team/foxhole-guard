package com.foxhole.guard.ui.cli

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.graphics.toPixelMap
import com.foxhole.core.model.ThemeMode
import kotlin.math.abs
import com.foxhole.guard.ui.FoxholeBannerEvent
import com.foxhole.guard.ui.FoxholeBannerTone
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CliUserNoticeRowTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun noticesKeepTheirSemanticColorsInMonochrome() {
        val tone = mutableStateOf(FoxholeBannerTone.SUCCESS)
        compose.setContent {
            CliTheme(pixelArtEnabled = false, monochromeEnabled = true) {
                CliUserNoticeRow(FoxholeBannerEvent("Connection feedback", tone.value)) {}
            }
        }
        val infoColor = cliNoticeColor(FoxholeBannerTone.INFO, cliColorsFor(ThemeMode.DARK, monochromeEnabled = true))
        FoxholeBannerTone.entries.forEach { current ->
            compose.runOnIdle { tone.value = current }
            val pixels = compose.onNodeWithText("Connection feedback").captureToImage().toPixelMap()
            var found = false
            for (y in 0 until pixels.height) {
                for (x in 0 until pixels.width) {
                    val color = pixels[x, y]
                    found = found || when (current) {
                        FoxholeBannerTone.SUCCESS -> color.green > color.red + 0.15f && color.green > color.blue + 0.15f
                        FoxholeBannerTone.INFO -> abs(color.red - infoColor.red) < 0.03f &&
                            abs(color.green - infoColor.green) < 0.03f && abs(color.blue - infoColor.blue) < 0.03f
                        FoxholeBannerTone.WARNING -> color.red > color.green + 0.15f && color.green > color.blue + 0.15f
                        FoxholeBannerTone.ERROR -> color.red > color.green + 0.15f && color.red > color.blue + 0.15f
                    }
                }
            }
            assertTrue("$current notice was rendered without its semantic color", found)
        }
    }

    @Test
    fun criticalNoticeIsReadableAndCanBeAcknowledgedWithoutConsole() {
        val visible = mutableStateOf(true)
        compose.setContent {
            CliTheme(pixelArtEnabled = false) {
                if (visible.value) {
                    CliUserNoticeRow(
                        notice = FoxholeBannerEvent(message = "Connection failed", tone = FoxholeBannerTone.ERROR),
                        onDismiss = { visible.value = false },
                    )
                }
            }
        }
        compose.onNodeWithText("Connection failed").assertIsDisplayed()
        compose.onNodeWithText("Connection failed").performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(visible.value) }
    }
}
