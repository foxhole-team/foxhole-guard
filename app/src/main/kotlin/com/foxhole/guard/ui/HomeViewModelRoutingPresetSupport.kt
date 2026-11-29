package com.foxhole.guard.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.foxhole.core.model.PrivacyRouteScope
import com.foxhole.core.model.RoutingModePreset
import com.foxhole.core.model.RoutingPresetOverrideMode
import com.foxhole.core.model.RoutingRuleAction
import com.foxhole.core.model.torScopeRunnable
import com.foxhole.core.runtime.torAllAppsCollidesWithVpnIncludeSplit
import com.foxhole.guard.R
import com.foxhole.guard.core.settings.applyRoutingModePreset
import com.foxhole.guard.core.settings.applyRoutingModePresetTo
import com.foxhole.guard.runtime.FoxholeVpnService
import com.foxhole.guard.runtime.GeoIpFailure
import com.foxhole.guard.runtime.RemoteDownloadProgress
import com.foxhole.guard.userFacingErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun HomeViewModel.onRoutingModePresetSelected(
    preset: RoutingModePreset,
    scope: PrivacyRouteScope,
): Boolean {
    if (!routingModePresetSelectable(preset, scope)) {
        return false
    }
    if (preset != RoutingModePreset.TOR && preset != RoutingModePreset.VPN_TOR) {
        clearTorOperation()
        torIpInfoMutable.value = null
    }
    updateRuntimeSettingAndMaybeReload(forceRuntimeApply = true) {
        container.settingsRepository.applyRoutingModePreset(preset, scope)
        emitRoutingScenarioSelected(preset.terminalLabelRes())
    }
    return true
}

internal fun HomeViewModel.startRoutingMode(
    preset: RoutingModePreset,
    scope: PrivacyRouteScope,
): Boolean {
    if (manualSubscriptionRefreshInProgressMutable.value) return false
    if (preset == RoutingModePreset.VPN_TOR && requiresTorStartPrompt(preset, scope)) return false
    if (!routingModePresetSelectable(preset, scope)) {
        return false
    }
    if (preset == RoutingModePreset.TOR) {
        return startTorRoutingMode(scope)
    }
    viewModelScope.launch {
        container.settingsRepository.applyRoutingModePreset(preset, scope)
        emitRoutingScenarioSelected(preset.terminalLabelRes())
        when (preset) {
            RoutingModePreset.TOR -> error("TOR start is handled before this coroutine")
            RoutingModePreset.VPN,
            RoutingModePreset.VPN_TOR,
            RoutingModePreset.SPLIT_INCLUDE,
            RoutingModePreset.SPLIT_EXCLUDE,
            -> startVpnConnectionInternal()
        }
    }
    return true
}

private fun HomeViewModel.requiresTorStartPrompt(preset: RoutingModePreset, scope: PrivacyRouteScope): Boolean {
    val target = coldUdpVpnTarget() ?: return false
    if (container.settingsRepository.settings.value.ui.parallelTorWithVpn && scope == PrivacyRouteScope.SELECTED_APPS) return false
    if (routingModePresetSelectable(preset, PrivacyRouteScope.SELECTED_APPS)) torTransitionPromptMutable.value = target
    return true
}

private fun HomeViewModel.startTorRoutingMode(scope: PrivacyRouteScope): Boolean {
    val snapshot = container.connectionController.snapshot.value
    if (snapshot.isPrimaryConnectionRuntime()) {
        return onConnectModeSwitchRequested(RoutingModePreset.TOR, scope) != ConnectModeSwitchRequestResult.REJECTED
    }
    if (isTorOnlyRuntimeActive(snapshot)) return true
    clearRuntimeReconnectRequired()
    torIpInfoMutable.value = null
    markTorOperation(HomeTorOperationKind.CONNECTING)
    if (android.net.VpnService.prepare(getApplication<Application>()) != null) {
        val accepted =
            enqueueVpnPermissionRequest(
                PendingConnectRequest(
                    profileId = FoxholeVpnService.TOR_ONLY_PROFILE_ID,
                    action = PendingConnectAction.TOR_ONLY_QUICK_START,
                    routingModeScope = scope,
                ),
            )
        if (!accepted) clearTorOperation()
        return accepted
    }
    startStandaloneTorRuntime(warnWholeDevice = scope == PrivacyRouteScope.ALL_APPS) {
        container.settingsRepository.applyRoutingModePreset(RoutingModePreset.TOR, scope)
        emitRoutingScenarioSelected(R.string.cli_st_tor)
    }
    return true
}

private fun RoutingModePreset.terminalLabelRes(): Int =
    when (this) {
        RoutingModePreset.VPN -> R.string.cli_st_vpn
        RoutingModePreset.TOR -> R.string.cli_st_tor
        RoutingModePreset.VPN_TOR -> R.string.cli_home_status_mode_vpn_tor
        RoutingModePreset.SPLIT_INCLUDE -> R.string.cli_route_split_include
        RoutingModePreset.SPLIT_EXCLUDE -> R.string.cli_route_split_exclude
    }

internal fun HomeViewModel.routingModePresetSelectable(
    preset: RoutingModePreset,
    scope: PrivacyRouteScope,
): Boolean {
    val settings = container.settingsRepository.settings.value
    val usesTor = preset == RoutingModePreset.TOR || preset == RoutingModePreset.VPN_TOR
    val prospective = applyRoutingModePresetTo(settings, preset, scope)
    if (usesTor && !settings.privacyRoute.permitted) {
        snackbars.tryEmit(errorBanner(R.string.privacy_route_core_forbidden))
        return false
    }
    if (usesTor && !prospective.torScopeRunnable()) {
        snackbars.tryEmit(errorBanner(R.string.privacy_route_select_apps_first))
        return false
    }
    if (routingPresetCollidesWithVpnIncludeSplit(preset, prospective)) {
        snackbars.tryEmit(errorBanner(R.string.error_tor_all_apps_needs_full_tunnel))
        return false
    }
    return true
}

internal fun routingPresetCollidesWithVpnIncludeSplit(
    preset: RoutingModePreset,
    prospective: com.foxhole.core.model.Settings,
): Boolean = preset == RoutingModePreset.VPN_TOR && prospective.torAllAppsCollidesWithVpnIncludeSplit()

internal fun HomeViewModel.createPreset(name: String) {
    viewModelScope.launch {
        runCatching {
            container.routingRepository.createPreset(
                name = name,
                activate = controlUiState.value.presets.isEmpty()
            )
        }
            .onSuccess { maybeReloadActiveRuntime() }
            .onFailure {
                emitError(
                    getApplication<Application>().userFacingErrorMessage(
                        it,
                        R.string.routing_preset_create_failed,
                    ),
                )
            }
    }
}

internal fun HomeViewModel.updatePreset(
    presetId: Long,
    name: String,
    overrideMode: RoutingPresetOverrideMode,
    enabled: Boolean,
) {
    viewModelScope.launch {
        runCatching { container.routingRepository.updatePreset(presetId, name, overrideMode, enabled) }
            .onSuccess { maybeReloadActiveRuntime() }
            .onFailure {
                emitError(
                    getApplication<Application>().userFacingErrorMessage(
                        it,
                        R.string.routing_preset_update_failed,
                    ),
                )
            }
    }
}

internal fun HomeViewModel.setActivePreset(presetId: Long?) {
    viewModelScope.launch {
        container.routingRepository.setActivePreset(presetId)
        maybeReloadActiveRuntime()
    }
}

internal fun HomeViewModel.deletePreset(presetId: Long) {
    viewModelScope.launch {
        container.routingRepository.deletePreset(presetId)
        maybeReloadActiveRuntime()
    }
}

internal fun HomeViewModel.saveRule(
    presetId: Long,
    ruleId: Long?,
    name: String,
    enabled: Boolean,
    order: Int?,
    action: RoutingRuleAction,
    matchDomains: List<String>,
    matchIpCidrs: List<String>,
    matchPorts: List<String>,
    matchProtocols: List<String>,
    matchNetworks: List<String>,
) {
    viewModelScope.launch {
        runCatching {
            container.routingRepository.upsertRule(
                presetId = presetId,
                ruleId = ruleId,
                name = name,
                enabled = enabled,
                order = order,
                action = action,
                matchDomains = matchDomains,
                matchIpCidrs = matchIpCidrs,
                matchPorts = matchPorts,
                matchProtocols = matchProtocols,
                matchNetworks = matchNetworks,
            )
        }.onSuccess {
            maybeReloadActiveRuntime()
        }.onFailure {
            emitError(
                getApplication<Application>().userFacingErrorMessage(
                    it,
                    R.string.routing_rule_save_failed,
                ),
            )
        }
    }
}

internal fun HomeViewModel.deleteRule(ruleId: Long) {
    viewModelScope.launch {
        container.routingRepository.deleteRule(ruleId)
        maybeReloadActiveRuntime()
    }
}

internal fun HomeViewModel.addCatalog(
    name: String,
    url: String,
) {
    viewModelScope.launch {
        runCatching { container.routingRepository.addCatalog(name, url) }
            .onFailure {
                emitError(
                    getApplication<Application>().userFacingErrorMessage(
                        it,
                        R.string.routing_catalog_add_failed,
                    ),
                )
            }
    }
}

internal fun HomeViewModel.refreshCatalog(catalogId: Long) {
    viewModelScope.launch {
        runCatching { container.routingRepository.refreshCatalog(catalogId) }
            .onSuccess { loadCatalogPreview(catalogId) }
            .onFailure {
                emitError(
                    getApplication<Application>().userFacingErrorMessage(
                        it,
                        R.string.routing_catalog_refresh_failed,
                    ),
                )
            }
    }
}

internal fun HomeViewModel.deleteCatalog(catalogId: Long) {
    viewModelScope.launch {
        container.routingRepository.deleteCatalog(catalogId)
        catalogPresetPreviewsMutable.value = catalogPresetPreviewsMutable.value - catalogId
    }
}

internal fun HomeViewModel.importPresetFromCatalog(
    catalogId: Long,
    presetId: String,
) {
    viewModelScope.launch {
        runCatching { container.routingRepository.importPresetFromCatalog(catalogId, presetId) }
            .onSuccess { emitSuccess(getApplication<Application>().getString(R.string.routing_preset_imported)) }
            .onFailure {
                emitError(
                    getApplication<Application>().userFacingErrorMessage(
                        it,
                        R.string.routing_catalog_import_failed,
                    ),
                )
            }
    }
}

internal fun HomeViewModel.loadCatalogPreview(catalogId: Long) {
    viewModelScope.launch {
        runCatching { container.routingRepository.previewCatalogPresets(catalogId) }
            .onSuccess { previews ->
                catalogPresetPreviewsMutable.value = catalogPresetPreviewsMutable.value + (catalogId to previews)
            }.onFailure {
                emitError(
                    getApplication<Application>().userFacingErrorMessage(
                        it,
                        R.string.routing_catalog_preview_failed,
                    ),
                )
            }
    }
}

internal suspend fun HomeViewModel.exportPresetDocument(presetId: Long): String = container.routingRepository.exportPresetDocument(
    presetId
)

data class GeoIpDatabaseUiState(
    val info: com.foxhole.core.runtime.GeoIpDatabaseInfo? = null,
    val phase: FoxholeUpdatePhase = FoxholeUpdatePhase.IDLE,
    val downloadProgress: RemoteDownloadProgress? = null,
    val failure: GeoIpFailure? = null,
) {
    val updating: Boolean get() = phase.isRunning
}

internal fun HomeViewModel.refreshGeoIpDatabaseInfo() {
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        val info = runCatching { container.geoIpUpdateRepository.currentInfo() }.getOrNull()
        geoIpDatabaseUiStateMutable.update { it.copy(info = info) }
    }
}

private fun HomeViewModel.setGeoIpUpdatePhase(phase: FoxholeUpdatePhase) {
    geoIpDatabaseUiStateMutable.update { it.copy(phase = phase, downloadProgress = null, failure = null) }
}

internal fun HomeViewModel.onGeoIpDatabaseUpdateRequested() {
    if (geoIpDatabaseUiStateMutable.value.updating) return
    geoIpDatabaseUpdateJob?.cancel()
    setGeoIpUpdatePhase(FoxholeUpdatePhase.CHECKING)
    val task = viewModelScope.launch(start = CoroutineStart.LAZY) {
        val owner = coroutineContext[kotlinx.coroutines.Job] ?: return@launch
        fun current() = owner.isActive && geoIpDatabaseUpdateJob === owner
        val result = try {
            container.geoIpUpdateRepository.refreshNow(
                onPhase = { phase -> if (current()) setGeoIpUpdatePhase(phase.toFoxholeUpdatePhase()) },
                onProgress = { bytes -> recordGeoIpProgress(bytes, ::current) },
            )
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) {
            if (current()) {
                geoIpDatabaseUiStateMutable.update {
                    it.copy(
                        phase = FoxholeUpdatePhase.FAILED,
                        failure = GeoIpFailure.INSTALL
                    )
                }
            }
            return@launch
        }
        if (!current()) return@launch
        refreshGeoIpDatabaseInfo()
        showGeoIpRefreshResult(result, ::current)
    }
    geoIpDatabaseUpdateJob = task
    task.start()
}

internal fun HomeViewModel.onGeoIpDatabaseUpdateCancel() {
    geoIpDatabaseUpdateJob?.cancel()
    geoIpDatabaseUpdateJob = null
    setGeoIpUpdatePhase(FoxholeUpdatePhase.IDLE)
}

internal suspend fun HomeViewModel.settleUpdatePhase(
    set: (FoxholeUpdatePhase) -> Unit,
    terminalPhase: FoxholeUpdatePhase,
) {
    set(terminalPhase)
    kotlinx.coroutines.delay(UPDATE_TERMINAL_STATUS_HOLD_MS)
    set(FoxholeUpdatePhase.IDLE)
}

internal const val UPDATE_TERMINAL_STATUS_HOLD_MS = 2_200L

private fun HomeViewModel.recordGeoIpProgress(bytes: com.foxhole.guard.runtime.RemoteDownloadProgress, current: () -> Boolean) {
    if (current()) {
        geoIpDatabaseUiStateMutable.update { state ->
            if (current() && state.phase == FoxholeUpdatePhase.DOWNLOADING && state.shouldShowProgress(bytes)) {
                state.copy(downloadProgress = bytes)
            } else {
                state
            }
        }
    }
}

private fun GeoIpDatabaseUiState.shouldShowProgress(bytes: com.foxhole.guard.runtime.RemoteDownloadProgress): Boolean =
    bytes.downloadedBytes >= bytes.totalBytes || downloadProgress?.let {
        (it.fraction * 100).toInt()
    } != (bytes.fraction * 100).toInt()

private suspend fun HomeViewModel.showGeoIpRefreshResult(result: com.foxhole.guard.runtime.GeoIpUpdateResult, current: () -> Boolean) {
    when (result.status) {
        com.foxhole.guard.runtime.GeoIpUpdateStatus.FAILED ->
            geoIpDatabaseUiStateMutable.update {
                it.copy(
                    phase = FoxholeUpdatePhase.FAILED,
                    downloadProgress = null,
                    failure = result.failure ?: GeoIpFailure.NETWORK
                )
            }
        else -> {
            setGeoIpUpdatePhase(
                if (result.status == com.foxhole.guard.runtime.GeoIpUpdateStatus.UPDATED) FoxholeUpdatePhase.DONE else FoxholeUpdatePhase.NO_UPDATE
            )
            kotlinx.coroutines.delay(UPDATE_TERMINAL_STATUS_HOLD_MS)
            if (current()) setGeoIpUpdatePhase(FoxholeUpdatePhase.IDLE)
        }
    }
}
