package com.foxhole.guard.router.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterStorageMode
import com.foxhole.guard.router.RouterSupportedBoard
import com.foxhole.guard.ui.cli.CliRadius

@Composable
internal fun RouterSupportedModels() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        val night = com.foxhole.guard.ui.cli.LocalCliColors.current.bg == androidx.compose.ui.graphics.Color.Black
        TextButton(
            shape = CliRadius.shape,
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            border = if (night) {
                androidx.compose.foundation.BorderStroke(
                    1.dp,
                    androidx.compose.ui.graphics.Color.White
                )
            } else {
                null
            }
        ) {
            Text(stringResource(R.string.router_models_title))
        }
        if (expanded) {
            Column(Modifier.horizontalScroll(rememberScrollState()).width(476.dp)) {
                RouterModelRow(
                    listOf(
                        stringResource(R.string.router_models_model),
                        "RAM",
                        "Flash",
                        "OpenWrt",
                        stringResource(R.string.router_models_storage)
                    ),
                    header = true
                )
                for (board in RouterSupportedBoard.entries) {
                    HorizontalDivider()
                    RouterModelRow(
                        listOf(
                            board.model,
                            stringResource(R.string.router_models_megabytes, board.ramMb),
                            stringResource(R.string.router_models_megabytes, board.flashMb),
                            board.firmware,
                            if (board.storage == RouterStorageMode.RAM) {
                                stringResource(
                                    R.string.router_models_ram_only
                                )
                            } else {
                                board.storage.name
                            }
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun RouterModelRow(cells: List<String>, header: Boolean = false) {
    Row {
        cells.forEachIndexed { index, text ->
            Text(
                text,
                modifier = Modifier.width(if (index == 0) 140.dp else 84.dp).padding(4.dp)
                    .then(if (header) Modifier.semantics { heading() } else Modifier),
                style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
internal fun RouterFindModelTable(versions: List<String>) {
    val starColor = MaterialTheme.colorScheme.secondary
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RouterFindSectionTitle(R.string.router_supported_software_hardware)
        val models = RouterSupportedBoard.entries.groupBy { it.model.substringBefore(' ') }.map { (brand, boards) ->
            brand to boards.joinToString(", ") { board ->
                board.model.removePrefix("$brand ") + if (board.storage == RouterStorageMode.RAM) "*" else ""
            }
        }
        GuardRouterReviewTable(
            listOf("OpenWrt" to versions.joinToString(", ")) + models,
            dense = true,
            icons = listOf(R.drawable.lin_info) + List(models.size) { R.drawable.lin_router },
            decorateValue = { value ->
                buildAnnotatedString {
                    append(value)
                    value.forEachIndexed { i, char ->
                        if (char == '*') {
                            addStyle(
                                SpanStyle(color = starColor),
                                i,
                                i + 1
                            )
                        }
                    }
                }
            }
        )
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = starColor)) { append("*") }
                append(" ")
                append(stringResource(R.string.router_find_ram_note))
            },
            Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
            color = LocalGuardRouterColors.current.muted
        )
    }
}

@Composable
internal fun RouterFindSectionTitle(label: Int) {
    Text(
        stringResource(label).uppercase(java.util.Locale.ROOT),
        Modifier.fillMaxWidth().semantics { heading() },
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.titleMedium
    )
}
