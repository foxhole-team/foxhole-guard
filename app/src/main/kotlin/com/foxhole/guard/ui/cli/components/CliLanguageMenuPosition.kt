package com.foxhole.guard.ui.cli.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.foxhole.guard.ui.cli.LocalCliColors

private class CliLanguageMenuPosition(private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val width = popupContentSize.width
        val height = popupContentSize.height
        val endAligned = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - width else anchorBounds.left
        val lastX = (windowSize.width - width).coerceAtLeast(0)
        val lastY = (windowSize.height - height).coerceAtLeast(0)
        val insetX = margin.coerceAtMost(lastX / 2)
        val insetY = margin.coerceAtMost(lastY / 2)
        val above = anchorBounds.top - height
        val top = when {
            anchorBounds.bottom <= lastY - insetY -> anchorBounds.bottom
            above >= insetY -> above
            else -> anchorBounds.bottom.coerceIn(insetY, lastY - insetY)
        }
        return IntOffset(endAligned.coerceIn(insetX, lastX - insetX), top)
    }
}

@Composable
internal fun CliLanguageMenu(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val colors = LocalCliColors.current
    val density = LocalDensity.current
    val size = LocalWindowInfo.current.containerSize
    val margin = with(density) { 12.dp.roundToPx() }
    val position = remember(margin) { CliLanguageMenuPosition(margin) }
    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(
            modifier = Modifier
                .widthIn(max = with(density) { (size.width - 2 * margin).coerceAtLeast(1).toDp() })
                .width(IntrinsicSize.Max)
                .heightIn(max = with(density) { (size.height - 2 * margin).coerceAtLeast(1).toDp() })
                .testTag("language-menu"),
            shape = RoundedCornerShape(CLI_DROPDOWN_WINDOW_CORNER),
            color = cliDropdownContainerColor(colors.panel),
            border = BorderStroke(1.dp, colors.border),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) { content() }
        }
    }
}
