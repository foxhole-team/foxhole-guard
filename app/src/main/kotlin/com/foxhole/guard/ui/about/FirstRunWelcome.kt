package com.foxhole.guard.ui.about

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R

@Composable
internal fun WelcomeBrand(modifier: Modifier = Modifier) {
    val name = stringResource(R.string.app_name).uppercase(java.util.Locale.ROOT)
    Row(
        modifier.heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Image(
            com.foxhole.guard.ui.launcher.foxCoatPainter(),
            null,
            Modifier.size(30.dp)
        )
        Text(
            name,
            style = com.foxhole.guard.ui.cli.components.cliToolbarTitleStyle(name),
            color = com.foxhole.guard.ui.cli.LocalCliColors.current.fg
        )
    }
}
