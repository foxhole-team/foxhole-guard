package com.foxhole.guard.ui.cli.help

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

internal data class GuardHelpTopic(
    val id: String,
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
    val blocks: List<HelpBlock>
)
