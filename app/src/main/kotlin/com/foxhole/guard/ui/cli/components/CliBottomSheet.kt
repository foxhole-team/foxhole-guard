package com.foxhole.guard.ui.cli.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.foxhole.core.model.PanelAppearance
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CLI_ICON_OPTICAL_OFFSET
import com.foxhole.guard.ui.cli.CliColors
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliTopNoticeHost
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPanelAppearance
import com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled
import com.foxhole.guard.ui.cli.cliHeadingOpticalOffsetFor
import com.foxhole.guard.ui.cli.cliHeadingText
import com.foxhole.guard.ui.cli.cliTitleStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("LongMethod")
internal fun CliBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    @DrawableRes icon: Int? = null,
    headerIconRole: CliSheetHeaderIconRole = CliSheetHeaderIconRole.DEFAULT,
    trailing: (@Composable () -> Unit)? = null,
    sheetGesturesEnabled: Boolean = true,
    contentScrollEnabled: Boolean = true,
    closeAction: CliSheetCloseAction = CliSheetCloseAction.Default,
    autoDismissAfterMillis: Long? = null,
    footerAction: CliSheetFooterAction? = null,
    footerContent: (@Composable ColumnScope.() -> Unit)? = null,
    heightFraction: Float? = null,
    titleMaxLines: Int = 2,
    content: @Composable ColumnScope.() -> Unit,
) {
    val closeActionTag = closeAction.tag
    val closeLabel = closeAction.label
    val closeEnabled = closeAction.enabled
    val showCloseAction = closeAction.visible ?: LocalCliDefaultSheetClose.current
    val colors = LocalCliColors.current
    val pixelArtEnabled = LocalCliPixelArtEnabled.current
    val appearance = LocalCliPanelAppearance.current
    val sheetShape = RoundedCornerShape(topStart = CliRadius.sheet, topEnd = CliRadius.sheet)
    val bodyMaxHeight = (LocalConfiguration.current.screenHeightDp * CLI_SHEET_MAX_BODY_FRACTION).dp
    val requestedHeight = requestedSheetHeight(heightFraction)
    val density = LocalDensity.current
    val navigationPadding = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val bodyScrollState = rememberScrollState()
    val resolvedHeaderIconRole = cliModalHeaderIconRoleFor(headerIconRole, icon)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val noticeHandoffBinding = remember { mutableStateOf(false) }
    var noticeHandoff by noticeHandoffBinding
    val sheetMotionSpec = MaterialSheetMotion.slowSpatialSpec()
    val dismissRequests = rememberCliBottomSheetDismissRequests(sheetState, onDismiss)
    val requestDismiss = dismissRequests.now
    val requestDismissAfter = dismissRequests.afterHidden
    LaunchedEffect(autoDismissAfterMillis) {
        autoDismissAfterMillis?.let { holdMillis ->
            delay(holdMillis)
            requestDismiss()
        }
    }
    ModalBottomSheet(
        onDismissRequest = requestDismiss,
        modifier = modifier,
        shape = sheetShape,
        sheetState = sheetState,
        sheetGesturesEnabled = sheetGesturesEnabled,
        containerColor = cliModalSurfaceColor(appearance, colors.panel),
        contentColor = colors.fg,
        scrimColor = colors.bg.copy(alpha = 0.72f),
        contentWindowInsets = { if (requestedHeight != null) WindowInsets(0) else BottomSheetDefaults.windowInsets },
        dragHandle = if (requestedHeight == null) ({ CliSheetHandle() }) else null,
    ) {
        CliTopNoticeHost(closing = noticeHandoff)
        ObserveCliSheetMotion(sheetState, noticeHandoffBinding, sheetMotionSpec)
        CompositionLocalProvider(
            LocalCliHeaderActionOffset provides 0.dp,
            LocalCliBottomSheetDismissRequest provides requestDismiss,
            LocalCliBottomSheetDismissAfter provides requestDismissAfter,
        ) {
            // Constrain sheet content, never the outer anchor layout's full-screen constraints.
            Column(
                Modifier.fillMaxWidth().then(
                    if (requestedHeight != null) {
                        Modifier.height(requestedHeight).padding(bottom = navigationPadding)
                    } else {
                        Modifier
                    }
                )
            ) {
                if (requestedHeight != null) CliSheetHandle()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (requestedHeight != null) Modifier.weight(1f) else Modifier)
                        .padding(horizontal = CliSpacing.md)
                        .padding(bottom = CliSpacing.lg),
                ) {
                    CliSheetHeading(
                        icon,
                        trailing,
                        titleMaxLines,
                        colors,
                        pixelArtEnabled,
                        resolvedHeaderIconRole,
                        title
                    )
                    CliSheetScrollableContent(
                        contentScrollEnabled,
                        footerContent,
                        heightFraction,
                        content,
                        bodyMaxHeight,
                        bodyScrollState
                    )
                    footerContent?.invoke(this)
                    if (showCloseAction || footerAction != null) {
                        Spacer(modifier = Modifier.height(CliSpacing.md))
                        CliSheetFooter(
                            footerAction,
                            requestDismiss,
                            closeLabel,
                            closeActionTag,
                            closeEnabled,
                            showCloseAction
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun requestedSheetHeight(heightFraction: Float?): Dp? =
    heightFraction?.let { fraction ->
        require(fraction > 0f && fraction <= .85f)
        LocalConfiguration.current.screenHeightDp.dp * fraction
    }

@Composable
private fun CliSheetHeading(
    icon: Int?,
    trailing: (@Composable () -> Unit)?,
    titleMaxLines: Int,
    colors: CliColors,
    pixelArtEnabled: Boolean,
    resolvedHeaderIconRole: CliSheetHeaderIconRole,
    title: String?,
) {
    if (title != null) {
        val shownTitle = cliHeadingText(title)
        Row(modifier = Modifier.zIndex(1f), verticalAlignment = Alignment.Top) {
            if (icon != null) {
                val headerIconSize = cliModalHeaderIconSizeFor(resolvedHeaderIconRole)
                Box(
                    modifier = Modifier
                        .width(headerIconSize)
                        .height(CliHeaderControlSlotHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    CliIcon(
                        id = icon,
                        contentDescription = null,
                        size = headerIconSize,
                        tint = when {
                            icon == R.drawable.lin_trash -> colors.err
                            resolvedHeaderIconRole == CliSheetHeaderIconRole.INFORMATION -> colors.info
                            else -> colors.accent
                        },
                        modifier = Modifier.offset(
                            y = cliModalHeaderIconOffsetFor(
                                shownTitle,
                                resolvedHeaderIconRole,
                                pixelArtEnabled,
                            ),
                        ),
                    )
                }
                Spacer(modifier = Modifier.width(CliSpacing.xs))
            }
            Text(
                text = shownTitle,
                style = cliTitleStyle(shownTitle),
                color = colors.fg,
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = trailing != null)
                    .offset(y = cliHeadingOpticalOffsetFor(shownTitle, pixelArtEnabled)),
            )
            if (trailing != null) {
                Spacer(modifier = Modifier.width(CliSpacing.xs))
                // The sheet grip leaves a clear 20 dp above the trailing end of the title.
                // Finish the action before the first body row without extending the header.
                val lift = (CliTopBarControlSize - CliHeaderControlSlotHeight - CliSpacing.sm).coerceAtLeast(
                    0.dp
                )
                Box(
                    modifier = Modifier
                        .height(CliHeaderControlSlotHeight)
                        .offset(y = -lift)
                        .wrapContentHeight(Alignment.Top, unbounded = true),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    val iconOffset = lift + (CliHeaderControlSlotHeight - CliTopBarControlSize) / 2 +
                        cliModalHeaderControlOffsetFor(shownTitle, pixelArtEnabled)
                    CompositionLocalProvider(
                        LocalCliHeaderActionOffset provides iconOffset
                    ) { trailing() }
                }
            }
        }
        Spacer(modifier = Modifier.height(CliSpacing.sm))
    }
}

@Composable
private fun ColumnScope.CliSheetScrollableContent(
    contentScrollEnabled: Boolean,
    footerContent: (@Composable ColumnScope.() -> Unit)?,
    heightFraction: Float?,
    content: @Composable ColumnScope.() -> Unit,
    bodyMaxHeight: Dp,
    bodyScrollState: ScrollState,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (footerContent == null && heightFraction == null) {
                    Modifier
                } else {
                    Modifier.weight(
                        1f,
                        fill = heightFraction != null
                    )
                }
            )
            .heightIn(max = bodyMaxHeight)
            .then(
                if (contentScrollEnabled) {
                    Modifier.verticalScroll(bodyScrollState)
                } else {
                    Modifier
                },
            ),
        content = content,
    )
}

@Composable
private fun CliSheetFooter(
    action: CliSheetFooterAction?,
    onDismiss: () -> Unit,
    closeLabel: String?,
    closeActionTag: String?,
    closeEnabled: Boolean,
    showCloseAction: Boolean,
) {
    if (action == null) {
        CliModalCloseButton(
            onClick = onDismiss,
            enabled = closeEnabled,
            label = closeLabel,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (closeActionTag == null) Modifier else Modifier.testTag(closeActionTag),
                ),
        )
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CliSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (action is CliSheetFooterAction.Leading) action.content(this)
            if (showCloseAction) {
                CliModalCloseButton(
                    onClick = onDismiss,
                    enabled = closeEnabled,
                    label = closeLabel,
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (closeActionTag == null) Modifier else Modifier.testTag(closeActionTag),
                        ),
                )
            }
            if (action is CliSheetFooterAction.Trailing) action.content(this)
        }
    }
}

private data class CliBottomSheetDismissRequests(
    val now: () -> Unit,
    val afterHidden: (() -> Unit) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberCliBottomSheetDismissRequests(
    sheetState: SheetState,
    onDismiss: () -> Unit,
): CliBottomSheetDismissRequests {
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var dismissInProgress by remember { mutableStateOf(false) }
    val dismissSheet: ((() -> Unit)?) -> Unit = { afterHidden ->
        if (!dismissInProgress) {
            dismissInProgress = true
            scope.launch {
                try {
                    if (sheetState.isVisible) {
                        sheetState.hide()
                    }
                } finally {
                    if (sheetState.isVisible) {
                        dismissInProgress = false
                    } else if (afterHidden == null) {
                        currentOnDismiss()
                    } else {
                        afterHidden()
                    }
                }
            }
        }
    }
    return CliBottomSheetDismissRequests(
        now = { dismissSheet(null) },
        afterHidden = { action -> dismissSheet(action) },
    )
}

internal val LocalCliDefaultSheetClose = staticCompositionLocalOf { true }

internal val LocalCliBottomSheetDismissRequest = staticCompositionLocalOf<() -> Unit> {
    error("CliBottomSheet dismiss request is unavailable")
}

internal val LocalCliBottomSheetDismissAfter = staticCompositionLocalOf<(() -> Unit) -> Unit> {
    error("CliBottomSheet deferred dismiss request is unavailable")
}

internal enum class CliSheetHeaderIconRole {
    DEFAULT,
    INFORMATION,
}

internal fun cliModalHeaderIconRoleFor(
    role: CliSheetHeaderIconRole,
    @DrawableRes icon: Int?,
): CliSheetHeaderIconRole = when {
    role == CliSheetHeaderIconRole.INFORMATION -> CliSheetHeaderIconRole.INFORMATION
    icon == R.drawable.lin_info || icon == R.drawable.lin_help -> CliSheetHeaderIconRole.INFORMATION
    else -> CliSheetHeaderIconRole.DEFAULT
}

internal fun cliModalHeaderIconSizeFor(
    @Suppress("UNUSED_PARAMETER") role: CliSheetHeaderIconRole,
): Dp = CLI_SECTION_HEADER_ICON_SIZE

internal fun cliModalHeaderIconOffsetFor(
    text: String,
    @Suppress("UNUSED_PARAMETER") role: CliSheetHeaderIconRole = CliSheetHeaderIconRole.DEFAULT,
    pixelArtEnabled: Boolean = true,
): Dp = cliModalHeaderControlOffsetFor(text, pixelArtEnabled) + CLI_MODAL_HEADER_ICON_LIFT

internal fun cliModalHeaderControlOffsetFor(
    text: String,
    pixelArtEnabled: Boolean = true,
): Dp = cliHeadingOpticalOffsetFor(text, pixelArtEnabled) - CLI_ICON_OPTICAL_OFFSET

internal val CLI_MODAL_HEADER_ICON_LIFT = (-2).dp

@Composable
internal fun CliModalCloseButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    dimWhenDisabled: Boolean = true,
) {
    CliButton(
        label = label ?: stringResource(R.string.cli_common_close_action),
        color = LocalCliColors.current.accent,
        enabled = enabled,
        dimWhenDisabled = dimWhenDisabled,
        onClick = onClick,
        modifier = modifier,
    )
}

internal fun cliModalSurfaceColor(appearance: PanelAppearance, panelColor: Color): Color =
    if (appearance == PanelAppearance.DARK) Color.Black else panelColor

private const val CLI_SHEET_MAX_BODY_FRACTION = 0.72f
private val CLI_SHEET_EDGE_RIM = 1.dp

@Composable
private fun CliSheetHandle() {
    val colors = LocalCliColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(CLI_SHEET_EDGE_RIM)
                .background(colors.border),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(PaddingValues(vertical = CliSpacing.sm)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(
                modifier = Modifier
                    .width(32.dp)
                    .height(3.dp)
                    .background(colors.faint, RoundedCornerShape(CliRadius.hairline)),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ObserveCliSheetMotion(
    sheetState: SheetState,
    noticeHandoffBinding: MutableState<Boolean>,
    sheetMotionSpec: FiniteAnimationSpec<Float?>?,
) {
    var noticeHandoff by noticeHandoffBinding
    SideEffect {
        if (sheetState.targetValue == SheetValue.Expanded) {
            noticeHandoff = false
        } else if (sheetState.isVisible && sheetState.targetValue == SheetValue.Hidden) noticeHandoff = true
        MaterialSheetMotion.applySlowSpatialSpec(sheetState, sheetMotionSpec)
    }
}
