package com.foxhole.guard.router.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import java.util.Locale

@Composable
internal fun RouterPhoneProfilesContent(picker: RouterPhonePickerState, enabled: Boolean, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = LocalConfiguration.current.screenHeightDp.dp * .55f),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.router_transfer_body), style = MaterialTheme.typography.bodyMedium)
        when {
            picker.loading -> Box(Modifier.fillMaxWidth().heightIn(min = 80.dp), contentAlignment = Alignment.Center) {
                RouterDataProgress()
            }
            picker.catalog == null || !picker.current -> {
                Text(stringResource(R.string.router_transfer_failed), style = MaterialTheme.typography.bodyMedium)
                com.foxhole.guard.ui.cli.components.CliButton(
                    label = stringResource(R.string.router_transfer_retry),
                    onClick = onRetry,
                    enabled = enabled && !picker.busy
                )
            }
            picker.catalog?.choices.isNullOrEmpty() ->
                Text(stringResource(R.string.router_transfer_empty), style = MaterialTheme.typography.bodyMedium)
            else -> RouterPhoneChoiceList(picker, enabled)
        }
    }
}

@Composable
private fun RouterPhoneChoiceList(picker: RouterPhonePickerState, enabled: Boolean) {
    val choices = picker.catalog?.choices.orEmpty()
    val groups = remember(choices) { choices.groupBy { it.phoneProfileId } }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxWidth().testTag("router-phone-transfer-list")) {
        groups.forEach { (id, options) ->
            item(key = id) {
                if (options.size == 1) {
                    RouterTransferChoiceRow(options.first(), picker, enabled)
                } else {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable(enabled = enabled && !picker.busy, role = Role.Button) {
                                    expanded = if (expanded == id) null else id
                                }.padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                options.first().displayName,
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            com.foxhole.guard.ui.cli.components.CliDisclosureGlyph(
                                expanded == id,
                                com.foxhole.guard.ui.cli.LocalCliColors.current.dim
                            )
                        }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = expanded == id,
                            enter = com.foxhole.guard.ui.cli.cliProfileSheetEnter(),
                            exit = com.foxhole.guard.ui.cli.cliProfileSheetExit(),
                        ) {
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                                items(options, key = { it.choiceId }) { choice ->
                                    RouterTransferChoiceRow(choice, picker, enabled && expanded == id)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouterTransferChoiceRow(
    choice: com.foxhole.guard.router.RouterPhoneTransferChoice,
    picker: RouterPhonePickerState,
    enabled: Boolean,
) {
    val checked = choice.choiceId in picker.selected
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(
                checked,
                enabled = enabled && !picker.busy && (checked || picker.selected.size < 256),
                role = Role.Checkbox,
                onValueChange = { picker.toggle(choice.choiceId) }
            )
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .testTag("router-phone-transfer-${choice.choiceId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Checkbox(
            checked,
            onCheckedChange = null,
            enabled = enabled && !picker.busy && (checked || picker.selected.size < 256)
        )
        Column(Modifier.weight(1f)) {
            Text(choice.displayName, style = MaterialTheme.typography.bodyMedium)
            Text(
                choice.protocol.uppercase(Locale.ROOT) +
                    if (choice.nodeName != choice.displayName) " · ${choice.nodeName}" else "",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
internal fun RouterPhoneProfilesFooter(
    enabled: Boolean,
    canSave: Boolean,
    sending: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.foxhole.guard.ui.cli.components.CliButton(
            label = stringResource(R.string.router_transfer_cancel),
            onClick = onCancel,
            enabled = enabled,
            filled = false,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
        )
        com.foxhole.guard.ui.cli.components.CliButton(
            label = stringResource(R.string.router_transfer_save),
            iconContent = if (sending) ({ RouterPixelLoader(Modifier.size(18.dp)) }) else null,
            onClick = onSave,
            enabled = enabled && canSave,
            filled = false,
            color = routerConnectColor(),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
        )
    }
}
