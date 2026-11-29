package com.foxhole.guard.ui.cli.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable

internal sealed interface CliSheetFooterAction {
    val content: @Composable RowScope.() -> Unit

    class Leading(override val content: @Composable RowScope.() -> Unit) : CliSheetFooterAction
    class Trailing(override val content: @Composable RowScope.() -> Unit) : CliSheetFooterAction
}
