package com.foxhole.guard.ui.cli.profiles

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CliProfileTemplateGeometryAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cancelSpansTheGridUntilTheContinueActionIsPresent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent { CliTheme {
            CliProfileTemplateSheet(context.getString(R.string.cli_prof_create_title), false, {}, {})
        } }
        fun button(label: String) = compose.onNode(hasText(label, ignoreCase = true) and hasClickAction())
        val cancel = button(context.getString(R.string.cli_common_no_cancel))
        val tile = button("AmneziaWG")
        val grid = tile.fetchSemanticsNode().boundsInRoot
        val single = cancel.fetchSemanticsNode().boundsInRoot
        assertEquals(grid.left,single.left,1f)
        assertEquals(grid.right,single.right,1f)
        tile.performClick()
        compose.waitForIdle()
        val left = cancel.fetchSemanticsNode().boundsInRoot
        val right = button(context.getString(R.string.cli_wizard_continue)).fetchSemanticsNode().boundsInRoot
        assertEquals(grid.left,left.left,1f)
        assertTrue(left.right < right.left)
        assertEquals(grid.right,right.right,1f)
    }
}
