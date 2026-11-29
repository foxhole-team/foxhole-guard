package com.foxhole.guard.ui.cli.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.foxhole.core.model.PerAppRoutingMode
import com.foxhole.core.model.Settings
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.components.CliShimmerText
import com.foxhole.guard.ui.cli.components.cliGlyphInkBounds

internal fun cliHeaderModeLabel(settings: Settings): Int = when {
    settings.expert.localSurfaces.http.enabled -> R.string.cli_route_vpn_proxy_server
    settings.expert.perAppRoutingMode == PerAppRoutingMode.FULL_TUNNEL -> R.string.cli_route_vpn_whole_device
    else -> R.string.cli_route_vpn_selected
}

@Composable
internal fun CliConnectionModeText(
    label: String,
    style: TextStyle,
    color: Color,
    modeDescription: String,
    maxLines: Int,
    transitioning: Boolean
) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = modeDescription },
        horizontalArrangement = Arrangement.Center
    ) {
        val textModifier = Modifier.alignByBaseline()
        if (transitioning) {
            CliShimmerText(label, modifier = textModifier, style = style, baseColor = color, maxLines = maxLines)
        } else {
            Text(
                label,
                modifier = textModifier,
                style = style,
                color = color,
                maxLines = maxLines,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun RowScope.CliHomeGlyphIcon(
    icon: Int,
    glyph: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    description: String? = null
) {
    val ink = cliGlyphInkBounds(glyph, style)
    // These 24-unit vectors have vertical padding around their painted paths.
    val opticalScale = if (icon == R.drawable.lin_apps) 24f / 18f else 24f / 20f
    val size = with(LocalDensity.current) { ink.height().coerceAtLeast(1).toDp() }
    Icon(
        painterResource(icon),
        contentDescription = description,
        tint = color,
        modifier = modifier.alignBy { it.measuredHeight - ink.bottom }.size(size).scale(opticalScale)
    )
}
