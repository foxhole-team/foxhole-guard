package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliSpacing

internal val GuardRouterHeaderIconSize = 24.dp
internal val LocalGuardRouterFooterGap = staticCompositionLocalOf { CliSpacing.xs }

@Composable
internal fun GuardRouterSheetContent(
    title: Int,
    icon: Int,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier.fillMaxWidth().padding(horizontal = CliSpacing.md).padding(bottom = 28.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 16.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(GuardRouterHeaderIconSize),
                tint = if (icon == R.drawable.lin_trash) guardRouterDeleteColor() else LocalContentColor.current
            )
            Text(
                stringResource(title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            if (busy) {
                val working = stringResource(R.string.guard_router_vpn_working)
                RouterPixelLoader(Modifier.size(20.dp), label = working)
            }
            GuardHeaderActions {
                GuardRouterAddonSettingsButton()
                actions()
            }
        }
        content()
    }
}

@Composable
internal fun GuardRouterSheetContent(
    title: Int,
    icon: Int,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    scrollable: Boolean = true,
    footerTopPadding: Dp = 16.dp,
    titleMaxLines: Int = 1,
    showAddonSettings: Boolean = true,
    addonSettingsLast: Boolean = false,
    addonSettingsEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxSize().padding(
            horizontal = CliSpacing.md
        ).padding(bottom = if (footer == null) CliSpacing.xs else LocalGuardRouterFooterGap.current)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 16.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(GuardRouterHeaderIconSize),
                tint = if (icon == R.drawable.lin_trash) guardRouterDeleteColor() else LocalContentColor.current
            )
            Text(
                stringResource(title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = titleMaxLines,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            if (busy) {
                val working = stringResource(R.string.guard_router_vpn_working)
                RouterPixelLoader(Modifier.size(20.dp), label = working)
            }
            GuardHeaderActions {
                if (showAddonSettings && !addonSettingsLast) GuardRouterAddonSettingsButton(addonSettingsEnabled)
                actions()
                if (showAddonSettings && addonSettingsLast) GuardRouterAddonSettingsButton(addonSettingsEnabled)
            }
        }
        val body = Modifier.weight(1f).fillMaxWidth().then(LocalGuardRouterSheetBodyGestures.current)
        Column(
            if (scrollable) body.verticalScroll(rememberScrollState()) else body,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content
        )
        if (footer != null) {
            Column(
                Modifier.fillMaxWidth().padding(top = footerTopPadding).then(LocalGuardRouterSheetBodyGestures.current),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = footer
            )
        }
    }
}

@Composable
private fun RowScope.GuardHeaderActions(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.offset(x = com.foxhole.guard.ui.cli.components.CliTrailingIconInset),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}
