package com.foxhole.guard.ui.cli.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliBottomChromeClearance
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalHideHints
import com.foxhole.guard.ui.cli.cliCaptionTextStyle
import com.foxhole.guard.ui.cli.cliHeadingText
import com.foxhole.guard.ui.cli.cliVerticalEnter
import com.foxhole.guard.ui.cli.cliVerticalExit
import com.foxhole.guard.ui.cli.components.CliIcon
import com.foxhole.guard.ui.cli.components.CliPanel
import com.foxhole.guard.ui.cli.components.CliScreenHeader
import com.foxhole.guard.ui.cli.components.cliPressable
import com.foxhole.guard.ui.cli.help.GuardHelpBlocks
import com.foxhole.guard.ui.cli.help.GuardHelpState
import com.foxhole.guard.ui.cli.help.GuardHelpTopic
import com.foxhole.guard.ui.cli.help.guardHelpTopic
import com.foxhole.guard.ui.cli.help.guardHelpTopics
import com.foxhole.guard.ui.cli.help.rememberGuardHelpState

@Composable
internal fun CliHelpSubScreen(
    modifier: Modifier = Modifier,
    state: GuardHelpState = rememberGuardHelpState(),
    onHideHints: (Boolean) -> Unit = {},
) {
    val colors = LocalCliColors.current
    var expandedKeys by state.expanded
    var guideOpen by androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableStateOf(
            false
        )
    }
    val scroll = state.scroll
    Column(modifier.fillMaxSize().padding(horizontal = CliSpacing.md)) {
        val title = stringResource(R.string.cli_cfg_more_help)
        CliScreenHeader(
            label = title,
            icon = R.drawable.lin_help,
            iconColor = colors.info,
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val face = com.foxhole.guard.ui.motion.softButtonTone(colors.panelAlt, colors.fg)
                    com.foxhole.guard.ui.motion.SoftActionSurface(
                        onClick = { guideOpen = true },
                        face = face,
                        ink = colors.accent,
                        modifier = Modifier.size(CliHelpControlTargetWidth, CliHelpControlTargetHeight),
                        inset = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = (CliHelpControlTargetWidth - CliHelpControlWidth) / 2,
                            vertical = (CliHelpControlTargetHeight - CliHelpControlHeight) / 2,
                        )
                    ) {
                        CliIcon(
                            id = R.drawable.lin_journal,
                            contentDescription = stringResource(R.string.foxhole_guide_name),
                            size = 20.dp,
                            tint = com.foxhole.guard.ui.motion.softButtonInk(face, colors.accent)
                        )
                    }
                    CliHintsSwitch(LocalHideHints.current, compact = true, onChange = onHideHints)
                }
            }
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = LocalCliBottomChromeClearance.current),
            verticalArrangement = Arrangement.spacedBy(CliSpacing.sm)
        ) {
            guardHelpTopics().forEach { section ->
                key(section.id) {
                    CliHelpCard(section, section.id in expandedKeys) {
                        expandedKeys = if (section.id in expandedKeys) expandedKeys - section.id else expandedKeys + section.id
                    }
                }
            }
        }
    }
    if (guideOpen) com.foxhole.guard.ui.guide.GuideSheet { guideOpen = false }
}

@Composable
private fun CliHelpCard(section: GuardHelpTopic, expanded: Boolean, onToggle: () -> Unit) {
    val colors = LocalCliColors.current
    val state = stringResource(if (expanded) R.string.help_expanded else R.string.help_collapsed)
    CliPanel(modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .cliPressable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) {
                    heading()
                    stateDescription = state
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CliSpacing.sm)
        ) {
            CliHelpTopicIcon(section.icon)
            Text(
                cliHeadingText(stringResource(section.title)),
                Modifier.weight(1f),
                style = cliCaptionTextStyle(),
                color = if (expanded) colors.fg else colors.dim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                if (expanded) "▾" else "▸",
                Modifier.clearAndSetSemantics {},
                style = CliType.body,
                color = colors.info
            )
        }
        AnimatedVisibility(expanded, enter = cliVerticalEnter(), exit = cliVerticalExit()) {
            GuardHelpBlocks(section.blocks, Modifier.padding(top = CliSpacing.sm), scope = section.id)
        }
    }
}

@Composable
@Suppress("UNUSED_PARAMETER")
internal fun CliSmartHelpBody(body: String, @DrawableRes icon: Int, framed: Boolean = false) {
    val content: @Composable () -> Unit = { GuardHelpBlocks(guardHelpTopic("smart").blocks, scope = "smart") }
    if (framed) CliPanel(modifier = Modifier.fillMaxWidth()) { content() } else content()
}

@Composable
private fun CliHelpTopicIcon(@DrawableRes icon: Int) {
    CliIcon(id = icon, contentDescription = null, size = 20.dp, tint = LocalCliColors.current.info)
}
