package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun GuardRouterTableRow(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    dense: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .heightIn(
                min = if (dense) 30.dp else if (compact) com.foxhole.guard.ui.cli.components.CLI_MENU_ROW_MIN_HEIGHT else 56.dp
            )
            .padding(vertical = if (dense) 2.dp else if (compact) 0.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
