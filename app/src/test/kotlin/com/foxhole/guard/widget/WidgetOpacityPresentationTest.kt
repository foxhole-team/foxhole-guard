package com.foxhole.guard.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetOpacityPresentationTest {
    @Test fun sliderPreservesEveryExistingOpacityValue() {
        for (opacity in 0..100) {
            val transparency = widgetTransparencyPercent(opacity)
            assertEquals(100 - opacity, transparency)
            assertEquals(opacity, widgetOpacityFromTransparency(transparency))
        }
        assertEquals(0, widgetTransparencyPercent(150))
        assertEquals(100, widgetOpacityFromTransparency(-20))
    }
}
