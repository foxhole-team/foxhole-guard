package com.foxhole.guard.router.scene

import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliNight
import com.foxhole.guard.ui.cli.palette.LocalGuardPalette
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private val labelKeys = listOf(
    "connection", "radio", "close", "support", "name", "iface", "dhcp", "protocol",
    "zone", "speed", "ip", "country", "duration", "ssid", "signal", "security", "band", "clients", "updating", "missing"
)

internal data class RouterSceneLink(val key: String, val verified: Boolean?)

@Composable
internal fun RouterScene(
    status: String,
    vpn: Boolean?,
    exclusions: Boolean?,
    telemetry: RouterSceneTelemetry?,
    modifier: Modifier = Modifier,
    onReboot: () -> Unit = {},
    onResetPairing: () -> Unit = {},
    gameMode: Boolean? = null,
    bypassCountry: String? = null,
    link: RouterSceneLink? = null,

    addScreen: Boolean = false,
    sampleAttempted: Boolean = false,
    legacyHardware: Boolean = false,
    refreshCard: (suspend () -> Boolean)? = null,
) {
    val colors = LocalCliColors.current
    val panel = colors.panel
    val fg = colors.fg
    val accent = colors.accent
    val mono = LocalCliNight.current
    val original = LocalGuardPalette.current == null && accent in setOf(
        androidx.compose.ui.graphics.Color(0xFFF07A14), androidx.compose.ui.graphics.Color(0xFFA94E00)
    )
    val bright = colors.accentBright
    val light = colors.panel.luminance() > .45f
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0].language
    val labels = stringArrayResource(R.array.router_scene_labels)
    val payload =
        remember(status, link, vpn, exclusions, telemetry, gameMode, addScreen, sampleAttempted, legacyHardware, bypassCountry, panel, fg, accent, mono, original, bright, light, locale) {
            val online = status.equals("ONLINE", true)
            val value = telemetry?.takeIf { online }?.let { JSONObject(it.snapshot) } ?: JSONObject()
                .put("supported", false).put("ports", JSONArray()).put("radios", JSONArray()).put("sample", JSONObject())
            val reduced = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            value.put(
                "theme",
                JSONObject().put("panel", panel.hex()).put("fg", fg.hex()).put("accent", accent.hex())
                    .put("accentBright", bright.hex()).put("light", light)
                    .put("mono", mono).put("original", original)
            )
                .put("status", status.uppercase(Locale.ROOT).take(32)).put("vpn", vpn).put("exclusions", exclusions)
                .put("bypassCountry", bypassCountry.orEmpty()).put("gameMode", gameMode).put("reduce", reduced)
                .put(
                    "addScreen",
                    addScreen
                ).put(
                    "pairedFraming",
                    !addScreen && !link?.key.isNullOrBlank()
                ).put(
                    "verifiedLink",
                    link?.verified
                ).put("sampleReady", telemetry != null).put("sampleAttempted", sampleAttempted)
                .put("legacyHardware", legacyHardware)
                .put("labels", JSONObject(labelKeys.zip(labels).toMap())).toString()
        }
    NativeRouterSurface(
        payload = payload,
        managementKey = link?.key ?: if (addScreen) DISCOVERY_SCENE_KEY else null,
        refreshCard = refreshCard,

        modifier = modifier.fillMaxWidth().height(216.dp).clipToBounds(),
        onReboot = onReboot,
        onReset = onResetPairing,
    )
}

private fun Color.hex(): String = String.format(Locale.ROOT, "#%06x", toArgb() and 0xffffff)
