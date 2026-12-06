package com.foxhole.guard.ui.cli.components

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.CliScreen
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled
import com.foxhole.guard.ui.cli.cliFontSizeForMode
import com.foxhole.guard.ui.cli.cliLabelText
import com.foxhole.guard.ui.cli.cliScaledSp

@Composable
internal fun CliHintBar(
    current: CliScreen,
    onSelect: (CliScreen) -> Unit,
    modifier: Modifier = Modifier,
    screens: List<CliScreen> = CliScreen.entries.filterNot { it == CliScreen.ROUTER },
    optionalOrder: List<String> = emptyList(),
) {
    CliDock(
        current = current,
        onSelect = onSelect,
        screens = screens,
        modifier = modifier,
        optionalOrder = optionalOrder
    )
}

@Composable
private fun CliDock(
    current: CliScreen,
    onSelect: (CliScreen) -> Unit,
    screens: List<CliScreen>,
    modifier: Modifier = Modifier,
    optionalOrder: List<String> = emptyList(),
) {
    val colors = LocalCliColors.current
    val items = remember(screens, optionalOrder) {
        val optionalKeys = optionalDockKeys(screens, optionalOrder)
        val orderedKeys = (optionalOrder + optionalKeys).distinct().filter(optionalKeys::contains)
        orderedDockItems(screens, optionalKeys, orderedKeys)
    }
    val shape = RoundedCornerShape(CLI_DOCK_CORNER)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = CliSpacing.md,
                end = CliSpacing.md,
                top = CLI_DOCK_LIFT_TOP,
                bottom = CLI_DOCK_LIFT_BOTTOM,
            )
            .testTag(CLI_DOCK_TAG),
    ) {
        val itemWidth = maxWidth / items.size
        val compact = itemWidth < CLI_DOCK_COMPACT_ITEM_WIDTH
        CliGlassSurface(
            shape = shape,
            modifier = Modifier
                .fillMaxWidth()
                .cliDockVisualDrop()
                .border(1.dp, colors.accent.copy(alpha = .32f), shape),
        ) {
            androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth(), userScrollEnabled = false) {
                items(items.size, key = { items[it].name }) { index ->
                    val screen = items[index]
                    CliDockItem(
                        screen,
                        screen == current,
                        onSelect,
                        compact,
                        Modifier.width(itemWidth).animateItem()
                    )
                }
            }
        }
    }
}

private fun optionalDockKeys(
    screens: List<CliScreen>,
    optionalOrder: List<String>,
): List<String> =
    buildList {
        if (CliScreen.MAP in screens && "MAP" in optionalOrder) add("MAP")
        if (CliScreen.WEBAPPS in screens) add("WEBAPPS")
        if (CliScreen.STATS in screens) add("STATS")
        if (CliScreen.ROUTER in screens) add("ROUTER")
    }

private fun orderedDockItems(
    screens: List<CliScreen>,
    optionalKeys: List<String>,
    orderedKeys: List<String>,
): List<CliScreen> =
    buildList {
        addAll(screens.filter { it != CliScreen.SETTINGS && it.name !in optionalKeys })
        orderedKeys.forEach { add(CliScreen.valueOf(it)) }
        if (CliScreen.SETTINGS in screens) add(CliScreen.SETTINGS)
    }

@Composable
private fun CliDockItem(
    screen: CliScreen,
    active: Boolean,
    onSelect: (CliScreen) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    CliDockAction(
        icon = dockIcon(screen),
        labelRes = dockLabel(screen),
        tag = cliDockItemTag(screen),
        active = active,
        onClick = { onSelect(screen) },
        compact = compact,
        modifier = modifier
    )
}

@Composable
private fun CliDockAction(
    icon: Int,
    labelRes: Int,
    tag: String,
    active: Boolean,
    onClick: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCliColors.current
    val view = LocalView.current
    val semanticLabel = cliLabelText(stringResource(labelRes))
    val label = semanticLabel.uppercase()
    val tint = if (active) colors.accent else colors.dim
    Column(
        modifier = modifier
            .height(if (compact) CLI_DOCK_MIN_HEIGHT_COMPACT else CLI_DOCK_MIN_HEIGHT)
            .testTag(tag)
            .semantics { selected = active }
            .clip(RoundedCornerShape(CLI_DOCK_CORNER))
            .clickable(
                role = Role.Tab,
            ) {
                if (!active) {
                    val tick = if (Build.VERSION.SDK_INT >= 34) {
                        HapticFeedbackConstants.SEGMENT_TICK
                    } else {
                        HapticFeedbackConstants.CLOCK_TICK
                    }
                    view.performHapticFeedback(tick)
                }
                onClick()
            }
            .padding(
                top = if (compact) {
                    CLI_DOCK_ITEM_PADDING_COMPACT + CLI_DOCK_CONTENT_SHIFT
                } else {
                    CLI_DOCK_ITEM_PADDING + CLI_DOCK_CONTENT_SHIFT
                },
                bottom = if (compact) {
                    CLI_DOCK_ITEM_PADDING_COMPACT - CLI_DOCK_CONTENT_SHIFT
                } else {
                    CLI_DOCK_ITEM_PADDING - CLI_DOCK_CONTENT_SHIFT
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        CliIcon(
            id = icon,
            contentDescription = semanticLabel,
            tint = tint,
            size = if (compact) {
                CLI_DOCK_ICON_SIZE_COMPACT / CLI_ICON_DRAW_SCALE
            } else {
                CLI_DOCK_ICON_SIZE / CLI_ICON_DRAW_SCALE
            },
        )
        Spacer(modifier = Modifier.height(2.dp))
        val labelStyle = cliDockLabelStyle(compact)
        BasicText(
            text = label,
            style = labelStyle.copy(color = tint, textAlign = TextAlign.Center),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(
                minFontSize = cliScaledSp(CLI_DOCK_LABEL_MIN_FONT_SIZE),
                maxFontSize = labelStyle.fontSize,
                stepSize = cliScaledSp(CLI_DOCK_LABEL_FONT_STEP),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CLI_DOCK_LABEL_SIDE_GAP),
        )
    }
}

@Composable
private fun cliDockLabelStyle(compact: Boolean) = CliType.button.copy(
    fontSize = cliFontSizeForMode(
        cliScaledSp(if (compact) 10f else 11f),
        LocalCliPixelArtEnabled.current,
    ),
    lineHeight = cliScaledSp(if (compact) 12f else 13f),
)

private val CLI_DOCK_CORNER = CliRadius.control
private val CLI_DOCK_ICON_SIZE = 24.dp
private val CLI_DOCK_ICON_SIZE_COMPACT = 20.dp

private val CLI_DOCK_COMPACT_ITEM_WIDTH = 52.dp
private val CLI_DOCK_LABEL_SIDE_GAP = 2.dp
private const val CLI_DOCK_LABEL_MIN_FONT_SIZE = 7f
private const val CLI_DOCK_LABEL_FONT_STEP = 0.5f

private val CLI_DOCK_ITEM_PADDING = 9.dp
private val CLI_DOCK_ITEM_PADDING_COMPACT = 7.dp
internal val CLI_DOCK_CONTENT_SHIFT = 2.dp
private val CLI_DOCK_MIN_HEIGHT = 61.dp
private val CLI_DOCK_MIN_HEIGHT_COMPACT = 51.dp
private val CLI_DOCK_LIFT_TOP = 0.dp
private val CLI_DOCK_LIFT_BOTTOM = 0.dp
internal val CliDockVisualDrop = 2.dp

internal const val CLI_DOCK_TAG = "cli_dock"

internal fun cliDockItemTag(screen: CliScreen): String = "cli_dock_${screen.name.lowercase()}"

private fun Modifier.cliDockVisualDrop(): Modifier = drawWithContent {
    translate(top = CliDockVisualDrop.toPx()) {
        this@drawWithContent.drawContent()
    }
}

private fun dockIcon(screen: CliScreen): Int = when (screen) {
    CliScreen.HOME -> R.drawable.lin_home
    CliScreen.PROFILES -> R.drawable.lin_profiles
    CliScreen.APPS -> R.drawable.lin_apps
    CliScreen.MAP -> R.drawable.lin_map
    CliScreen.WEBAPPS -> R.drawable.lin_webapps
    CliScreen.STATS -> R.drawable.lin_stats
    CliScreen.ROUTER -> R.drawable.lin_router
    CliScreen.SETTINGS -> R.drawable.lin_settings
}

private fun dockLabel(screen: CliScreen): Int = when (screen) {
    CliScreen.HOME -> R.string.cli_dock_home
    CliScreen.PROFILES -> R.string.cli_dock_profiles
    CliScreen.APPS -> R.string.cli_dock_apps
    CliScreen.MAP -> R.string.cli_dock_map
    CliScreen.WEBAPPS -> R.string.cli_dock_webapps
    CliScreen.STATS -> R.string.cli_dock_stats
    CliScreen.ROUTER -> R.string.guard_router_dock_title
    CliScreen.SETTINGS -> R.string.cli_dock_settings
}

@Composable
internal fun CliDivider(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    CliPixelStitch(
        alpha = 0.7f,
        color = color,
        modifier = modifier.cliPanelRowContentPadding(),
    )
}

@Composable
internal fun CliRowDivider(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    CliPixelStitch(
        alpha = 0.35f,
        color = color,
        modifier = modifier
            .cliPanelRowContentPadding()
            .padding(vertical = 3.dp),
    )
}

@Composable
internal fun CliSectionDivider(modifier: Modifier = Modifier) {
    CliPixelStitch(alpha = 0.5f, modifier = modifier.padding(vertical = CliSpacing.xs))
}

@Composable
internal fun CliHomeSectionGap(modifier: Modifier = Modifier) {
    Spacer(modifier = modifier.height(CliSpacing.sm))
}

@Composable
private fun CliPixelStitch(
    alpha: Float,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    val colors = LocalCliColors.current
    val stitchColor = (if (color == Color.Unspecified) colors.border else color).copy(alpha = alpha)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp),
    ) {
        val dash = 2.dp.toPx()
        val gap = 2.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawRect(
                color = stitchColor,
                topLeft = Offset(x, 0f),
                size = Size(minOf(dash, size.width - x), size.height),
            )
            x += dash + gap
        }
    }
}
