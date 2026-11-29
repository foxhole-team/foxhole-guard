package com.foxhole.guard.ui.cli.settings

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.foxhole.guard.BuildConfig
import com.foxhole.guard.R
import com.foxhole.guard.core.diagnostics.ordinaryDiagnosticsExportAttempt
import com.foxhole.guard.core.diagnostics.prepareDiagnosticsAboutExport
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.LocalCliBottomChromeClearance
import com.foxhole.guard.ui.cli.components.CliActionRow
import com.foxhole.guard.ui.cli.components.CliExternalLinkSheet
import com.foxhole.guard.ui.cli.components.CliKeyValue
import com.foxhole.guard.ui.cli.components.CliPanel
import com.foxhole.guard.ui.cli.components.CliRowDivider
import com.foxhole.guard.ui.cli.components.CliScreenHeader
import com.foxhole.guard.ui.emitError
import com.foxhole.guard.ui.exportSanitizedDiagnosticsFromAbout
import com.foxhole.guard.widget.FOX_STATUS_ANIMATION_FRAMES
import com.foxhole.guard.widget.FOX_STATUS_FRAME_DURATION_MS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CliAboutSubScreen(
    viewModel: HomeViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.settingsRouteState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logShareChooser = stringResource(R.string.cli_about_log_share_chooser)
    val logShareFailed = stringResource(R.string.cli_about_log_share_failed)
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
    var preparingAppJournal by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = CliSpacing.md),
    ) {
        CliScreenHeader(label = stringResource(R.string.cli_cfg_more_about), icon = R.drawable.lin_star)

        Column(

            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = LocalCliBottomChromeClearance.current),

        ) {
            CliAboutDashedBlock(
                title = stringResource(R.string.cli_about_title),
                icon = R.drawable.lin_info,
                titleModifier = Modifier.offset(x = ABOUT_PRIMARY_TITLE_LIFT, y = ABOUT_PRIMARY_TITLE_LIFT),
            ) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val foxWidth = (maxWidth * .28f).coerceAtMost(92.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CliAboutAnimatedFox(Modifier.width(foxWidth).fillMaxHeight())
                        Spacer(modifier = Modifier.width(4.dp))
                        CliAboutVersionTable(
                            appVersion = state.appVersion,
                            onReadReleaseNotes = viewModel::reopenUpdateNotice,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(CliSpacing.sm))
            CliAboutDashedBlock(
                title = stringResource(R.string.cli_about_links_title),
                icon = R.drawable.lin_link,
                infoText = stringResource(R.string.cli_about_log_share_note),
            ) {
                ABOUT_LINKS.forEachIndexed { index, (label, url) ->
                    if (index > 0) CliRowDivider()
                    CliActionRow(
                        label = label,
                        icon = R.drawable.lin_link,
                        value = stringResource(R.string.cli_about_link_open),
                        onTap = { pendingExternalUrl = url },
                    )
                }
                Spacer(modifier = Modifier.height(CliSpacing.sm))
                CliRowDivider()
                CliActionRow(
                    label = stringResource(R.string.cli_about_log_share),
                    icon = R.drawable.lin_export,
                    enabled = !preparingAppJournal,
                    onTap = {
                        if (!preparingAppJournal) {
                            preparingAppJournal = true
                            scope.launch {
                                val result = prepareDiagnosticsAboutExport(
                                    onSettled = { preparingAppJournal = false },
                                ) {
                                    withContext(Dispatchers.IO) {
                                        viewModel.exportSanitizedDiagnosticsFromAbout()
                                    }
                                }
                                result.onSuccess { shareIntent ->
                                    ordinaryDiagnosticsExportAttempt {
                                        context.startActivity(
                                            Intent.createChooser(
                                                shareIntent,
                                                logShareChooser,
                                            ),
                                        )
                                    }.onFailure {
                                        viewModel.emitError(logShareFailed)
                                    }
                                }.onFailure {
                                    viewModel.emitError(logShareFailed)
                                }
                            }
                        }
                    },
                )
            }
            Spacer(modifier = Modifier.height(CliSpacing.sm))
            CliAboutDashedBlock(
                title = stringResource(R.string.about_licenses_title),
                icon = R.drawable.lin_info,
                titleModifier = Modifier.offset(x = ABOUT_PRIMARY_TITLE_LIFT, y = ABOUT_PRIMARY_TITLE_LIFT),
            ) {
                ABOUT_LICENSES.forEachIndexed { index, (component, license) ->
                    if (index > 0) CliRowDivider()
                    CliKeyValue(key = component, value = license)
                }
            }
            Spacer(modifier = Modifier.height(CliSpacing.sm))
        }
    }
    pendingExternalUrl?.let { url ->
        CliExternalLinkSheet(url = url, onDismiss = { pendingExternalUrl = null })
    }
}

@Composable
private fun CliAboutAnimatedFox(modifier: Modifier) {
    val frameIndex by rememberCliAboutFoxFrame()
    val frame = ImageBitmap.imageResource(FOX_STATUS_ANIMATION_FRAMES[frameIndex])
    val painter = remember(frame) {
        // All six frames share transparent margins. Use the same crop to keep the fox still as it animates.
        val offset = IntOffset((frame.width * .31f).toInt(), (frame.height * .105f).toInt())
        val size = IntSize((frame.width * .53f).toInt(), (frame.height * .87f).toInt())
        BitmapPainter(frame, srcOffset = offset, srcSize = size)
    }
    Image(
        painter = painter,
        contentDescription = null,
        modifier = modifier,
        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
    )
}

@Composable
internal fun rememberCliAboutFoxFrame(): State<Int> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(initialValue = 0, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(FOX_STATUS_FRAME_DURATION_MS)
                value = (value + 1) % FOX_STATUS_ANIMATION_FRAMES.size
            }
        }
    }
}

@Composable
private fun CliAboutVersionTable(
    appVersion: String,
    onReadReleaseNotes: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        CliKeyValue(key = "FoxHole Guard", value = appVersion, valueMaxLines = 2)
        CliRowDivider()
        CliKeyValue(key = "FoxHole Core", value = BuildConfig.FOXCORE_SOURCE_VERSION, valueMaxLines = 2)
        CliRowDivider()
        CliKeyValue(key = "Arti", value = BuildConfig.ARTI_VERSION, valueMaxLines = 2)
        CliRowDivider()
        CliActionRow(
            label = stringResource(R.string.cli_release_notes_title),
            icon = R.drawable.lin_update,
            onTap = onReadReleaseNotes,
        )
    }
}

@Composable
private fun CliAboutDashedBlock(
    title: String,
    @DrawableRes icon: Int,
    titleModifier: Modifier = Modifier,
    infoText: String? = null,
    content: @Composable () -> Unit,
) {
    CliPanel(
        title = title,
        titleModifier = titleModifier,
        icon = icon,
        modifier = Modifier.fillMaxWidth(),
        infoText = infoText,
    ) {
        content()
    }
}

private val ABOUT_PRIMARY_TITLE_LIFT = (-2).dp

private val ABOUT_LICENSES =
    listOf(
        "FoxHole Guard" to "GPL-3.0-or-later",
        "FoxHole Core" to "GPL-3.0-or-later",
        "Arti (Tor)" to "MIT OR Apache-2.0",
        "lyrebird" to "GPL-3.0-or-later AND BSD-3-Clause",
        "conjure-client" to "BSD-3-Clause",
        "i2pd (PurpleI2P)" to "BSD-3-Clause",
        "OpenSSL" to "Apache-2.0",
        "Boost" to "BSL-1.0",
        "Android libc++" to "Apache-2.0 WITH LLVM-exception",
        "SQLCipher" to "BSD-3-Clause",
        "libsodium" to "ISC",
        "OkHttp" to "Apache-2.0",
        "AndroidX / Jetpack Compose" to "Apache-2.0",
        "Kotlin / kotlinx" to "Apache-2.0",
        "Protocol Buffers" to "BSD-3-Clause",
        "ZXing Android Embedded" to "Apache-2.0",
        "lazysodium-android" to "MPL-2.0",
        "JNA" to "Apache-2.0 OR LGPL-2.1-or-later",
        "AdGuard DNS filter" to "GPL-3.0",
        "DB-IP / ip-location-db" to "CC BY 4.0",
        "Stalkerware indicators (Echap)" to "CC BY 4.0",
        "Tiny5" to "OFL-1.1",
        "JetBrains Mono" to "OFL-1.1",
        "Tabler Icons" to "MIT",
        "flag-icons source set" to "MIT",
    )

private val ABOUT_LINKS = listOf(
    "FoxHole Guard" to "https://github.com/foxhole-team/foxhole-guard",
    "FoxHole Core" to "https://github.com/foxhole-team/foxhole-core",
    "FoxHole DB" to "https://github.com/foxhole-team/foxhole-db",
    "Telegram" to "https://t.me/foxhole_team",
)
