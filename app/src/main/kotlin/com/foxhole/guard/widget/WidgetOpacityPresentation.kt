package com.foxhole.guard.widget

internal const val WIDGET_OPACITY_MIN_PERCENT = 0
internal const val WIDGET_OPACITY_MAX_PERCENT = 100
internal const val WIDGET_DEFAULT_OPACITY_PERCENT = 50

internal fun widgetTransparencyPercent(opacity: Int): Int = 100 - opacity.coerceIn(0, 100)
internal fun widgetOpacityFromTransparency(transparency: Int): Int = 100 - transparency.coerceIn(0, 100)
