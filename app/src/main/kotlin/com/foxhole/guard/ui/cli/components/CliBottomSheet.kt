package com.foxhole.guard.ui.cli.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import com.foxhole.guard.ui.cli.CliColors
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliTopNoticeHost
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled
import com.foxhole.guard.ui.cli.cliHeadingOpticalOffsetFor
import com.foxhole.guard.ui.cli.cliHeadingText
import com.foxhole.guard.ui.motion.LocalModalSurface
import com.foxhole.guard.ui.motion.modalAppearance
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
    val bodyMaxHeight = (LocalConfiguration.current.screenHeightDp * CLI_SHEET_MAX_BODY_FRACTION).dp
    val requestedHeight = requestedSheetHeight(heightFraction)
    val density = LocalDensity.current
    val navigationPadding = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val bodyScrollState = rememberScrollState()
    val resolvedHeaderIconRole = cliModalHeaderIconRoleFor(headerIconRole, icon)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val noticeHandoff = sheetState.isVisible && sheetState.targetValue == SheetValue.Hidden
    val dismissRequests = rememberCliBottomSheetDismissRequests(sheetState, onDismiss)
    val requestDismiss = dismissRequests.now
    val requestDismissAfter = dismissRequests.afterHidden
    LaunchedEffect(autoDismissAfterMillis) {
        autoDismissAfterMillis?.let { holdMillis ->
            delay(holdMillis)
            requestDismiss()
        }
    }
    val modal = modalAppearance()
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(
        topStart = CliRadius.sheet,
        topEnd = CliRadius.sheet
    )
    ModalBottomSheet(
        onDismissRequest = requestDismiss,
        modifier = modifier,
        sheetState = sheetState,
        sheetGesturesEnabled = sheetGesturesEnabled,
        shape = shape,
        containerColor = modal.surface,
        contentColor = colors.fg,
        scrimColor = modal.scrim,
        contentWindowInsets = { if (requestedHeight != null) WindowInsets(0) else BottomSheetDefaults.windowInsets },
        dragHandle = null,
    ) {
        com.foxhole.guard.ui.motion.ModalStatusBarIcons(modal.scrim)
        CliTopNoticeHost(closing = noticeHandoff)
        CompositionLocalProvider(
            LocalModalSurface provides modal.surface,
            LocalCliColors provides colors.copy(dim = modal.secondary, faint = modal.faint),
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
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (requestedHeight != null) Modifier.weight(1f) else Modifier)
                        .padding(
                            start = CliSpacing.lg,
                            end = CliSpacing.lg,
                            top = CliSpacing.md,
                            bottom = CliSpacing.lg
                        ),
                ) {
                    if (title == null && showCloseAction) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            CliSheetCloseIcon(requestDismiss, closeEnabled, closeLabel)
                        }
                    }
                    CliSheetHeading(
                        icon,
                        if (showCloseAction) {
                            {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    trailing?.invoke()
                                    CliSheetCloseIcon(
                                        requestDismiss,
                                        closeEnabled,
                                        closeLabel,
                                        if (closeActionTag == null) Modifier else Modifier.testTag(closeActionTag)
                                    )
                                }
                            }
                        } else {
                            trailing
                        },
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
                    androidx.compose.runtime.CompositionLocalProvider(LocalCliFooterActions provides true) {
                        footerContent?.invoke(this)
                        if (footerAction != null) {
                            Spacer(modifier = Modifier.height(CliSpacing.md))
                            Row(Modifier.fillMaxWidth(), content = footerAction.content)
                        }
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
        val titleStyle = cliModalTitleStyle(shownTitle)
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = CliTopBarControlSize).zIndex(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                CliModalHeadingIcon(icon, resolvedHeaderIconRole, colors)
                Spacer(modifier = Modifier.width(CliModalHeadingGap))
            }
            Text(
                text = shownTitle,
                style = titleStyle,
                color = colors.fg,
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = trailing != null)
                    .offset(y = cliHeadingOpticalOffsetFor(shownTitle, pixelArtEnabled)),
            )
            if (trailing != null) {
                Spacer(modifier = Modifier.width(CliSpacing.xs))
                CompositionLocalProvider(com.foxhole.guard.ui.motion.LocalSoftHeader provides true) {
                    trailing()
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
                    if (sheetState.isVisible || sheetState.targetValue != SheetValue.Hidden) {
                        sheetState.hide()
                    }
                    if (!sheetState.isVisible) {
                        if (afterHidden == null) currentOnDismiss() else afterHidden()
                    }
                } finally {
                    dismissInProgress = false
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

@Composable
internal fun cliModalTitleStyle(text: String): androidx.compose.ui.text.TextStyle {
    val style = cliToolbarTitleStyle(text, capHeight = 15.dp)
    return style.copy(lineHeight = style.fontSize * 1.4f)
}

@Composable
internal fun CliModalHeadingIcon(icon: Int, role: CliSheetHeaderIconRole, colors: CliColors) {
    androidx.compose.material3.Icon(
        androidx.compose.ui.res.painterResource(icon),
        null,
        Modifier.offset(y = (-2).dp).size(cliModalHeaderIconSizeFor(role)),
        tint = when {
            icon == R.drawable.lin_trash -> colors.err
            role == CliSheetHeaderIconRole.INFORMATION -> colors.info
            else -> colors.accent
        },
    )
}

internal val CliModalHeadingGap = 4.dp

internal fun cliModalHeaderIconSizeFor(
    @Suppress("UNUSED_PARAMETER") role: CliSheetHeaderIconRole,
): Dp = 22.dp

@Composable
internal fun CliSheetCloseIcon(
    onClick: () -> Unit,
    enabled: Boolean = true,
    label: String? = null,
    modifier: Modifier = Modifier
) {
    com.foxhole.guard.ui.motion.SheetIconButton(onClick = onClick, enabled = enabled, modifier = modifier) {
        CliIcon(
            id = R.drawable.lin_cross,
            contentDescription = label ?: stringResource(R.string.cli_common_close_action),
            tint = LocalCliColors.current.fg,
            size = 20.dp
        )
    }
}

internal fun cliModalSurfaceColor(appearance: PanelAppearance, panelColor: Color): Color =
    if (appearance == PanelAppearance.DARK) Color.Black else panelColor

private const val CLI_SHEET_MAX_BODY_FRACTION = 0.72f
