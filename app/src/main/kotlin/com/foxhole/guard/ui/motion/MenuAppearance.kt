package com.foxhole.guard.ui.motion

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliOutlineOnly

@Composable
internal fun menuSurface(fill: Color, opaque: Boolean = false): Color = when {
    !(LocalCliOutlineOnly.current) -> fill
    opaque -> LocalCliColors.current.bg
    else -> Color.Transparent
}

internal fun ColorScheme.outlineSurfaces(enabled: Boolean, base: Color): ColorScheme =
    if (!enabled) {
        this
    } else {
        copy(
            surface = base, surfaceTint = Color.Transparent, surfaceVariant = base,
            surfaceBright = base, surfaceDim = base, surfaceContainerLowest = base, surfaceContainerLow = base,
            surfaceContainer = base, surfaceContainerHigh = base, surfaceContainerHighest = base,
        )
    }

internal val GuardSwitchShape = androidx.compose.foundation.shape.RoundedCornerShape(2.dp)

@Composable
internal fun GuardSquareSwitch(
    checked: Boolean,
    onChange: ((Boolean) -> Unit)?,
    enabled: Boolean,
    modifier: Modifier,
    checkedThumb: Color,
) {
    val colors = LocalCliColors.current
    val outline = LocalCliOutlineOnly.current
    val track = if (checked) colors.accent else colors.panelAlt
    val border = if (checked) colors.accent else colors.border
    val thumb = if (outline && checked) colors.accent else if (checked) checkedThumb else colors.dim
    val thumbSize by animateDpAsState(
        if (outline) 19.dp else if (checked) 24.dp else 16.dp,
        tween(150),
        label = "switchSize"
    )
    val center by animateDpAsState(if (checked) 36.dp else 16.dp, tween(150), label = "switchPosition")
    val control = if (onChange == null) {
        Modifier
    } else {
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
    }
    Box(modifier.then(control).alpha(if (enabled) 1f else .38f), contentAlignment = Alignment.Center) {
        Box(
            Modifier.requiredSize(52.dp, 32.dp)
                .background(if (outline) Color.Transparent else track, GuardSwitchShape)
                .border(1.dp, border, GuardSwitchShape)
        ) {
            Box(
                Modifier.align(Alignment.CenterStart).offset(x = center - thumbSize / 2).size(thumbSize)
                    .then(
                        if (outline) {
                            Modifier.border(
                                1.5.dp,
                                thumb,
                                GuardSwitchShape
                            )
                        } else {
                            Modifier.background(thumb, GuardSwitchShape)
                        }
                    )
            )
        }
    }
}
