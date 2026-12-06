package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import com.foxhole.guard.R

@Composable
internal fun RouterFindGuide() {
    var open by rememberSaveable { mutableStateOf(false) }
    val link = stringResource(R.string.router_find_instruction_link)
    val text = stringResource(R.string.router_find_intro, link)
    val start = text.indexOf(link)
    val color = MaterialTheme.colorScheme.primary
    Text(
        buildAnnotatedString {
            if (start < 0) {
                append(text)
            } else {
                append(text.substring(0, start))
                withLink(
                    LinkAnnotation.Clickable(
                        "router-quick-start",
                        TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline))
                    ) { open = true }
                ) {
                    append(link)
                }
                append(text.substring(start + link.length))
            }
        },
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyMedium
    )
    if (open) com.foxhole.guard.ui.guide.GuideSheet { open = false }
}
