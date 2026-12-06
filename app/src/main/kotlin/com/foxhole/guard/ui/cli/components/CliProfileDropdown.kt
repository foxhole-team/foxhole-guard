package com.foxhole.guard.ui.cli.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.motion.modalAppearance
import kotlin.math.roundToInt

@Composable
internal fun CliProfileDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    anchor: @Composable () -> Unit,
    content: @Composable ColumnScope.(afterHidden: (() -> Unit) -> Unit) -> Unit,
) {
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = expanded
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(visibility.isIdle, visibility.currentState, expanded) {
        if (visibility.isIdle && !visibility.currentState && !expanded) {
            val action = pending
            pending = null
            action?.invoke()
        }
    }
    var bounds by remember { mutableStateOf(IntRect.Zero) }
    val showing = visibility.currentState || visibility.targetState || !visibility.isIdle
    Box(
        Modifier.fillMaxWidth().onGloballyPositioned {
            val pos = it.positionInWindow()
            val left = pos.x.roundToInt()
            val top = pos.y.roundToInt()
            bounds = IntRect(left, top, left + it.size.width, top + it.size.height)
        }
    ) {
        anchor()
        if (showing && bounds.width > 0) {
            ProfileDropdownPopup(bounds, visibility, onDismiss) {
                content { action ->
                    if (pending == null && visibility.targetState) {
                        pending = action
                        onDismiss()
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileDropdownPopup(
    anchor: IntRect,
    visibility: MutableTransitionState<Boolean>,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val rowHeight = with(density) { 48.dp.roundToPx() }
    val height = LocalWindowInfo.current.containerSize.height
    val top = WindowInsets.safeDrawing.getTop(density)
    val bottom = height - WindowInsets.safeDrawing.getBottom(density)
    val above = (anchor.top - top).coerceAtLeast(0)
    val below = (bottom - anchor.bottom).coerceAtLeast(0)
    val opensAbove = above >= rowHeight || above >= below
    val maxHeight = with(density) { (if (opensAbove) above else below).toDp() }
    if (maxHeight <= 0.dp) return
    val position = remember(opensAbove) { ProfileDropdownPosition(opensAbove) }
    val modal = modalAppearance()
    val latestDismiss by rememberUpdatedState(onDismiss)
    Popup(position, onDismissRequest = { latestDismiss() }, properties = PopupProperties(focusable = true)) {
        // Keep the native window stationary as the list expands or contracts inside it.
        Box(Modifier.width(with(density) { anchor.width.toDp() }).height(maxHeight)) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { latestDismiss() } })
            AnimatedVisibility(
                visibleState = visibility,
                modifier = Modifier.align(
                    if (opensAbove) Alignment.BottomCenter else Alignment.TopCenter
                ).clipToBounds(),
                enter = slideInVertically(tween(200)) { if (opensAbove) it else -it },
                exit = slideOutVertically(tween(155)) { if (opensAbove) it else -it },
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = CliRadius.shape,
                    color = modal.surface,
                    border = BorderStroke(1.dp, modal.edge),
                    shadowElevation = 4.dp,
                ) {
                    val verticalPadding = ((maxHeight - 48.dp) / 2).coerceIn(0.dp, 4.dp)
                    Column(Modifier.padding(horizontal = 8.dp, vertical = verticalPadding), content = content)
                }
            }
        }
    }
}

private class ProfileDropdownPosition(private val above: Boolean) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val y = if (above) anchorBounds.top - popupContentSize.height else anchorBounds.bottom
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)), y)
    }
}
