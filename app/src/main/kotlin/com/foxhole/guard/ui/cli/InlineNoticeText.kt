package com.foxhole.guard.ui.cli

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun InlineNoticeText(
    message: String,
    @DrawableRes icon: Int,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    iconColor: Color = color,
    onTextLayout: (TextLayoutResult) -> Unit = {}
) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tile = if (LocalCliOutlineOnly.current) {
            Modifier.border(1.dp, iconColor, CliRadius.shape)
        } else {
            Modifier.background(iconColor.copy(alpha = .14f), CliRadius.shape)
        }
        Box(Modifier.size(42.dp).then(tile), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
        }
        Text(
            message,
            Modifier.weight(1f),
            color = color,
            style = LocalTextStyle.current.merge(style).copy(fontWeight = FontWeight.Medium),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = onTextLayout,
        )
    }
}
