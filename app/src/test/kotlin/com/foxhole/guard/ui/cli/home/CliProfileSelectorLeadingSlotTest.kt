package com.foxhole.guard.ui.cli.home

import com.foxhole.guard.kotlinSnippet
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CliProfileSelectorLeadingSlotTest {

    @Test
    fun `the expert row keeps its flag beside the dot and user rows share the icon slot`() {
        val selector = source("home/CliProfileQuickSelector.kt")
        val slot = selector
            .substringAfter("private fun ProfileSelectorLeadingSlot(")
            .substringBefore("@Composable")

        val expert = slot.substringAfter("        return")
        assertTrue(expert.contains("CliActiveDot(active = active, pulsing = true)"))
        assertTrue(kotlinSnippet("if (active) { CliActiveDot(active = true, pulsing = true) }").containsMatchIn(slot))
        assertTrue(slot.contains("CliFlagIcon(countryCode = country"))
        assertFalse(expert.contains("if (active)"))
        assertFalse(slot.contains("return@Box"))
    }

    @Test
    fun `the icon column is one fixed width for active and inactive rows alike`() {
        val selector = source("home/CliProfileQuickSelector.kt")

        assertTrue(
            selector.contains(
                "PROFILE_SELECTOR_LEADING_SLOT = CLI_PROFILE_TABLE_RIM + CLI_ACTIVE_DOT_SLOT_WIDTH",
            ),
        )
        assertTrue(selector.contains("Modifier.width(PROFILE_SELECTOR_LEADING_SLOT)"))
        assertTrue(
            kotlinSnippet(
                "Spacer(modifier = Modifier.width(if (LocalUserProfileSelector.current) userProfileLeadingSlot() else PROFILE_SELECTOR_LEADING_SLOT))"
            ).containsMatchIn(selector)
        )
    }

    @Test
    fun `the profile name starts flush in its own column`() {
        val selector = source("home/CliProfileQuickSelector.kt")
        val row = selector
            .substringAfter("private fun CliProfileSelectorRow(")
            .substringBefore("private fun ProfileSelectorLeadingSlot(")

        assertTrue(row.contains("ProfileSelectorLeadingSlot(profile = profile, active = active)"))
        assertTrue(row.contains(".weight(PROFILE_SELECTOR_NAME_WEIGHT)"))
        assertFalse(row.contains("CliActiveDot("))
    }

    @Test
    fun `smart rows expand inside the anchored menu`() {
        val home = source("home/CliHomeScreen.kt")
        val table = source("home/CliProfileQuickSelector.kt")
        val popup = source("components/CliProfileDropdown.kt")
        assertTrue(home.contains("CliHomeProfileDropdown("))
        assertTrue(popup.contains("Popup(position"))
        assertTrue(popup.contains("anchorBounds.top - popupContentSize.height"))
        assertTrue(popup.contains("if (opensAbove) Alignment.BottomCenter else Alignment.TopCenter"))
        assertTrue(table.contains("heightIn(max = availableHeight)"))
        assertTrue(table.contains("item(key = profile.id)"))
        assertTrue(table.contains("key = { _, option -> option.id }"))
        assertTrue(table.contains("nameLabel = \"v2raytun\""))
        assertTrue(table.contains("cliProfileSheetEnter()"))
        assertFalse(table.contains(".animateItem()"))
    }

    private fun source(relative: String): String =
        File("src/main/kotlin/com/foxhole/guard/ui/cli/$relative").readText()
}
