package com.foxhole.guard.ui.cli.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled
import com.foxhole.guard.ui.cli.cliHeadingText
import com.foxhole.guard.ui.cli.cliScaledSp
import com.foxhole.guard.ui.cli.cliScreenTitleStyle

@Composable
internal fun CliScreenHeader(
    label: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    iconGlyph: String? = null,
    suffix: String? = null,
    titleColor: Color = Color.Unspecified,
    iconColor: Color = Color.Unspecified,
    titleMaxLines: Int = 2,
    centeredTitle: Boolean = false,
    modalTitle: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalCliColors.current
    val pixelArtEnabled = LocalCliPixelArtEnabled.current
    val iconSize = cliScreenHeaderGlyphSize()
    val shownLabel = cliHeadingText(label)
    val titleStyle = if (modalTitle) cliModalTitleStyle(shownLabel) else cliToolbarTitleStyle(shownLabel)
    val placement = cliToolbarPlacement(shownLabel, titleStyle)
    val actionOffset = placement.controlOffset
    val leadingWidth = cliHeaderLeadingWidth(centeredTitle, modalTitle)
    val resolvedTitleColor = if (titleColor == Color.Unspecified) colors.accent else titleColor
    val resolvedIconColor = if (iconColor == Color.Unspecified) colors.accent else iconColor
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CliScreenHeaderContentHeight),
            verticalAlignment = Alignment.Top,
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .width(leadingWidth)
                        .padding(top = actionOffset)
                        .height(CliScreenHeaderContentHeight),
                    contentAlignment = if (modalTitle && !centeredTitle) Alignment.CenterStart else Alignment.Center,
                ) {
                    if (modalTitle) {
                        CliModalHeadingIcon(
                            icon,
                            cliModalHeaderIconRoleFor(CliSheetHeaderIconRole.DEFAULT, icon),
                            colors
                        )
                    } else {
                        CliIcon(
                            id = icon,
                            contentDescription = null,
                            size = iconSize,
                            tint = resolvedIconColor,
                        )
                    }
                }
            } else if (iconGlyph != null) {
                Box(
                    modifier = Modifier
                        .width(leadingWidth)
                        .padding(top = actionOffset)
                        .height(CliScreenHeaderContentHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = iconGlyph,
                        style = CliType.small.copy(
                            fontSize = cliTopBarGlyphTextSizeFor(pixelArtEnabled),
                            lineHeight = cliTopBarGlyphTextSizeFor(pixelArtEnabled),
                        ),
                        color = resolvedIconColor,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = shownLabel,
                style = titleStyle,
                color = resolvedTitleColor,
                textAlign = if (centeredTitle) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .cliToolbarTextSlot(placement),
            )
            if (suffix != null) {
                Box(
                    modifier = Modifier.padding(top = actionOffset).height(CliScreenHeaderContentHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = " · $suffix",
                        style = CliType.small,
                        color = colors.dim,
                        maxLines = 1,
                    )
                }
            }
            if (trailing != null) {
                Box(
                    modifier = Modifier.then(if (centeredTitle) Modifier.width(CliTopBarControlSize) else Modifier)
                        .padding(top = actionOffset).height(CliTopBarControlSize),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    CompositionLocalProvider(LocalCliHeaderActionOffset provides 0.dp, content = trailing)
                }
            }
        }
        Spacer(modifier = Modifier.height(CliScreenHeaderBottomGap))
    }
}

private fun cliHeaderLeadingWidth(centered: Boolean, modal: Boolean): Dp = when {
    centered -> CliTopBarControlSize
    modal -> 22.dp + CliModalHeadingGap
    else -> CLI_SCREEN_HEADER_LEADING_SLOT_WIDTH
}

internal data class CliToolbarPlacement(val textTop: Dp, val controlOffset: Dp, val inkBottom: Dp)

internal fun Modifier.cliToolbarTextSlot(placement: CliToolbarPlacement): Modifier = layout { measurable, constraints ->
    val child = measurable.measure(constraints.copy(minHeight = 0))
    val y = placement.textTop.roundToPx()
    val last = child[LastBaseline]
    val bottom = if (last == AlignmentLine.Unspecified) child.height else last + placement.inkBottom.roundToPx()
    val height = maxOf((CliTopBarControlSize + placement.controlOffset).roundToPx(), y + bottom)
    layout(child.width, height.coerceIn(constraints.minHeight, constraints.maxHeight)) { child.placeRelative(0, y) }
}

@Composable
internal fun cliToolbarPlacement(title: String, style: TextStyle): CliToolbarPlacement {
    val line = title.substringBefore('\n').ifEmpty { "H" }
    val measurer = rememberTextMeasurer()
    val baseline = remember(measurer, line, style) {
        measurer.measure(line, style, softWrap = false).firstBaseline
    }
    val script = line.firstOrNull(Char::isLetter)?.let { Character.UnicodeScript.of(it.code) }
    val hasCaps = script == Character.UnicodeScript.LATIN || script == Character.UnicodeScript.CYRILLIC
    val ink = cliGlyphInkBounds(line, style)
    // Center the controls on the capital bodies. Reserve extra space only for ink above the line.
    val body = if (hasCaps) cliGlyphInkBounds("H", style) else ink
    return with(LocalDensity.current) {
        val center = (baseline + body.exactCenterY()).toDp()
        val opticalCenter = maxOf(CliTopBarControlSize / 2, (body.exactCenterY() - ink.top).toDp())
        CliToolbarPlacement(opticalCenter - center, opticalCenter - CliTopBarControlSize / 2, ink.bottom.toDp())
    }
}

@Composable
internal fun cliToolbarTitleStyle(
    text: String,
    capHeight: Dp = CLI_TOOLBAR_CAP_HEIGHT
): androidx.compose.ui.text.TextStyle {
    val style = cliScreenTitleStyle(text)
    val cap = cliGlyphInkBounds("H", style).height().coerceAtLeast(1)
    val size = with(LocalDensity.current) { capHeight.toPx() * fontScale / cap }
    return style.copy(
        fontSize = style.fontSize * size,
        lineHeight = style.lineHeight * size,
        platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = true),
    )
}

internal val CliHeaderControlSlotHeight = CliSectionHeaderControlSize
internal val CLI_SCREEN_HEADER_ICON_SIZE = 22.dp
private val CLI_TOOLBAR_CAP_HEIGHT = 17.dp

private val CLI_SCREEN_HEADER_LEADING_SLOT_WIDTH = 25.dp

@Composable
internal fun cliScreenHeaderGlyphSize(): Dp {
    val pixelArtEnabled = LocalCliPixelArtEnabled.current
    return LocalCliIconMetricOverrides.current.screenHeaderIconSize
        ?: cliTopBarGlyphSizeFor(pixelArtEnabled)
}

internal fun cliTopBarGlyphSizeFor(
    @Suppress("UNUSED_PARAMETER") pixelArtEnabled: Boolean,
): Dp = CLI_SCREEN_HEADER_ICON_SIZE

private fun cliTopBarGlyphTextSizeFor(
    @Suppress("UNUSED_PARAMETER") pixelArtEnabled: Boolean,
) = cliScaledSp(15f)

internal val CliHomeMarkSize = 29.dp
internal val CliToolbarFaceSize = 29.dp
internal val CliHeaderEdgeOffset = (CliTopBarControlSize - CliToolbarFaceSize) / 2
internal val CliScreenHeaderContentHeight = CliTopBarControlSize
internal val CliScreenHeaderBottomGap = 0.dp

@Composable
internal fun CliBackRow(
    label: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCliColors.current
    val shownLabel = cliHeadingText(label)
    val style = cliToolbarTitleStyle(shownLabel)
    val placement = cliToolbarPlacement(shownLabel, style)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .cliPressable(onClick = onBack),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CliScreenHeaderContentHeight),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                Modifier.padding(top = placement.controlOffset).height(CliTopBarControlSize),
                contentAlignment = Alignment.Center
            ) {
                Text(text = "← ", style = CliType.body, color = colors.accent)
            }
            Text(
                text = shownLabel,
                style = style,
                color = colors.dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Top).cliToolbarTextSlot(placement),
            )
        }
        Spacer(modifier = Modifier.height(CliScreenHeaderBottomGap))
    }
}
