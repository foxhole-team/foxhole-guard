package com.foxhole.guard.router.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp

// Retain landing geometry without a snapshot write that would schedule another layout frame.
private class RouterHubBounds {
    var width = -1
    var maximumHeight = -1
    var height = 0
}

@Composable
internal fun GuardRouterConnectingContent(
    connecting: Boolean,
    multipleRouters: Boolean,
    modifier: Modifier = Modifier,
    bottomContent: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val bounds = remember(
        multipleRouters,
        density.fontScale,
        configuration.orientation,
        configuration.locales.toLanguageTags(),
        MaterialTheme.typography
    ) { RouterHubBounds() }
    val opacity by animateFloatAsState(
        if (connecting) 0f else 1f,
        animationSpec = com.foxhole.guard.ui.cli.cliVerticalScalarSpec(),
        label = "router-hub-content-opacity"
    )
    Box(
        modifier.fillMaxWidth().testTag("router-hub-connection-area").layout { measurable, constraints ->
            if (bounds.width != constraints.maxWidth || bounds.maximumHeight != constraints.maxHeight) {
                bounds.width = constraints.maxWidth
                bounds.maximumHeight = constraints.maxHeight
                bounds.height = 0
            }
            val child = measurable.measure(constraints)
            val height = constraints.constrainHeight(maxOf(bounds.height, child.height))
            bounds.height = height
            layout(child.width, height) { child.placeRelative(0, (height - child.height) / 2) }
        }
    ) {
        Column(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = opacity
                translationY = (1f - opacity) * with(density) { 8.dp.toPx() }
            }.then(if (connecting) Modifier.clearAndSetSemantics { } else Modifier),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content
                )
            }
            bottomContent()
        }
        if (connecting) GuardRouterConnectingLabel(Modifier.align(androidx.compose.ui.Alignment.Center))
    }
}

@Composable
internal fun GuardRouterConnectingLabel(modifier: Modifier = Modifier) {
    Column(
        modifier,
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        com.foxhole.guard.ui.motion.FoxLoadingMark(
            androidx.compose.material3.MaterialTheme.colorScheme.primary,
            Modifier.size(28.dp)
        )
        androidx.compose.material3.Text(
            androidx.compose.ui.res.stringResource(com.foxhole.guard.R.string.router_connecting_caption),
            style = androidx.compose.material3.MaterialTheme.typography.labelMedium
        )
    }
}
