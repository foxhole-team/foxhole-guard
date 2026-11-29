package com.foxhole.guard.ui.cli.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithText
import com.foxhole.core.model.InterfaceMode
import com.foxhole.core.model.ThemeMode
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeRouteUiState
import com.foxhole.guard.ui.cli.CliTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CliHomeRouterHeaderAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun brandedDarkShowsTheOriginalFoxColorsAndOrangeGuardTitle() {
        val home = HomeRouteUiState(settingsHydrated = true, profilesLoaded = true)
        val ui = home.settings.ui.copy(themeMode = ThemeMode.DARK, monochromeEnabled = false)
        compose.setContent {
            CliTheme(themeMode = ThemeMode.DARK) {
                Box(Modifier.width(320.dp).background(Color.Black)) {
                    CliTerminalHeader(home.copy(settings = home.settings.copy(ui = ui)), {}, {}, routerShortcutVisible = false)
                }
            }
        }
        compose.mainClock.advanceTimeBy(1200)
        val mark = compose.onNodeWithTag("guard_home_logo_mark", useUnmergedTree = true)
        val guard = compose.onNodeWithText("GUARD", useUnmergedTree = true)
        for (node in listOf(mark, guard)) {
            val pixels = node.displayedPixels()
            assertTrue("Original warm orange visible", (0 until pixels.height).any { y ->
                (0 until pixels.width).any { x ->
                    val color = pixels[x, y]
                    color.red > .45f && color.red > color.green * 1.3f && color.green > color.blue * 1.3f
                }
            })
        }
    }

    @Test
    fun visibleLogoMarkAlignsWithTheRouterHeaderActionInUserAndExpert() {
        val mode = mutableStateOf(InterfaceMode.USER)
        val scale = mutableStateOf(1f)
        val base = HomeRouteUiState(settingsHydrated = true, profilesLoaded = true)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                CliTheme(hideHints = false) { Box(Modifier.width(300.dp).background(Color.Black).testTag("header-frame")) {
                    val ui = base.settings.ui.copy(interfaceMode = mode.value, themeMode = ThemeMode.OLED)
                    CliTerminalHeader(base.copy(settings = base.settings.copy(ui = ui)), {}, {})
                } }
            }
        }
        val router = compose.onNode(hasContentDescription(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.guard_router_settings_title)) and
            hasAnyAncestor(hasTestTag(ROUTER)), useUnmergedTree = true)
        fun inkMidpoint(node: androidx.compose.ui.test.SemanticsNodeInteraction): Float {
            val pixels = node.displayedPixels()
            val rows = (0 until pixels.height).filter { y ->
                (0 until pixels.width).any { x -> pixels[x, y].let { maxOf(it.red, it.green, it.blue) > .14f } }
            }
            assertTrue("Visible ink in header element", rows.isNotEmpty())
            return node.fetchSemanticsNode().boundsInRoot.top + (rows.first() + rows.last() + 1) / 2f
        }
        for (font in listOf(1f, 1.65f)) for (interfaceMode in listOf(InterfaceMode.USER, InterfaceMode.EXPERT)) {
            compose.runOnIdle { mode.value = interfaceMode; scale.value = font }
            compose.mainClock.advanceTimeBy(1200)
            compose.onNodeWithText("FOXHOLE", useUnmergedTree = true).assertExists()
            compose.onNodeWithText("GUARD", useUnmergedTree = true).assertExists()
            val mark = compose.onNodeWithTag("guard_home_logo_mark", useUnmergedTree = true)
                .assertWidthIsEqualTo(22.dp).assertHeightIsEqualTo(22.dp)
            val center = inkMidpoint(compose.onNodeWithText("FOXHOLE", useUnmergedTree = true))
            val brand = compose.onNodeWithTag("guard_home_brand", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val frame = compose.onNodeWithTag("header-frame").fetchSemanticsNode().boundsInRoot
            assertEquals("Header grows only with its title", maxOf(with(compose.density) { 48.dp.toPx() }, brand.bottom - frame.top), frame.height, 1f)
            val tolerance = with(compose.density) { 2.dp.toPx() }
            assertEquals("Logo $interfaceMode $font", center, inkMidpoint(mark), tolerance)
            assertEquals("Router $interfaceMode $font", center, inkMidpoint(router), tolerance)
            assertEquals("Help $interfaceMode $font", center, inkMidpoint(compose.onNodeWithTag(HELP)), tolerance)
        }
    }

    @Test
    fun routerAndHelpKeepSeparate48dpTargetsAnd24dpGlyphsAcrossHeaderWidthsAndFonts() {
        val width = mutableStateOf(280.dp)
        val pixel = mutableStateOf(true)
        var routerClicks = 0
        var helpClicks = 0
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            CliTheme(pixelArtEnabled = pixel.value, hideHints = false) {
                Box(Modifier.width(width.value)) {
                    CliTerminalHeader(
                        home = HomeRouteUiState(profilesLoaded = true, settingsHydrated = true),
                        onHelpRequested = { helpClicks++ },
                        onRouterRequested = { routerClicks++ },
                    )
                }
            }
        }
        for (pixels in listOf(true, false)) for (hostWidth in listOf(280.dp, 400.dp)) {
            compose.runOnIdle { width.value = hostWidth; pixel.value = pixels }
            val router = compose.onNodeWithTag(ROUTER).assertHasClickAction()
                .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            val help = compose.onNodeWithTag(HELP).assertHasClickAction()
                .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            assertTrue(router.fetchSemanticsNode().boundsInRoot.right <= help.fetchSemanticsNode().boundsInRoot.left)
            for ((tag, description) in listOf(
                ROUTER to context.getString(R.string.guard_router_settings_title),
                HELP to context.getString(R.string.cli_quick_start_title),
            )) {
                compose.onNode(
                    hasContentDescription(description) and hasAnyAncestor(hasTestTag(tag)),
                    useUnmergedTree = true,
                ).assertWidthIsEqualTo(24.dp).assertHeightIsEqualTo(24.dp)
            }
        }
        compose.onNodeWithTag(ROUTER).performClick()
        compose.runOnIdle { assertEquals(1, routerClicks); assertEquals(0, helpClicks) }
        compose.onNodeWithTag(HELP).performClick()
        compose.runOnIdle { assertEquals(1, routerClicks); assertEquals(1, helpClicks) }
    }

    private companion object {
        const val ROUTER = "guard_home_openwrt_shortcut"
        const val HELP = "guard_home_help_shortcut"
    }
}
