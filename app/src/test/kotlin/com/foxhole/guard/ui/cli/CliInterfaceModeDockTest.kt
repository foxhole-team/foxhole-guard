package com.foxhole.guard.ui.cli

import com.foxhole.core.model.InterfaceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CliInterfaceModeDockTest {
    @Test
    fun openMapUsesATemporaryDockSlotWithoutChangingTheConfiguredScreens() {
        val configured = cliDockScreens(false, false, InterfaceMode.USER, activityVisible = false)
        assertFalse(CliScreen.MAP in configured)
        assertEquals(1, dockScreensForPage(configured, CliScreen.MAP).count { it == CliScreen.MAP })
        assertEquals(configured, dockScreensForPage(configured, CliScreen.HOME))
        assertFalse(CliScreen.MAP in configured)
        val pinned = configured + CliScreen.MAP
        assertEquals(pinned, dockScreensForPage(pinned, CliScreen.HOME))
        assertEquals(pinned, dockScreensForPage(pinned, CliScreen.MAP))
    }

    @Test
    fun routerDestinationSelectsItsShortcutOrHomeInBothInterfaceModes() {
        for (mode in InterfaceMode.entries) {
            assertFalse(CliScreen.ROUTER in cliDockScreens(false, false, mode))
            assertTrue(CliScreen.ROUTER in cliDockScreens(false, false, mode, routerShortcutVisible = true))
            assertEquals(CliScreen.HOME, cliDockSelectedScreen(CliScreen.ROUTER, mode))
            assertEquals(CliScreen.ROUTER, cliDockSelectedScreen(CliScreen.ROUTER, mode, routerShortcutVisible = true))
        }
    }

    @Test fun explicitActivityChoiceControlsBothModesAndTheHiddenScreenReturnsToItsOrigin() {
        for (mode in InterfaceMode.entries) {
            assertTrue(CliScreen.MAP in cliDockScreens(false, false, mode, activityVisible = true))
            assertFalse(CliScreen.MAP in cliDockScreens(true, true, mode, activityVisible = false))
            assertEquals(CliScreen.MAP, cliDockSelectedScreen(CliScreen.MAP, mode, true, CliScreen.SETTINGS))
            assertEquals(CliScreen.SETTINGS, cliDockSelectedScreen(CliScreen.MAP, mode, false, CliScreen.SETTINGS))
            assertEquals(CliScreen.HOME, cliDockSelectedScreen(CliScreen.MAP, mode, false, CliScreen.HOME))
        }
    }

    @Test
    fun `user hides only map while preserving optional dock choices`() {
        val screens = cliDockScreens(
            webAppsVisible = true,
            statisticsDockIconEnabled = true,
            interfaceMode = InterfaceMode.USER,
        )

        assertFalse(CliScreen.MAP in screens)
        assertTrue(CliScreen.WEBAPPS in screens)
        assertTrue(CliScreen.STATS in screens)
        assertEquals(CliScreen.entries.filter { it != CliScreen.MAP && it != CliScreen.ROUTER }, screens)
    }

    @Test
    fun `expert keeps map in the dock`() {
        val screens = cliDockScreens(
            webAppsVisible = false,
            statisticsDockIconEnabled = false,
            interfaceMode = InterfaceMode.EXPERT,
        )

        assertTrue(CliScreen.MAP in screens)
    }

    @Test
    fun `user map details keep home selected without changing the active route`() {
        assertEquals(CliScreen.HOME, cliDockSelectedScreen(CliScreen.MAP, InterfaceMode.USER))
        assertEquals(CliScreen.MAP, cliDockSelectedScreen(CliScreen.MAP, InterfaceMode.EXPERT))
        CliScreen.entries.filter { it != CliScreen.MAP && it != CliScreen.ROUTER }.forEach { screen ->
            assertEquals(screen, cliDockSelectedScreen(screen, InterfaceMode.USER))
        }
    }
}
