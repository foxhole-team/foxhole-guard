package com.foxhole.guard.ui.cli

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.FoxholeBannerEvent
import com.foxhole.guard.ui.FoxholeBannerTone
import com.foxhole.guard.ui.cli.palette.LocalGuardPalette

@Composable
internal fun CliUserNoticeRow(
    notice: FoxholeBannerEvent,
    noticeId: Long = 0L,
    lifetime: NoticeLifetime? = null,
    onDismiss: () -> Unit,
) {
    val colors = LocalCliColors.current
    val color = if (LocalCliMonochrome.current) {
        colors.fg
    } else {
        cliNoticeColor(
            notice.tone,
            colors,
            namedPalette = LocalGuardPalette.current != null
        )
    }
    val view = LocalView.current
    val languageTags = LocalResources.current.configuration.locales.toLanguageTags()
    val noticeStyle = CliType.body.copy(
        localeList = if (languageTags.isBlank()) LocaleList.current else LocaleList(languageTags),
        lineBreak = LineBreak.Paragraph,
        hyphens = Hyphens.Auto,
    )
    val progress = rememberNoticeProgress(noticeId, lifetime)
    NoticeDismissible(
        noticeId = noticeId,
        motionState = LocalCliNoticeMotion.current,
        motionScope = LocalCliNoticeScope.current,
        onDismiss = {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onDismiss()
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    ) { _ ->
        Surface(
            color = lerp(colors.panel, color, 0.08f),
            shadowElevation = 4.dp,
            shape = CliRadius.shape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            InlineNoticeText(
                notice.message,
                icon = when (notice.tone) {
                    FoxholeBannerTone.INFO -> R.drawable.notice_info
                    FoxholeBannerTone.WARNING -> R.drawable.notice_warning
                    FoxholeBannerTone.ERROR -> R.drawable.notice_error
                    FoxholeBannerTone.SUCCESS -> R.drawable.notice_success
                },
                color = colors.fg,
                iconColor = color,
                style = noticeStyle,
                modifier = Modifier.fillMaxWidth().noticeRemainingLine(
                    progress,
                    color
                ).padding(horizontal = 16.dp, vertical = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}
