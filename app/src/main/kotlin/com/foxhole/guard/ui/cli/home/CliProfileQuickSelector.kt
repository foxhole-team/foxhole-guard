package com.foxhole.guard.ui.cli.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.Profile
import com.foxhole.core.model.ProfileProtocolOption
import com.foxhole.guard.R
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.ProfilesRouteUiState
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPanelAppearance
import com.foxhole.guard.ui.cli.cliLabelText
import com.foxhole.guard.ui.cli.components.CLI_ACTIVE_DOT_SLOT_WIDTH
import com.foxhole.guard.ui.cli.components.CLI_PROFILE_TABLE_RIM
import com.foxhole.guard.ui.cli.components.CliActiveDot
import com.foxhole.guard.ui.cli.components.CliColumnRule
import com.foxhole.guard.ui.cli.components.CliDisclosureGlyph
import com.foxhole.guard.ui.cli.components.CliFlagIcon
import com.foxhole.guard.ui.cli.components.CliProtocolBadge
import com.foxhole.guard.ui.cli.components.CliRowDivider
import com.foxhole.guard.ui.cli.components.cliPanelBackground
import com.foxhole.guard.ui.cli.components.cliPressable
import com.foxhole.guard.ui.cli.profiles.CliProtocolCompactHostWidth
import com.foxhole.guard.ui.cli.profiles.CliProtocolOptionRow
import com.foxhole.guard.ui.cli.profiles.CliProtocolTableHeader
import com.foxhole.guard.ui.cli.profiles.formatExpiryDate
import com.foxhole.guard.ui.cli.profiles.profileCountryCode
import com.foxhole.guard.ui.cli.profiles.protocolRowPresentation
import com.foxhole.guard.ui.cli.profiles.rememberCliProtocolColumnWidths

private val LocalUserProfileSelector = staticCompositionLocalOf { false }

@Composable
internal fun CliProfileQuickSelector(
    viewModel: HomeViewModel,
    expandedSmartId: Long?,
    onExpandedSmartChange: (Long?) -> Unit,
    onProfileSelected: (Long) -> Unit,
    onProtocolSelected: (Long, String) -> Unit,
    userMode: Boolean,
) {
    val profiles by viewModel.profilesRouteState.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalUserProfileSelector provides userMode) {
        CliProfileSelectorContent(
            profiles = profiles,
            expandedSmartId = expandedSmartId,
            onExpandedSmartChange = onExpandedSmartChange,
            onProfileSelected = onProfileSelected,
            onProtocolSelected = onProtocolSelected,
        )
    }
}

@Composable
private fun CliProfileSelectorContent(
    profiles: ProfilesRouteUiState,
    expandedSmartId: Long?,
    onExpandedSmartChange: (Long?) -> Unit,
    onProfileSelected: (Long) -> Unit,
    onProtocolSelected: (Long, String) -> Unit,
) {
    if (!profiles.profilesLoaded) {
        CliProfileSelectorLoadingState()
        return
    }
    if (profiles.profiles.isEmpty()) {
        Text(
            text = stringResource(R.string.cli_home_selector_empty),
            style = CliType.body,
            color = LocalCliColors.current.dim,
            modifier = Modifier.padding(vertical = CliSpacing.md),
        )
        return
    }
    BoxWithConstraints {
        val showHeaders = androidx.compose.runtime.remember(maxWidth) { maxHeight >= 96.dp }
        Column {
            if (showHeaders) {
                CliProfileSelectorTableHeader()
                CliRowDivider()
            }
            CliProfileSelectorTable(
                profiles = profiles,
                expandedSmartId = expandedSmartId,
                onExpandedSmartChange = onExpandedSmartChange,
                onProfileSelected = onProfileSelected,
                onProtocolSelected = onProtocolSelected,
            )
        }
    }
}

@Composable
private fun CliProfileSelectorTable(
    profiles: ProfilesRouteUiState,
    expandedSmartId: Long?,
    onExpandedSmartChange: (Long?) -> Unit,
    onProfileSelected: (Long) -> Unit,
    onProtocolSelected: (Long, String) -> Unit,
) {
    val colors = LocalCliColors.current
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val tableWidth = maxWidth
        val availableHeight = maxHeight
        val cellSpacing = if (tableWidth < CliProtocolCompactHostWidth) 2.dp else CliSpacing.xs
        val expandedSurface = cliPanelBackground(
            candidate = Color.Unspecified,
            fallback = colors.panelAlt,
            appearance = LocalCliPanelAppearance.current,
        )
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            profiles.profiles.forEachIndexed { index, profile ->
                val isSmart = profile.protocolOptions.size > 1
                item(key = profile.id) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (index > 0) CliRowDivider()
                        CliProfileSelectorRow(
                            profile = profile,
                            active = profile.id == profiles.activeProfileId,
                            expanded = expandedSmartId == profile.id,
                            onClick = {
                                if (isSmart) {
                                    onExpandedSmartChange(
                                        profile.id.takeUnless { expandedSmartId == profile.id },
                                    )
                                } else {
                                    onProfileSelected(profile.id)
                                }
                            },
                        )
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isSmart && expandedSmartId == profile.id,
                            enter = com.foxhole.guard.ui.cli.cliProfileSheetEnter(),
                            exit = com.foxhole.guard.ui.cli.cliProfileSheetExit(),
                        ) {
                            CliSelectorProtocolOptions(
                                profiles,
                                profile,
                                tableWidth,
                                availableHeight,
                                cellSpacing,
                                expandedSurface,
                                onSelect = { id ->
                                    if (expandedSmartId == profile.id) onProtocolSelected(profile.id, id)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CliSelectorProtocolOptions(
    profiles: ProfilesRouteUiState,
    profile: Profile,
    tableWidth: androidx.compose.ui.unit.Dp,
    availableHeight: androidx.compose.ui.unit.Dp,
    cellSpacing: androidx.compose.ui.unit.Dp,
    expandedSurface: Color,
    onSelect: (String) -> Unit,
) {
    val widths = rememberCliProtocolColumnWidths(profiles, profile, tableWidth, cellSpacing)
    Column(Modifier.fillMaxWidth().background(expandedSurface)) {
        CliProtocolTableHeader(widths, cellSpacing, showStatus = false, nameLabel = "v2raytun")
        CliRowDivider()
        LazyColumn(Modifier.heightIn(max = availableHeight)) {
            val options = profile.protocolOptions.filter(ProfileProtocolOption::enabled)
            itemsIndexed(options, key = { _, option -> option.id }) { optionIndex, option ->
                if (optionIndex > 0) CliRowDivider()
                CliProtocolOptionRow(
                    presentation = protocolRowPresentation(profiles, profile, option),
                    widths = widths,
                    cellSpacing = cellSpacing,
                    showStatus = false,
                    minTouchHeight = 48.dp,
                    onClick = { onSelect(option.id) },
                    onToggleEnabled = null,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CliProfileSelectorRow(
    profile: Profile,
    active: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalCliColors.current
    val isSmart = profile.protocolOptions.size > 1
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .cliPressable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileSelectorLeadingSlot(profile = profile, active = active)
        Text(
            text = profile.name,
            style = CliType.body,
            color = if (active) colors.fg else colors.dim,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            modifier = Modifier
                .weight(PROFILE_SELECTOR_NAME_WEIGHT)
                .basicMarquee(
                    iterations = Int.MAX_VALUE,
                    initialDelayMillis = PROFILE_SELECTOR_MARQUEE_DELAY_MS,
                    repeatDelayMillis = PROFILE_SELECTOR_MARQUEE_REPEAT_MS,
                ),
        )
        CliColumnRule()
        Text(
            text = profile.subscriptionExpiresAt?.let(::formatExpiryDate) ?: "—",
            style = CliType.small,
            color = if (profile.subscriptionExpiresAt == null) colors.faint else colors.warn,
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(PROFILE_SELECTOR_EXPIRY_WEIGHT),
        )
        CliColumnRule()
        ProfileSelectorProtocol(profile = profile, expanded = expanded, isSmart = isSmart)
    }
}

@Composable
private fun ProfileSelectorLeadingSlot(profile: Profile, active: Boolean) {
    if (LocalUserProfileSelector.current) {
        Box(Modifier.width(userProfileLeadingSlot()), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
                if (active) {
                    CliActiveDot(active = true, pulsing = true)
                } else {
                    profileCountryCode(
                        profile.protocolOptions.firstOrNull { it.isSelected }?.displayName,
                        profile.name,
                    )?.let { CliFlagIcon(countryCode = it, style = CliType.small) }
                }
            }
        }
        return
    }
    Row(
        modifier = Modifier.width(PROFILE_SELECTOR_LEADING_SLOT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CliActiveDot(active = active, pulsing = true)
        profileCountryCode(
            profile.protocolOptions.firstOrNull { option -> option.isSelected }?.displayName,
            profile.name,
        )?.let { country -> CliFlagIcon(countryCode = country, style = CliType.small) }
    }
}

@Composable
private fun RowScope.ProfileSelectorProtocol(
    profile: Profile,
    expanded: Boolean,
    isSmart: Boolean,
) {
    val colors = LocalCliColors.current
    Box(Modifier.weight(PROFILE_SELECTOR_PROTOCOL_WEIGHT), contentAlignment = Alignment.CenterEnd) {
        CliProtocolBadge(quickSelectorProtocolLabel(profile), textColor = colors.faint)
    }
    if (LocalUserProfileSelector.current) Spacer(Modifier.width(userProfileArtPadding()))
    Box(
        modifier = Modifier.width(if (LocalUserProfileSelector.current) 20.dp else CLI_PROFILE_TABLE_RIM),
        contentAlignment = Alignment.CenterEnd,
    ) {
        if (isSmart) {
            if (LocalUserProfileSelector.current) {
                CliUserProfileChevron(expanded = expanded, tint = colors.accent)
            } else {
                CliDisclosureGlyph(expanded = expanded, color = colors.accent)
            }
        }
    }
}

@Composable
private fun CliProfileSelectorTableHeader() {
    val colors = LocalCliColors.current
    val captionStyle = profileSelectorCaptionStyle()
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Spacer(
            modifier = Modifier.width(
                if (LocalUserProfileSelector.current) userProfileLeadingSlot() else PROFILE_SELECTOR_LEADING_SLOT
            )
        )
        Text(
            text = cliLabelText(stringResource(R.string.cli_home_key_profile)),
            style = captionStyle,
            color = colors.faint,
            modifier = Modifier.weight(PROFILE_SELECTOR_NAME_WEIGHT),
        )
        CliColumnRule()
        Text(
            text = cliLabelText(stringResource(R.string.cli_prof_facts_expiry)),
            style = captionStyle,
            color = colors.faint,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(PROFILE_SELECTOR_EXPIRY_WEIGHT),
        )
        CliColumnRule()
        Text(
            text = cliLabelText(stringResource(R.string.cli_prof_facts_protocol)),
            style = captionStyle,
            color = colors.faint,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(PROFILE_SELECTOR_PROTOCOL_WEIGHT),
        )
        Spacer(
            modifier = Modifier.width(
                if (LocalUserProfileSelector.current) 20.dp + userProfileArtPadding() else CLI_PROFILE_TABLE_RIM
            )
        )
    }
}

@Composable
@ReadOnlyComposable
private fun profileSelectorCaptionStyle(): TextStyle = CliType.small

private fun quickSelectorProtocolLabel(profile: com.foxhole.core.model.Profile): String {
    val selected = profile.protocolOptions.firstOrNull { it.id == profile.selectedProtocolOptionId }
        ?: profile.protocolOptions.firstOrNull { it.isSelected }
    return (selected?.protocolHint ?: profile.protocolHint).name.lowercase()
}

internal const val CLI_PROFILE_SELECTOR_LOADING_TAG = "cli_profile_selector_loading"
private const val PROFILE_SELECTOR_NAME_WEIGHT = 0.43f
private const val PROFILE_SELECTOR_PROTOCOL_WEIGHT = 0.25f
private const val PROFILE_SELECTOR_EXPIRY_WEIGHT = 0.32f
private const val PROFILE_SELECTOR_MARQUEE_DELAY_MS = 1_200
private const val PROFILE_SELECTOR_MARQUEE_REPEAT_MS = 1_000

private val PROFILE_SELECTOR_LEADING_SLOT = CLI_PROFILE_TABLE_RIM + CLI_ACTIVE_DOT_SLOT_WIDTH

@Composable
internal fun CliProfileSelectorLoadingState(modifier: Modifier = Modifier) {
    val colors = LocalCliColors.current
    Text(
        text = stringResource(R.string.cli_common_loading_data),
        style = CliType.body,
        color = colors.dim,
        modifier = modifier
            .testTag(CLI_PROFILE_SELECTOR_LOADING_TAG)
            .padding(vertical = CliSpacing.md),
    )
}
