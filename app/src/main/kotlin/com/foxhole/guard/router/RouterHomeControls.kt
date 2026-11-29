package com.foxhole.guard.router

internal class RouterHomeAutomationHooks(
    val available: Boolean,
    val apply: (suspend (Boolean) -> Unit)?,
    val active: () -> Boolean,
)

internal class RouterHomeControls(
    private val operations: RouterConnectedOperations,
    private val pairingStore: RouterPairingStore,
    private val preferenceStore: RouterControlPreferenceStore,
    private val standard: RouterHomeAutomationHooks,
    private val smart: RouterHomeAutomationHooks,
    private val homeBound: () -> Boolean,
    private val clearConnection: () -> Unit,
    private val updateState: ((RouterControlState) -> RouterControlState) -> Unit,
) {
    @Volatile private var observedHomeActive: Boolean? = null
    val mayReportActive: Boolean get() = observedHomeActive != false

    fun homeMonitoringChanged(active: Boolean) {
        observedHomeActive = active
        updateState { current ->
            val effective = active && current.preferences?.enabled == true && current.preferences.homeAutodetection
            if (current.homeAutomationEffective == effective) {
                current
            } else {
                current.copy(
                    homeAutomationEffective = effective,
                    revision = current.revision + 1
                )
            }
        }
    }

    suspend fun setPublicIpConfirmed(confirmed: Boolean) = operations.owned {
        val preferences = requireNotNull(operations.state.value.preferences)
        val updated = preferences.copy(
            publicIpConfirmed = confirmed,
            homeVpnManagementEnabled = confirmed && preferences.homeVpnManagementEnabled,
            homeVpnDefaultPending = false
        )
        preferenceStore.save(updated)
        operations.checkOwner()
        updateManagementPreference(updated)
    }

    suspend fun setHideOfflineDevices(hidden: Boolean) = operations.owned {
        val preferences = requireNotNull(operations.state.value.preferences)
        val updated = preferences.copy(hideOfflineDevices = hidden)
        preferenceStore.save(updated)
        operations.checkOwner()
        operations.publish(operations.state.value.copy(preferences = updated))
    }

    suspend fun setHomeVpnManagement(enabled: Boolean) = operations.owned {
        val preferences = requireNotNull(operations.state.value.preferences)
        if (enabled) {
            if (!preferences.publicIpConfirmed) unsupportedRouterAction()
            val saved = pairingStore.readById(preferences.pairingId) ?: throw RouterApiFailure(RouterApiError.PIN)
            try {
                operations.checkOwner()
                if (!saved.active) {
                    throw RouterApiFailure(
                        RouterApiError.PIN
                    )
                }
            } finally { saved.clear() }
        }
        val updated = preferences.copy(homeVpnManagementEnabled = enabled, homeVpnDefaultPending = false)
        preferenceStore.save(updated)
        operations.checkOwner()
        updateManagementPreference(updated)
    }

    private fun updateManagementPreference(updated: RouterControlPreferences) {
        if (homeBound() && (!updated.publicIpConfirmed || !updated.homeVpnManagementEnabled)) {
            clearConnection()
            operations.publish(
                operations.state.value.copy(
                    stage = if (updated.enabled) RouterControlStage.OFFLINE else RouterControlStage.DISABLED,
                    preferences = updated,
                    snapshot = null,
                    engines = RouterEngineControlState(),
                    updates = RouterUpdateControlState()
                )
            )
        } else {
            operations.publish(operations.state.value.copy(preferences = updated))
        }
    }

    suspend fun observeSmartServer(snapshot: RouterControlSnapshot?) {
        val old = operations.state.value.preferences ?: return
        val value = old.copy(authenticatedHomeServerEnabled = routerVpnServerEnabled(snapshot))
        if (value != old) {
            preferenceStore.save(value)
            operations.checkOwner()
            operations.publish(operations.state.value.copy(preferences = value))
        }
    }
    suspend fun setSmartHome(enabled: Boolean, userVisible: () -> Boolean = { false }) = operations.owned {
        if (enabled && !userVisible()) unsupportedRouterAction()
        if (enabled && (!smart.available || smart.apply == null)) unsupportedRouterAction()
        val old = requireNotNull(operations.state.value.preferences)
        if (enabled) {
            operations.requireConnection()
            if (routerVpnServerEnabled(operations.state.value.snapshot) != true || !old.publicIpConfirmed || !old.homeVpnManagementEnabled) {
                unsupportedRouterAction()
            }
        }
        val updated = old.copy(
            homeAutodetection = enabled,
            authenticatedHomeServerEnabled = routerVpnServerEnabled(operations.state.value.snapshot)
        )
        preferenceStore.save(updated)
        operations.checkOwner()
        try {
            if (enabled && !userVisible()) unsupportedRouterAction()
            smart.apply?.invoke(enabled)
        } catch (failure: Exception) {
            preferenceStore.save(old)
            throw failure
        }
        operations.checkOwner()
        val actual = preferenceStore.read(old.pairingId)
        operations.checkOwner()
        operations.publish(
            operations.state.value.copy(preferences = actual, homeAutomationEffective = enabled && smart.active())
        )
    }
    suspend fun smartMonitoringChanged(status: RouterSmartMonitorState) {
        val id = operations.state.value.selectedRouterId ?: return
        val current = preferenceStore.read(id)
        if (operations.state.value.selectedRouterId != id) return
        homeMonitoringChanged(status == RouterSmartMonitorState.ACTIVE)
        updateState { value ->
            if (value.selectedRouterId != id) {
                value
            } else {
                value.copy(
                    preferences = current,
                    homeAutomationEffective = status == RouterSmartMonitorState.ACTIVE && current.homeAutodetection,
                    error = if (status == RouterSmartMonitorState.FAILED) RouterWizardError.UNAVAILABLE else value.error
                )
            }
        }
    }

    suspend fun setHomeAutodetection(enabled: Boolean) = operations.owned {
        if (enabled && (!standard.available || standard.apply == null)) {
            unsupportedRouterAction()
        }
        val preferences = requireNotNull(operations.state.value.preferences)
        if (enabled) operations.requireConnection()
        if (standard.apply != null) {
            standard.apply.invoke(enabled)
        } else {
            preferenceStore.save(preferences.copy(homeAutodetection = false))
        }
        operations.checkOwner()
        val updated = preferenceStore.read(preferences.pairingId)
        operations.checkOwner()
        if (updated.homeAutodetection != enabled) throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
        operations.publish(
            operations.state.value.copy(preferences = updated, homeAutomationEffective = enabled && standard.active())
        )
    }

    fun monitoringEffective(observedPreferences: RouterControlPreferences): Boolean =
        observedPreferences.homeAutodetection && if (smart.available) {
            smart.active()
        } else {
            standard.available && standard.apply != null && standard.active()
        }
}
