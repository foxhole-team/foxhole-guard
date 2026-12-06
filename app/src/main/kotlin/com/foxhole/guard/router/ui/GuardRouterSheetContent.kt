package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliSpacing

internal val GuardRouterHeaderIconSize = com.foxhole.guard.ui.cli.components.CLI_TOP_BAR_ACTION_ICON_SIZE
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
        GuardRouterScreenHeading(title, icon, busy, 1, actions)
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
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxSize().padding(
            horizontal = CliSpacing.md
        ).padding(bottom = if (footer == null) CliSpacing.xs else LocalGuardRouterFooterGap.current)
    ) {
        GuardRouterScreenHeading(title, icon, busy, titleMaxLines, actions)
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
private fun GuardRouterScreenHeading(
    title: Int,
    icon: Int,
    busy: Boolean,
    maxLines: Int,
    actions: @Composable RowScope.() -> Unit
) {
    com.foxhole.guard.ui.cli.components.CliScreenHeader(
        modalTitle = true,
        label = stringResource(title).uppercase(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]),
        icon = icon,
        modifier = Modifier.padding(bottom = CliSpacing.xs),
        centeredTitle = title == R.string.guard_router_router_review_router_found,
        titleMaxLines = maxLines
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) RouterPixelLoader(Modifier.size(20.dp), label = stringResource(R.string.guard_router_vpn_working))
            com.foxhole.guard.ui.motion.SheetHeaderActions { actions() }
        }
    }
}
