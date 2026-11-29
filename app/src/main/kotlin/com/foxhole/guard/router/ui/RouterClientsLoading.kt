package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.components.CliShimmerText
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun rememberRouterClientsReady(active: Boolean, routerId: String?, refresh: suspend () -> Unit): Boolean {
    var outgoingReady by remember(routerId) { mutableStateOf(false) }
    if (!active) return outgoingReady
    var ready by remember(routerId) { mutableStateOf(false) }
    val latestRefresh by rememberUpdatedState(refresh)
    SideEffect { outgoingReady = ready }
    LaunchedEffect(routerId) {
        coroutineScope {
            launch { delay(1_000L) }
            latestRefresh()
        }
        ready = true
    }
    return ready
}

@Composable
internal fun RouterClientsLoading() {
    Box(Modifier.fillMaxSize().testTag("router-clients-loading"), contentAlignment = Alignment.Center) {
        RouterDataProgress()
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
