package com.foxhole.guard.router.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.components.CliShimmerText

@Composable
internal fun RouterDataViewport(
    loading: Boolean,
    content: @Composable () -> Unit,
) {
    val height = minOf(420.dp, LocalConfiguration.current.screenHeightDp.dp * .5f)
    Crossfade(loading, Modifier.fillMaxWidth().height(height), tween(160), label = "router-data") { waiting ->
        if (waiting) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { RouterDataProgress() }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) { content() }
        }
    }
}

@Composable
internal fun RouterDataProgress(label: Int = R.string.router_loader_data) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        RouterPixelLoader(Modifier.size(28.dp))
        val title = stringResource(label)
        CliShimmerText(
            title.uppercase(LocalConfiguration.current.locales[0]),
            style = MaterialTheme.typography.bodyMedium,
            baseColor = LocalContentColor.current
        )
    }
}
