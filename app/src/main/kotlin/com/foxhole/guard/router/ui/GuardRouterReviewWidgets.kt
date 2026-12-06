package com.foxhole.guard.router.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliRadius
import kotlinx.coroutines.flow.first

@Composable
internal fun GuardRouterReviewTable(
    rows: List<Pair<String, String>>,
    icons: List<Int> = emptyList(),
    countryCodes: Map<Int, String> = emptyMap(),
    filled: Boolean = true,
    headers: Pair<String, String>? = null,
    loadingLabel: String? = null,
    valueIndicators: Map<Int, Color> = emptyMap(),
    dense: Boolean = false,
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
                GuardRouterTableRow(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
                    dense = dense
                ) {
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
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics(mergeDescendants = true) {},
                    dense = dense
                ) {
                    if (loadingLabel != null) {
                        val tint = LocalGuardRouterColors.current.muted.copy(alpha = .22f)
                        Box(Modifier.size(20.dp).background(tint, CircleShape))
                        Box(Modifier.weight(.42f)) {
                            Box(Modifier.fillMaxWidth(.78f).height(9.dp).background(tint, CliRadius.shape))
                        }
                        Box(Modifier.weight(.58f), contentAlignment = Alignment.CenterEnd) {
                            Box(Modifier.fillMaxWidth(.56f).height(9.dp).background(tint, CliRadius.shape))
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
    com.foxhole.guard.router.scene.RouterScene(

        status = when { searching -> "SEARCHING"
            unavailable -> "OFFLINE"
            connected -> "ONLINE"
            else -> "READY" },
        vpn = null,
        exclusions = null,
        telemetry = null,
        modifier = modifier
    )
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
    val colors = com.foxhole.guard.ui.cli.LocalCliColors.current
    com.foxhole.guard.ui.cli.components.CliButton(
        label = label,
        onClick = onClick,
        modifier = modifier.heightIn(min = 60.dp),
        icon = icon,
        enabled = enabled,
        filled = true,
        color = if (active) colors.err else colors.ok,
    )
}
