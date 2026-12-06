package com.foxhole.guard.ui.cli.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.CliTopNoticeHost
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled
import com.foxhole.guard.ui.cli.cliHeadingOpticalOffsetFor
import com.foxhole.guard.ui.cli.cliHeadingText

@Composable
@Suppress("LongParameterList")
internal fun CliInputModal(
    title: String,
    prompt: String,
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
    @DrawableRes icon: Int? = null,
    numeric: Boolean = false,
    belowInput: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = LocalCliColors.current
    val pixelArtEnabled = LocalCliPixelArtEnabled.current
    val shownTitle = cliHeadingText(title)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = true),
    ) {
        CliTopNoticeHost()
        val shape = RoundedCornerShape(CliRadius.modal)
        val modal = com.foxhole.guard.ui.motion.modalAppearance()
        com.foxhole.guard.ui.motion.ModalWindowDim(modal.scrim)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(8.dp, shape)
                .background(
                    modal.surface,
                    shape,
                )
                .padding(horizontal = CliSpacing.lg, vertical = CliSpacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    val iconRole = cliModalHeaderIconRoleFor(CliSheetHeaderIconRole.DEFAULT, icon)
                    CliModalHeadingIcon(icon, iconRole, colors)
                    Spacer(modifier = Modifier.width(CliModalHeadingGap))
                }
                Text(
                    text = shownTitle,
                    style = cliModalTitleStyle(shownTitle),
                    color = colors.fg,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).offset(
                        y = cliHeadingOpticalOffsetFor(shownTitle, pixelArtEnabled),
                    ),
                )
                CliSheetCloseIcon(onDismiss)
            }
            CliInputRow(
                prompt = prompt,
                value = value,
                onValueChange = onValueChange,
                onSubmit = onSubmit,
                autoFocus = true,
                numeric = numeric,
            )
            belowInput?.invoke(this)
        }
    }
}
