package com.foxhole.guard.ui.cli.components

internal data class CliSheetCloseAction(
    val tag: String? = null,
    val label: String? = null,
    val enabled: Boolean = true,
    val visible: Boolean? = null,
) {
    companion object {
        val Default = CliSheetCloseAction()
    }
}
