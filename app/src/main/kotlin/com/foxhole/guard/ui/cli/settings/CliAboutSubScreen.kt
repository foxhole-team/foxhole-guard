package com.foxhole.guard.ui.cli.settings

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.AccentColor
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
import kotlinx.coroutines.Dispatchers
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
                CliAboutVersionHeader(state.appVersion, state.settings.ui.accentColor, state.settings.dns)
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
private fun CliAboutVersionHeader(
    appVersion: String,
    accentColor: AccentColor,
    dns: com.foxhole.core.model.DnsSettings
) {
    val context = LocalContext.current.applicationContext as com.foxhole.guard.FoxholeApplication
    val revision by androidx.compose.runtime.produceState<String?>(null, dns) {
        value = try {
            context.appGraph.dnsFilterAssetInstaller.installedDbRevision(dns)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) { null }
    }
    val i2p by androidx.compose.runtime.produceState<String?>(null, context) {
        value = withContext(Dispatchers.IO) {
            try {
                context.assets.open("licenses/i2pd/VERSION.txt").bufferedReader().useLines { lines ->
                    lines.firstOrNull { it.startsWith("ref=") }?.substringAfter("ref=")
                }
            } catch (_: java.io.IOException) { null }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val foxWidth = (maxWidth * .37f).coerceAtMost(144.dp)
        val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CliAboutFox(
                    Modifier.width(foxWidth).aspectRatio(.9f),
                    automaticAccent = accentColor == AccentColor.AUTO,
                )
                Spacer(modifier = Modifier.width(8.dp))
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection provides direction
                ) {
                    CliAboutVersionTable(
                        appVersion = appVersion,
                        dbRevision = revision ?: stringResource(R.string.router_about_unknown),
                        i2pVersion = i2p ?: stringResource(R.string.router_about_unknown),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CliAboutFox(
    modifier: Modifier,
    automaticAccent: Boolean = true,
    reduced: Boolean = com.foxhole.guard.ui.about.aboutMotionReduced(),
) {
    val colors = com.foxhole.guard.ui.cli.LocalCliColors.current
    val mono = com.foxhole.guard.ui.cli.LocalCliMonochrome.current
    val original = com.foxhole.guard.ui.cli.palette.LocalGuardPalette.current == null && automaticAccent && !mono && !com.foxhole.guard.ui.cli.LocalCliDynamicColors.current
    val accent = when {
        mono -> colors.fg
        original -> androidx.compose.ui.graphics.Color(0xfff07a14)
        else -> colors.accent
    }
    com.foxhole.guard.ui.about.AboutPortal(
        allowNightToggle = true,
        modifier = modifier,
        accent = accent,
        bright = if (original || mono) accent else colors.accentBright,
        fallback = com.foxhole.guard.ui.cli.guardFoxArtwork(fullBody = true),
        reduced = reduced,
    )
}

@Composable
private fun CliAboutVersionTable(
    appVersion: String,
    dbRevision: String,
    i2pVersion: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly
    ) {
        CliKeyValue(key = "FoxHole Guard", value = appVersion, valueMaxLines = 2)
        CliRowDivider()
        CliKeyValue(key = "FoxHole Core", value = BuildConfig.FOXCORE_SOURCE_VERSION, valueMaxLines = 2)
        CliRowDivider()
        CliKeyValue(key = "FoxHole DB", value = dbRevision, valueMaxLines = 2)
        CliRowDivider()
        CliKeyValue(key = "Arti", value = BuildConfig.ARTI_VERSION, valueMaxLines = 2)
        CliRowDivider()
        CliKeyValue(key = "I2P", value = i2pVersion, valueMaxLines = 2)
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
