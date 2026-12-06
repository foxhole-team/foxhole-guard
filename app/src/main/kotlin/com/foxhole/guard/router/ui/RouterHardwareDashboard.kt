package com.foxhole.guard.router.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlStage
import com.foxhole.guard.router.RouterControlState
import com.foxhole.guard.router.compareRouterPackageVersions
import com.foxhole.guard.router.routerStatusPresentation
import com.foxhole.guard.router.scene.LastRouterIndicators
import com.foxhole.guard.router.scene.RouterScene
import com.foxhole.guard.router.scene.RouterSceneLink
import com.foxhole.guard.router.scene.RouterSceneReadings
import com.foxhole.guard.router.scene.RouterSceneTelemetry
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
internal fun RouterControlInteractions.RouterHardwareDashboard(
    searching: Boolean,
    visible: Boolean,
    removePairing: (String) -> Unit,
    modifier: Modifier
) {
    val id = state.selectedRouterId
    val readings = rememberRouterReadings(id)
    val live = state.hardwareAvailable
    val online = state.sceneOnline(searching, readings.indicators != null)
    val shown = state.sceneIndicators(readings, online)
    val revision = state.snapshot?.revision
    var rebootDialog by remember(id, online) { mutableStateOf(false) }
    val sample = readings.sample
    val refresh: suspend () -> Boolean = { refreshScene(id, live, readings) }
    PollRouterScene(id, live && visible, refresh)
    RouterScene(
        status = state.displayStatus(searching || state.reacquiring, online),
        vpn = state.confirmedVpn(shown.vpn, searching, sample != null),
        exclusions = shown.bypass,
        telemetry = sample,
        sampleAttempted = readings.attempted,
        legacyHardware = state.legacyHardware,
        refreshCard = refresh,
        modifier = modifier,
        gameMode = shown.gameMode,
        bypassCountry = shown.country,
        link = RouterSceneLink(id.orEmpty(), state.verifiedSceneLink(visible && !searching, sample != null)),
        onReboot = { if (id != null && online && !state.busy) rebootDialog = true },
        onResetPairing = { if (id != null && visible && !state.busy) removePairing(id) }
    )
    if (rebootDialog && id != null && revision != null) {
        RouterRebootConfirmation(id, revision, sample) { rebootDialog = false }
    }
}

@Composable
private fun rememberRouterReadings(id: String?): RouterSceneReadings {
    val session = com.foxhole.guard.router.scene.LocalRouterSceneExit.current
    return remember(session, id) {
        id?.let { session?.readings(it) } ?: RouterSceneReadings()
    }
}

private fun RouterControlState.verifiedSceneLink(visible: Boolean, sampled: Boolean): Boolean? = when {
    stage == RouterControlStage.OFFLINE || stage == RouterControlStage.DISABLED || managementAccessUnavailable -> false
    !hardwareAvailable || selectedRouterId == null || snapshot == null || !visible -> null
    sampled || legacyHardware -> true
    else -> null
}

private fun RouterControlState.confirmedVpn(reported: Boolean?, searching: Boolean, sampled: Boolean): Boolean? =
    reported.takeIf { !searching && controlsAvailable && (sampled || legacyHardware) }

private val RouterControlState.reacquiring: Boolean
    get() = stage == RouterControlStage.LOADING || stage == RouterControlStage.CONNECTING

private fun RouterControlState.sceneOnline(searching: Boolean, known: Boolean): Boolean {
    if (managementAccessMobile || managementAccessUnavailable) return false
    return hardwareAvailable && (!searching || known) || reacquiring && known
}

@Composable
private fun RouterControlState.sceneIndicators(readings: RouterSceneReadings, online: Boolean): LastRouterIndicators {
    val status = routerStatusPresentation(this)
    val observed = LastRouterIndicators(
        status.connected,
        status.selectedCountryBypass,
        snapshot?.gamesDirect,
        status.countryCode.takeIf { status.selectedCountryBypass == true }
    )
    val verified = hardwareAvailable && snapshot != null
    androidx.compose.runtime.SideEffect {
        if (verified) readings.indicators = observed else if (!hardwareAvailable && !reacquiring) readings.disconnected()
    }
    return if (verified) observed else readings.indicators?.takeIf { online } ?: observed
}

private suspend fun RouterControlInteractions.refreshScene(id: String?, live: Boolean, readings: RouterSceneReadings): Boolean {
    if (id == null || !live) return false
    return readings.refresh {
        coordinator.hardware.sceneSample(
            id
        )?.let { RouterSceneTelemetry.parse(JSONObject(it.toString())) }
    }
}

@Composable
private fun RouterControlInteractions.RouterRebootConfirmation(
    id: String,
    revision: Long,
    sample: RouterSceneTelemetry?,
    onDismiss: () -> Unit,
) {
    val supported = sample != null && state.lastAuthenticatedPackageVersion?.let {
        runCatching { compareRouterPackageVersions(it, "1.1.0") >= 0 }.getOrDefault(false)
    } == true
    RouterConfirmationModal(
        R.string.scene_reboot,
        R.string.scene_reboot,
        supported && !state.busy,
        state.busy,
        onDismiss,
        {
            onDismiss()
            networkAction { coordinator.hardware.reboot(id, revision) }
        },
        icon = R.drawable.lin_refresh
    ) {
        Text(stringResource(if (supported) R.string.scene_reboot_body else R.string.scene_api_requirement))
    }
}

private val RouterControlState.legacyHardware: Boolean
    get() = lastAuthenticatedPackageVersion?.let {
        runCatching { compareRouterPackageVersions(it, "1.1.0") < 0 }.getOrDefault(false)
    } == true

private val RouterControlState.hardwareAvailable: Boolean
    get() = stage == RouterControlStage.CONNECTED && !managementAccessUnavailable

private fun RouterControlState.displayStatus(searching: Boolean, online: Boolean): String = when {
    managementAccessMobile -> "MOBILE"
    searching -> "CONNECTING"
    online -> "ONLINE"
    stage == RouterControlStage.PAIRING_REQUIRED -> "PAIR"
    stage == RouterControlStage.DISABLED -> "DISABLED"
    stage == RouterControlStage.CONNECTING -> "CONNECTING"
    else -> "OFFLINE"
}

@Composable
private fun PollRouterScene(id: String?, polling: Boolean, refresh: suspend () -> Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by androidx.compose.runtime.rememberUpdatedState(refresh)
    LaunchedEffect(id, polling, lifecycle) {
        if (id == null || !polling) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                current()
                delay(5000)
            }
        }
    }
}
