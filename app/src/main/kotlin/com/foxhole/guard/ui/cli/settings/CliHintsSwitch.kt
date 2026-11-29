package com.foxhole.guard.ui.cli.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.LocalCliColors

@Composable
internal fun CliHideHintsSettingsRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    com.foxhole.guard.ui.cli.components.CliToggleRow(
        label = stringResource(R.string.settings_hide_hints),
        icon = R.drawable.lin_eye_off,
        checked = checked,
        onToggle = onChange,
        minTouchHeight = 48.dp
    )
}

@Composable
internal fun CliHintsSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    compact: Boolean = false,
    visualOffsetY: androidx.compose.ui.unit.Dp = 0.dp,
    onChange: (Boolean) -> Unit
) {
    val colors = LocalCliColors.current
    val label = stringResource(R.string.settings_hide_hints)
    val thumb = colors.fg.copy(alpha = if (enabled) 1f else .38f)
    val trackWidth = if (compact) 30.dp else 46.dp
    val trackHeight = if (compact) 18.dp else 25.dp
    val thumbSize = trackHeight - 4.dp
    val position by animateDpAsState(
        if (checked) trackWidth - thumbSize - 2.dp else 2.dp,
        tween(150),
        label = "hintsVisibility"
    )
    Box(
        Modifier.size(if (compact) 48.dp else 52.dp, 48.dp).clip(CircleShape)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.offset(
                y = visualOffsetY
            ).size(trackWidth, trackHeight).background(colors.panel, CircleShape).border(1.dp, thumb, CircleShape)
        ) {
            Box(
                Modifier.align(Alignment.CenterStart).offset(x = position).size(thumbSize)
                    .background(thumb, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(if (checked) R.drawable.lin_eye_off else R.drawable.lin_eye),
                    null,
                    Modifier.size(if (compact) 11.dp else 16.dp),
                    tint = colors.panel
                )
            }
        }
    }
}
