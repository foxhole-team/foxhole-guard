package com.foxhole.guard.router.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RouterPixelLoaderTest {
    @Test fun sixteenClockwiseSquaresAdvanceOneStepAndLoopWithoutAJolt() {
        val positions = routerPixelCells.map { it.x to it.y }
        assertEquals(
            listOf(
                3 to 0, 4 to 0, 5 to 1, 6 to 2, 6 to 3, 6 to 4, 5 to 5, 4 to 6,
                3 to 6, 2 to 6, 1 to 5, 0 to 4, 0 to 3, 0 to 2, 1 to 1, 2 to 0
            ),
            positions
        )
        for (step in 0..16) {
            val frame = positions.indices.map { routerPixelAlpha(it, step.toFloat()) }
            assertEquals(8, frame.count { it == 1f })
            positions.indices.forEach { index ->
                assertEquals(if ((index - step + 16) % 16 < 8) 1f else 0f, frame[index], 0f)
            }
        }
    }

    @Test fun onlyTheTwoEdgesInterpolateAndTotalOpacityStaysEight() {
        for (step in 0 until 16) for (fraction in listOf(.25f, .5f, .75f)) {
            val values = routerPixelCells.indices.map { routerPixelAlpha(it, step + fraction) }
            assertEquals(8f, values.sum(), 0f)
            assertEquals(1f - fraction, values[step], 0f)
            assertEquals(fraction, values[(step + 8) % 16], 0f)
            assertEquals(7, values.count { it == 1f })
        }
    }
}
