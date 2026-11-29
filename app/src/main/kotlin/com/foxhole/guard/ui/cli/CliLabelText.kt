package com.foxhole.guard.ui.cli

internal fun cliTitleCaseLabel(text: String): String =
    text.replaceFirstChar { char -> char.uppercaseChar() }

internal fun cliHeadingText(text: String): String =
    text.uppercase()
