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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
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
    val notices = LocalGuardRouterNotices.current
    val view = androidx.compose.ui.platform.LocalView.current
    val rangeHint = stringResource(R.string.router_address_octet_range)
    var invalidPart by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    var rejection by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(rejection) {
        if (invalidPart >= 0) {
            kotlinx.coroutines.delay(900L)
            invalidPart = -1
        }
    }
    val focus = remember { List(4) { FocusRequester() } }
    val color = MaterialTheme.colorScheme.onSurface
    val style = MaterialTheme.typography.bodyLarge.copy(color = color, textAlign = TextAlign.Center)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                for (index in groups.indices) {
                    val description = stringResource(R.string.router_manual_address_part, index + 1)
                    val rejected = invalidPart == index
                    val fieldColor = if (rejected) MaterialTheme.colorScheme.error else color
                    if (index != 0) Text(".", style = style)
                    BasicTextField(
                        value = groups[index],
                        onValueChange = { text ->
                            updateAddressPart(text, groups, index, { value ->
                                invalidPart = -1
                                onAddressChange(value)
                            }, reject = { part ->
                                invalidPart = part
                                rejection++
                                view.performHapticFeedback(
                                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                                        android.view.HapticFeedbackConstants.REJECT
                                    } else {
                                        android.view.HapticFeedbackConstants.LONG_PRESS
                                    }
                                )
                                notices?.show(rangeHint)
                            }) { focus[index + 1].requestFocus() }
                        },
                        modifier = Modifier.width(
                            44.dp
                        ).focusRequester(focus[index]).semantics {
                            contentDescription = description
                            if (rejected) error(rangeHint)
                        },
                        enabled = enabled,
                        textStyle = style.copy(color = fieldColor),
                        singleLine = true,
                        cursorBrush = SolidColor(fieldColor),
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
                                HorizontalDivider(
                                    color = if (rejected) fieldColor else MaterialTheme.colorScheme.outline,
                                    thickness = if (rejected) 2.dp else 1.dp
                                )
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
    reject: (Int) -> Unit,
    focusNext: () -> Unit,
) {
    if ('.' in text) {
        applyAddressPaste(text, groups[index], index, onAddressChange, reject, focusNext)
        return
    }
    if (text.isNotEmpty() && !validOctet(text)) {
        reject(index)
        return
    }
    onAddressChange(groups.toMutableList().apply { this[index] = text }.joinToString("."))
    if (index < 3 && text.length == 3 && groups[index].length < 3) focusNext()
}

private fun validOctet(part: String): Boolean =
    part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255

private fun applyAddressPaste(
    text: String,
    current: String,
    index: Int,
    accept: (String) -> Unit,
    reject: (Int) -> Unit,
    advance: () -> Unit,
) {
    if (text == "$current." && index < 3 && validOctet(current)) {
        advance()
        return
    }
    val octets = text.split('.')
    if (octets.size != 4) {
        reject(index)
        return
    }
    val bad = octets.indexOfFirst { !validOctet(it) }
    if (bad < 0) accept(text) else reject(bad)
}
