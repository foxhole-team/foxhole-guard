package com.foxhole.guard.ui.guide

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.guard.R
import com.foxhole.guard.ui.motion.SheetIconButton as IconButton

@Composable
internal fun GuideButton() {
    var open by rememberSaveable { mutableStateOf(false) }
    com.foxhole.guard.ui.cli.components.CliButton(label = "FoxHole Guide", onClick = {
        open = true
    }, modifier = Modifier.fillMaxWidth())
    if (open) GuideSheet { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GuideSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0].language
    val guideColors = com.foxhole.guard.ui.cli.LocalCliColors.current
    val theme = if (com.foxhole.guard.ui.cli.LocalCliNight.current) "night" else if (guideColors.bg.luminance() > .5f) "light" else "dark"
    val selection by com.foxhole.guard.ui.cli.palette.GuardPaletteStore.get(
        context
    ).selection.collectAsStateWithLifecycle()
    val url = Uri.parse("https://foxhole-team.github.io/foxhole-guide/").buildUpon()
        .appendQueryParameter(
            "screenFont",
            if (com.foxhole.guard.ui.cli.LocalCliPixelArtEnabled.current) "tiny5" else "mono"
        )
        .appendQueryParameter(
            "screenStyle",
            if (com.foxhole.guard.ui.cli.LocalCliOutlineMode.current) "outline" else "material"
        )
        .appendQueryParameter("lang", if (locale == "zh") "zh-CN" else locale)
        .appendQueryParameter("theme", theme).appendQueryParameter("palette", selection.paletteId)
        .appendQueryParameter("accent", selection.accentIdFor(selection.paletteId)).build()
    var currentUrl by remember(url) { mutableStateOf(url) }
    var failed by remember(url) { mutableStateOf(false) }
    val background = guideColors.bg
    val embeddedPage = url.buildUpon()
        .appendQueryParameter("embed", "native")
        .appendQueryParameter("nativePreloaded", "1")
        .appendQueryParameter(
            "foxFur",
            if (com.foxhole.guard.ui.launcher.LocalFoxCoat.current.monoFur) "mono" else "natural"
        )
        .appendQueryParameter("loaderBg", background.guideHex())
        .appendQueryParameter("loaderInk", guideColors.fg.guideHex())
        .appendQueryParameter("loaderAccent", guideColors.accent.guideHex())
        .build()
    val browser: () -> Unit = {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, currentUrl))
        } catch (_: android.content.ActivityNotFoundException) {
            failed = true
        }
    }
    val browserAction: @Composable () -> Unit = {
        IconButton(onClick = browser) {
            Icon(
                androidx.compose.ui.res.painterResource(R.drawable.guide_browser),
                stringResource(R.string.guide_open_browser)
            )
        }
    }
    val body: @Composable () -> Unit = {
        if (failed) Text(stringResource(R.string.guide_load_error), style = MaterialTheme.typography.bodyMedium)
        RemoteGuide(embeddedPage, background, Modifier.fillMaxSize()) { target ->
            currentUrl = url.buildUpon().encodedFragment(target.encodedFragment).build()
        }
    }
    com.foxhole.guard.ui.cli.components.CliBottomSheet(
        onDismiss = onDismiss,
        title = "FoxHole Guide",
        icon = R.drawable.guide_browser,
        trailing = { browserAction() },
        contentScrollEnabled = false,
        heightFraction = .82f
    ) { body() }
}

private fun Color.guideHex(): String = "#%06x".format(java.util.Locale.ROOT, toArgb() and 0xffffff)
