package com.foxhole.guard.router.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

@Composable
internal fun GuardRouterReviewTable(
    rows: List<Pair<String, String>>,
    icons: List<Int> = emptyList(),
    countryCodes: Map<Int, String> = emptyMap(),
    filled: Boolean = true,
    headers: Pair<String, String>? = null,
    loadingLabel: String? = null,
    valueIndicators: Map<Int, Color> = emptyMap(),
    decorateValue: (String) -> androidx.compose.ui.text.AnnotatedString = {
        androidx.compose.ui.text.AnnotatedString(
            it
        )
    }
) {
    Surface(
        modifier = Modifier.fillMaxWidth().then(
            if (loadingLabel == null) Modifier else Modifier.clearAndSetSemantics { contentDescription = loadingLabel },
        ),
        shape = MaterialTheme.shapes.medium,
        color = if (filled) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            headers?.let { (first, second) ->
                GuardRouterTableRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() }) {
                    androidx.compose.foundation.layout.Spacer(Modifier.size(20.dp))
                    Text(first, Modifier.weight(.42f), style = MaterialTheme.typography.labelMedium)
                    Text(
                        second,
                        Modifier.weight(.58f),
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.End
                    )
                }
            }
            rows.forEachIndexed { index, (label, value) ->
                if (index > 0 || headers != null) HorizontalDivider()
                GuardRouterTableRow(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics(mergeDescendants = true) {}
                ) {
                    if (loadingLabel != null) {
                        val tint = LocalGuardRouterColors.current.muted.copy(alpha = .22f)
                        Box(Modifier.size(20.dp).background(tint, CircleShape))
                        Box(Modifier.weight(.42f)) {
                            Box(Modifier.fillMaxWidth(.78f).height(9.dp).background(tint, RoundedCornerShape(3.dp)))
                        }
                        Box(Modifier.weight(.58f), contentAlignment = Alignment.CenterEnd) {
                            Box(Modifier.fillMaxWidth(.56f).height(9.dp).background(tint, RoundedCornerShape(3.dp)))
                        }
                        return@GuardRouterTableRow
                    }
                    Icon(
                        painterResource(icons.getOrNull(index) ?: R.drawable.lin_info),
                        null,
                        Modifier.size(20.dp),
                        tint = LocalGuardRouterColors.current.muted
                    )
                    Text(
                        label,
                        Modifier.weight(.42f),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalGuardRouterColors.current.muted
                    )
                    val flag = countryCodes[index]
                    val indicator = valueIndicators[index]
                    if (flag != null || indicator != null) {
                        Row(
                            Modifier.weight(.58f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
                        ) {
                            if (flag != null) {
                                com.foxhole.guard.ui.cli.components.CliFlagIcon(
                                    countryCode = flag,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            if (indicator != null) Box(Modifier.size(6.dp).background(indicator, CircleShape))
                            Text(value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
                        }
                    } else {
                        Text(
                            decorateValue(value),
                            Modifier.weight(.58f),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.End
                        )
                    }
                }
            }
        }
    }
}

internal val GuardRouterActionHeight = 64.dp

@Composable
internal fun routerConnectColor(): Color = com.foxhole.guard.ui.cli.LocalCliColors.current.vpn

@Composable
internal fun guardRouterActionConnectColor(): Color = com.foxhole.guard.ui.cli.LocalCliColors.current.ok

@Composable
internal fun GuardRouterIllustration(
    modifier: Modifier = Modifier,
    searching: Boolean = false,
    connected: Boolean = false,
    unavailable: Boolean = false
) {
    val searchActive by rememberUpdatedState(searching && !unavailable)
    val signal = remember { Animatable(if (searching) 0f else 1f) }
    // Keep the current rise alive when discovery completes.
    LaunchedEffect(Unit) {
        while (currentCoroutineContext().isActive) {
            snapshotFlow { searchActive }.first { it }
            do {
                signal.snapTo(0f)
                signal.animateTo(
                    1f,
                    androidx.compose.animation.core.tween(
                        2600,
                        easing = androidx.compose.animation.core.FastOutSlowInEasing
                    )
                )
                if (searchActive) delay(180)
            } while (searchActive && currentCoroutineContext().isActive)
        }
    }
    val ink = LocalGuardRouterColors.current.muted
    val strength = androidx.compose.animation.core.animateFloatAsState(
        if (unavailable) .34f else if (connected) .96f else .64f,
        androidx.compose.animation.core.tween(460),
        label = "router-signal-strength"
    )
    val signalInk = ink
    val arcs = remember { routerSignalArcs() }

    androidx.compose.foundation.layout.Box(
        modifier.graphicsLayer {
            scaleX = 1.16f
            scaleY = 1.16f
        }
    ) {
        Icon(
            painterResource(R.drawable.router_review_body),
            null,
            Modifier.fillMaxSize().offset(y = 1.dp).blur(2.dp),
            tint = ink.copy(alpha = .12f)
        )
        Icon(painterResource(R.drawable.router_review_body), null, Modifier.fillMaxSize(), tint = ink)
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            val factor = minOf(size.width / 280f, size.height / 168f)
            withTransform(
                {
                    translate((size.width - 280f * factor) / 2f, (size.height - 168f * factor) / 2f)
                    scale(factor, factor, pivot = androidx.compose.ui.geometry.Offset.Zero)
                }
            ) {
                drawCircle(
                    signalInk.copy(alpha = .09f * strength.value),
                    radius = 6f,
                    center = androidx.compose.ui.geometry.Offset(140f, 78f)
                )
                drawCircle(
                    signalInk.copy(alpha = strength.value),
                    radius = 3f,
                    center = androidx.compose.ui.geometry.Offset(140f, 78f)
                )
                arcs.forEachIndexed { index, path ->
                    val alpha = strength.value * androidx.compose.animation.core.FastOutSlowInEasing.transform(routerSignalOpacity(signal.value, index))
                    drawPath(
                        path,
                        signalInk.copy(alpha = alpha * .05f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            8f,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                    drawPath(
                        path,
                        signalInk.copy(alpha = alpha * .10f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            5f,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                    drawPath(
                        path,
                        signalInk.copy(alpha = alpha * .92f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            2.5f,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                    val sweep = 90f + 170f * routerSignalOpacity(signal.value, index)
                    val shimmer = androidx.compose.ui.graphics.Brush.linearGradient(
                        colors = listOf(
                            signalInk.copy(alpha = 0f),
                            signalInk.copy(alpha = alpha * .6f),
                            signalInk.copy(alpha = 0f)
                        ),
                        start = androidx.compose.ui.geometry.Offset(sweep - 36f, 0f),
                        end = androidx.compose.ui.geometry.Offset(sweep + 36f, 0f)
                    )
                    drawPath(
                        path,
                        shimmer,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            2.5f,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                }
            }
        }
    }
}

internal fun routerSignalOpacity(progress: Float, index: Int): Float =
    ((progress - .10f - index * .20f) / .22f).coerceIn(0f, 1f)

@Composable
internal fun RouterPrimaryActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    icon: Int? = null
) {
    val tap = if (enabled) com.foxhole.guard.ui.cli.components.cliButtonClick(onClick) else ({})
    androidx.compose.material3.Button(
        onClick = tap,
        enabled = enabled,
        modifier = modifier.heightIn(min = 60.dp),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = if (com.foxhole.guard.ui.cli.LocalCliMonochrome.current) {
                com.foxhole.guard.ui.cli.LocalCliColors.current.panel
            } else {
                androidx.compose.ui.graphics.Color(if (active) 0xFFB3261E else 0xFF1E6C39)
            },
            contentColor = if (com.foxhole.guard.ui.cli.LocalCliMonochrome.current) com.foxhole.guard.ui.cli.LocalCliColors.current.fg else androidx.compose.ui.graphics.Color.White
        )
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, Modifier.size(22.dp))
            androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

private fun routerSignalArcs() =
    listOf(
        androidx.compose.ui.graphics.Path().apply {
            moveTo(126f, 69f)
            quadraticTo(140f, 55f, 154f, 69f)
        },
        androidx.compose.ui.graphics.Path().apply {
            moveTo(115f, 57f)
            quadraticTo(140f, 34f, 165f, 57f)
        },
        androidx.compose.ui.graphics.Path().apply {
            moveTo(104f, 45f)
            quadraticTo(140f, 13f, 176f, 45f)
        },
    )
