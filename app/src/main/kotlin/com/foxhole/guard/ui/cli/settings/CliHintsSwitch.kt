package com.foxhole.guard.ui.cli.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.components.cliPanelRowPressable
import com.foxhole.guard.ui.motion.GuardSwitchShape

@Composable
internal fun CliHideHintsSettingsRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalCliColors.current
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().cliPanelRowPressable(role = Role.Switch) { onChange(!checked) }
            .semantics { toggleableState = androidx.compose.ui.state.ToggleableState(checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
    ) {
        com.foxhole.guard.ui.cli.components.CliRowLeadingIcon(R.drawable.lin_eye_off, colors.dim)
        androidx.compose.material3.Text(
            stringResource(R.string.settings_hide_hints),
            Modifier.weight(1f),
            color = colors.fg,
            style = com.foxhole.guard.ui.cli.cliRowTextStyle()
        )
        CliHintsSwitch(checked, onChange = null)
    }
}

internal val CliHelpControlWidth = 50.dp
internal val CliHelpControlHeight = 29.dp
internal val CliHelpControlTargetWidth = 54.dp
internal val CliHelpControlTargetHeight = 48.dp

@Composable
internal fun CliHintsSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    compact: Boolean = false,
    visualOffsetY: androidx.compose.ui.unit.Dp = 0.dp,
    label: String = stringResource(R.string.settings_hide_hints),
    onChange: ((Boolean) -> Unit)?
) {
    val colors = LocalCliColors.current
    val outline = com.foxhole.guard.ui.cli.LocalCliOutlineOnly.current
    val face = if (checked) colors.accent else colors.panelAlt
    val edge = if (checked) colors.accent else colors.border
    val thumb = colors.hintsSwitchThumb(checked, outline)
    val trackWidth = if (compact) CliHelpControlWidth else 60.dp
    val trackHeight = if (compact) CliHelpControlHeight else 32.dp
    val thumbSize = trackHeight - 4.dp
    val position by animateDpAsState(
        if (checked) trackWidth - thumbSize - 2.dp else 2.dp,
        tween(150),
        label = "hintsVisibility"
    )
    Box(
        Modifier.size(
            if (compact) CliHelpControlTargetWidth else 64.dp,
            CliHelpControlTargetHeight
        ).alpha(if (enabled) 1f else .38f).then(
            if (onChange == null) {
                Modifier
            } else {
                Modifier.clip(GuardSwitchShape)
                    .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
                    .semantics { contentDescription = label }
            }
        ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.offset(
                y = visualOffsetY
            ).size(
                trackWidth,
                trackHeight
            ).then(
                if (outline) {
                    Modifier.border(1.dp, edge, GuardSwitchShape)
                } else {
                    Modifier.shadow(
                        2.dp,
                        GuardSwitchShape
                    ).background(face, GuardSwitchShape).border(1.dp, edge, GuardSwitchShape)
                }
            )
        ) {
            Box(
                Modifier.align(Alignment.CenterStart).offset(x = position).size(thumbSize)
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
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(if (checked) R.drawable.lin_eye_off else R.drawable.lin_eye),
                    null,
                    Modifier.size(if (compact) 15.dp else 17.dp),
                    tint = if (outline) thumb else face
                )
            }
        }
    }
}

private fun com.foxhole.guard.ui.cli.CliColors.hintsSwitchThumb(checked: Boolean, outline: Boolean) = when {
    !checked -> dim
    outline -> accent
    else -> com.foxhole.guard.ui.motion.softButtonInk(accent, onAccent)
}
