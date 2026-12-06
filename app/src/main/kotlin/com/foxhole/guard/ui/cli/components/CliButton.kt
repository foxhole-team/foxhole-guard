package com.foxhole.guard.ui.cli.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foxhole.guard.ui.cli.CliMotion
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliOutlineOnly
import com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled
import com.foxhole.guard.ui.cli.cliFontSizeForMode
import com.foxhole.guard.ui.cli.cliHeadingText
import com.foxhole.guard.ui.cli.cliScaledSp
import com.foxhole.guard.ui.motion.SoftActionSurface
import com.foxhole.guard.ui.motion.softButtonInk
import com.foxhole.guard.ui.motion.softButtonTone

@Composable
internal fun cliButtonClick(onClick: () -> Unit): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return {
        haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
        onClick()
    }
}

internal val LocalCliFooterActions = androidx.compose.runtime.staticCompositionLocalOf { false }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CliButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    @DrawableRes icon: Int? = null,
    iconContent: (@Composable (Color) -> Unit)? = null,
    filled: Boolean = false,
    enabled: Boolean = true,
    dimWhenDisabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    animatedLabel: Boolean = false,
    hapticOnClick: Boolean = true,
    labelLines: Int = 1,
    iconOffsetY: Dp = CLI_BUTTON_LEADING_ICON_DROP,
) {
    val tap = if (enabled && hapticOnClick) cliButtonClick(onClick) else onClick
    val colors = LocalCliColors.current
    val tint = if (color == Color.Unspecified) colors.accent else color
    val emphasis = cliButtonEmphasis(enabled, dimWhenDisabled)
    val strong = filled || color == colors.ok || color == colors.err
    val activeFace = if (strong) tint else softButtonTone(colors.panelAlt, tint)
    val face = lerp(colors.panel, activeFace, emphasis.fillAlpha)
    val guiInk = softButtonInk(face, if (strong) colors.bg else if (color == Color.Unspecified) colors.fg else tint)
    val labelColor = if (LocalCliOutlineOnly.current) softButtonInk(colors.bg, guiInk) else guiInk
    SoftActionSurface(
        onClick = tap,
        onLongClick = onLongClick,
        face = face,
        ink = labelColor,
        enabled = enabled,
        modifier = modifier.then(if (LocalCliFooterActions.current) Modifier.heightIn(min = 56.dp) else Modifier),
        padding = PaddingValues(horizontal = 12.dp, vertical = CliSpacing.md),
    ) {
        CliButtonLabelRow(
            label = label,
            icon = icon,
            iconContent = iconContent,
            content = labelColor,
            contentAlpha = emphasis.contentAlpha,
            animatedLabel = animatedLabel,
            labelLines = labelLines,
            iconOffsetY = iconOffsetY,
        )
    }
}

@Composable
private fun CliButtonLabelRow(
    label: String,
    @DrawableRes icon: Int?,
    iconContent: (@Composable (Color) -> Unit)?,
    content: Color,
    contentAlpha: Float,
    animatedLabel: Boolean,
    labelLines: Int,
    iconOffsetY: Dp,
) {
    val shownLabel = cliHeadingText(label)
    Row(
        modifier = Modifier.alpha(contentAlpha),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CliButtonLeadingIcon(icon = icon, iconContent = iconContent, tint = content, offsetY = iconOffsetY)
        when {
            animatedLabel -> CliShimmerText(
                text = shownLabel,
                style = CliType.button,
                baseColor = content,
                maxLines = 1,
            )
            else -> BasicText(
                text = shownLabel,
                style = CliType.button.copy(
                    color = content,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                ),
                minLines = labelLines,
                maxLines = labelLines,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = BUTTON_LABEL_MIN_FONT,
                    maxFontSize = CliType.button.fontSize,
                    stepSize = BUTTON_LABEL_FONT_STEP,
                ),
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun CliButtonLeadingIcon(
    @DrawableRes icon: Int?,
    iconContent: (@Composable (Color) -> Unit)?,
    tint: Color,
    offsetY: Dp,
) {
    val iconModifier = Modifier
        .size(CLI_BUTTON_LEADING_ICON_SIZE)
        .offset(y = offsetY)
    when {
        icon != null ->
            CliIcon(
                id = icon,
                contentDescription = null,
                size = CLI_BUTTON_LEADING_ICON_SIZE,
                tint = tint,
                modifier = iconModifier,
            )

        iconContent != null -> Box(
            modifier = iconModifier.graphicsLayer {
                scaleX = CLI_ICON_DRAW_SCALE
                scaleY = CLI_ICON_DRAW_SCALE
            },
            contentAlignment = Alignment.Center,
        ) {
            iconContent(tint)
        }
        else -> return
    }
    Spacer(modifier = Modifier.width(5.dp))
}

internal val CLI_BUTTON_LEADING_ICON_SIZE = 18.dp
internal val CLI_BUTTON_LEADING_ICON_DROP = (-1).dp

internal data class CliButtonEmphasis(
    val fillAlpha: Float,
    val contentAlpha: Float,
)

internal fun cliButtonEmphasis(
    enabled: Boolean,
    dimWhenDisabled: Boolean,
): CliButtonEmphasis =
    if (enabled || !dimWhenDisabled) {
        CliButtonEmphasis(fillAlpha = 1f, contentAlpha = 1f)
    } else {
        CliButtonEmphasis(
            fillAlpha = DISABLED_FILL_ALPHA,
            contentAlpha = DISABLED_CONTENT_ALPHA,
        )
    }

private const val DISABLED_FILL_ALPHA = 0.58f
private const val DISABLED_CONTENT_ALPHA = 0.55f

@Composable
internal fun CliChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    selected: Boolean = false,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val colors = LocalCliColors.current
    val description = contentDescription
    val tint = if (color == Color.Unspecified) colors.dim else color
    val face = softButtonTone(colors.panelAlt, tint, selected)
    SoftActionSurface(
        onClick = onClick,
        face = if (enabled) face else colors.panel,
        ink = softButtonInk(face, tint),
        modifier = modifier.semantics {
            this.selected = selected
            if (description != null) this.contentDescription = description
        },
        enabled = enabled,
        shape = CliRadius.shape,
        selected = selected,
        padding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
    ) {
        val labelColor by animateColorAsState(
            targetValue = if (selected && enabled) tint else colors.dim,
            animationSpec = CliMotion.standard(),
            label = "cliChipLabel",
        )
        Text(
            text = cliHeadingText(label),
            style = CliType.button.copy(
                fontSize = cliFontSizeForMode(
                    CliType.small.fontSize,
                    LocalCliPixelArtEnabled.current,
                ),
                lineHeight = CliType.small.lineHeight,
            ),
            color = labelColor,
            maxLines = 1,
        )
    }
}

private val BUTTON_LABEL_MIN_FONT = cliScaledSp(11f)
private val BUTTON_LABEL_FONT_STEP = 0.5.sp

@Composable
internal fun Modifier.cliPressable(
    enabled: Boolean = true,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier {
    val colors = LocalCliColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    return this
        .clip(CLI_PRESS_SHAPE)
        .background(if (pressed && enabled) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = onClick,
        )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.cliCombinedPressable(
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val colors = LocalCliColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    return this
        .clip(CLI_PRESS_SHAPE)
        .background(if (pressed && enabled) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
        .combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onLongClick = onLongClick,
            onClick = onClick,
        )
}

private val CLI_PRESS_SHAPE = RoundedCornerShape(CliRadius.control)
