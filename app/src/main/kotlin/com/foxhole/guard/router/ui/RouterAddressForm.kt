package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterWizardError

@Composable
internal fun RouterIpv4AddressField(
    address: String,
    onAddressChange: (String) -> Unit,
    enabled: Boolean,
    onCheck: () -> Unit,
) {
    val groups = address.split('.').let { values -> List(4) { values.getOrNull(it).orEmpty().take(3) } }
    val focus = remember { List(4) { FocusRequester() } }
    val color = MaterialTheme.colorScheme.onSurface
    val style = MaterialTheme.typography.bodyLarge.copy(color = color, textAlign = TextAlign.Center)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.router_manual_address_label), style = MaterialTheme.typography.bodySmall)
        androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                for (index in groups.indices) {
                    val description = stringResource(R.string.router_manual_address_part, index + 1)
                    if (index != 0) Text(".", style = style)
                    BasicTextField(
                        value = groups[index],
                        onValueChange = { text ->
                            updateAddressPart(text, groups, index, onAddressChange) { focus[index + 1].requestFocus() }
                        },
                        modifier = Modifier.width(
                            44.dp
                        ).focusRequester(focus[index]).semantics { contentDescription = description },
                        enabled = enabled,
                        textStyle = style,
                        singleLine = true,
                        cursorBrush = SolidColor(color),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = if (index < 3) ImeAction.Next else ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { if (index < 3) focus[index + 1].requestFocus() },
                            onDone = { onCheck() },
                        ),
                        decorationBox = { content ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    content()
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun RouterConnectionSearchMessage(finding: Boolean, message: Int, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (finding) {
            RouterDataProgress(R.string.router_search_connections)
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    painterResource(R.drawable.lin_info),
                    null,
                    Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(message),
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

internal fun RouterWizardError.isInlineRouterSearchError(): Boolean =
    this in setOf(RouterWizardError.ADDRESS, RouterWizardError.NETWORK, RouterWizardError.UNAVAILABLE, RouterWizardError.SSH_UNAVAILABLE)

private fun updateAddressPart(
    text: String,
    groups: List<String>,
    index: Int,
    onAddressChange: (String) -> Unit,
    focusNext: () -> Unit,
) {
    fun String.hasDigitsOnly(): Boolean = all { it in '0'..'9' }
    val pasted = text.count { it == '.' } == 3 && text.split('.').all { it.length in 1..3 && it.hasDigitsOnly() }
    if (pasted) {
        onAddressChange(text)
    } else if (text.length <= 3 && text.hasDigitsOnly()) {
        onAddressChange(groups.toMutableList().apply { this[index] = text }.joinToString("."))
        if (index < 3 && text.length == 3 && groups[index].length < 3) focusNext()
    }
}
