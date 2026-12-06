package com.foxhole.guard.router

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.atomic.AtomicBoolean

internal class RouterControlCoordinator(
    private val transport: RouterWizardTransport,
    private val pairingStore: RouterPairingStore,
    private val preferenceStore: RouterControlPreferenceStore,
    private val provisioner: RouterHttpProvisioner,
    val homeAutomationAvailable: Boolean = false,
    private val applyHomeAutomation: (suspend (Boolean) -> Unit)? = null,
    homeAutomationActive: () -> Boolean = { false },
    copyProfile: suspend (String) -> Unit,
    importProfile: suspend (String) -> Boolean = { false },
    private val beforeRouterSelection: (suspend () -> Unit)? = null,
    importAuthenticatedProfile: (suspend (RouterAuthenticatedProfileImport) -> Boolean)? = null,
    private val deviceUpdateRelay: RouterDeviceUpdateRelay? = null,
    val smartHomeAvailable: Boolean = false,
    applySmartHome: (suspend (Boolean) -> Unit)? = null,
    smartHomeActive: () -> Boolean = { false },
) : AutoCloseable {
    private val mutableState = MutableStateFlow(RouterControlState())
    val state: StateFlow<RouterControlState> = mutableState.asStateFlow()
    private val jobs: RouterControlJobs = RouterControlJobs(
        runChecked = { ticket, block -> operationFailures.run(ticket, block) },
        busyChanged = { busy ->
            val value = mutableState.value
            presentation.publish(if (busy) value.copy(busy = true, error = null) else value.copy(busy = false))
        },
    )

    val uiNotices = RouterUiNoticeGate()
    private val owner: Long get() = jobs.owner
    private var pairing: RouterPairing? = null
    private val panel = RouterControlPanelSession(transport, state, jobs::checkOwner)

    private val savedCatalog = RouterSavedCatalog(
        pairingStore,
        preferenceStore,
        transport,
        beforeRouterSelection,
        currentPairing = { pairing },
        checkOwner = jobs::checkOwner,
        versionChanged = { presentation.publish(mutableState.value.copy(lastAuthenticatedPackageVersion = it)) },
    )
    val availableRouterUpdateIds: StateFlow<Set<String>> = savedCatalog.availableRouterUpdateIds

    private val presentation: RouterControlPresentation = RouterControlPresentation(
        mutableState,
        jobs,
        panel,
        savedCatalog
    ) { home.mayReportActive }
    private val operationFailures = RouterControlFailures(
        state,
        homeBound = { panel.homeBound },
        clearConnection = panel::close,
        publish = presentation::publish,
        report = presentation::fail,
    )
    private val connectedOperations = RouterConnectedOperations(
        state,
        provisioner,
        jobs::checkOwner,
        presentation::publish,
        panel::requireConnection,
        jobs::operation
    )
    val engines = RouterEngineControls(connectedOperations) {
        mutableState.update { it.copy(engines = it.engines.copy(plan = null, failure = null)) }
    }
    val home = RouterHomeControls(
        connectedOperations,
        pairingStore,
        preferenceStore,
        RouterHomeAutomationHooks(homeAutomationAvailable, applyHomeAutomation, homeAutomationActive),
        RouterHomeAutomationHooks(smartHomeAvailable, applySmartHome, smartHomeActive),
        homeBound = { panel.homeBound },
        clearConnection = panel::close,
        updateState = { mutableState.update(it) },
    )
    val hardware = RouterHardwareControls(connectedOperations, { panel.connected }, panel::close)
    val devices = RouterDeviceControls(connectedOperations, { owner }, jobs::generation)
    val vpnServer = RouterVpnServerControls(connectedOperations, home::observeSmartServer)
    val routing = RouterRoutingControls(connectedOperations, preferenceStore, jobs::generation)
    val profiles = RouterProfileControls(
        connectedOperations,
        copyProfile,
        importProfile,
        importAuthenticatedProfile,
        pairingId = { requireNotNull(pairing).id },
        pairingIdentity = { requireNotNull(pairing).identity },
    )

    val phoneTransfers = RouterPhoneTransfers(
        connectedOperations,
        ::withPhoneTransferSession,
        { requireNotNull(pairing) },
        { owner },
        jobs::generation
    )

    val packageUpdates = RouterPackageControls(
        connectedOperations,
        hasConnection = { panel.connected },
        reopenReadOnly = { reopen(it, readOnly = true) },
        clearConnection = panel::close,
        rememberAuthenticatedVersion = savedCatalog::rememberAuthenticatedVersion,
        rememberPackageUpdateAvailability = savedCatalog::rememberPackageUpdateAvailability,
        stageOnPhone = deviceUpdateRelay?.let { relay ->
            {
                    connection, status, current ->
                relay.stageOnPhone(jobs, mutableState, presentation::publish, connection, status, current)
            }
        },
    )

    val tunnel = RouterTunnelControls(
        connectedOperations,
        mutableState,
        panel::requireStopConnection,
        home::observeSmartServer
    ) {
        packageUpdates.readOwned(preparePlan = false)
    }

    suspend fun renameRouter(id: String, label: String) = jobs.operation(indicateBusy = false) {
        pairingStore.renameSaved(id, label)
        jobs.checkOwner()
        savedCatalog.refresh()
        presentation.publish(mutableState.value)
    }

    suspend fun selectRouter(id: String) {
        close()
        jobs.operation {
            val inventory = pairingStore.listSaved()
            if (inventory.routers.none { it.id == id }) conflictingRouterState()
            if (inventory.selectedId != id) {
                beforeRouterSelection?.invoke()
                jobs.checkOwner()
                pairingStore.selectSaved(id)
                jobs.checkOwner()
            }
            openSelectedBounded(identifyConnected = false)
        }
    }

    suspend fun refreshConnectedRouter() {
        close()
        jobs.operation { openSelectedBounded(identifyConnected = true) }
    }

    fun checkHomeVpnTransport() {
        val error = panel.homeTransportError() ?: return
        close()
        mutableState.update { it.copy(error = error) }
    }

    suspend fun loadPairingState() = jobs.operation { loadPairingStateOwned() }

    suspend fun prepareDiscovery(forceLocal: Boolean = false): RouterManagementAccess {
        var access = RouterManagementAccess.UNAVAILABLE
        jobs.operation(indicateBusy = false) {
            loadPairingStateOwned()
            access = transport.managementAccess(pairing, mutableState.value.preferences, forceLocal)
            if (!access.canDiscover && transport.hasPhysicalWifi()) {
                val saved = pairingStore.readAll()
                try {
                    for (other in saved.filter { it.id != pairing?.id }) {
                        val candidate = transport.managementAccess(other, preferenceStore.read(other.id))
                        jobs.checkOwner()
                        if (candidate == RouterManagementAccess.LOCAL || candidate == RouterManagementAccess.VPN_ACTIVE) {
                            access = candidate
                            break
                        }
                    }
                } finally { saved.forEach(RouterPairing::clear) }
            }
            presentation.publish(mutableState.value.copy(entryAccess = access, error = null))
        }
        return access
    }

    private suspend fun loadPairingStateOwned() {
        panel.close()
        savedCatalog.refresh()
        val saved = pairingStore.read()
        try { jobs.checkOwner() } catch (error: Exception) {
            saved?.clear()
            throw error
        }
        pairing?.clear()
        pairing = saved
        if (saved == null) {
            presentation.publish(RouterControlState(stage = RouterControlStage.UNPAIRED))
            return
        }
        val preferences = preferenceStore.read(saved.id)
        jobs.checkOwner()
        val needsSetup = mutableState.value.clientCreationNeedsSetup && mutableState.value.preferences?.pairingId == saved.id
        presentation.publish(
            RouterControlState(
                stage = if (preferences.enabled) RouterControlStage.OFFLINE else RouterControlStage.DISABLED,
                preferences = preferences,
                address = saved.identity.endpoint.address,
                clientCreationNeedsSetup = needsSetup,
                lastAuthenticatedPackageVersion = savedCatalog.cachedVersion(saved)
            )
        )
    }

    suspend fun loadSavedRouterModel(id: String) = jobs.operation(indicateBusy = false) {
        val saved = pairing ?: return@operation
        if (saved.id != id || mutableState.value.selectedRouterId != id || !panel.connected) return@operation
        val (api, _) = panel.requireConnection(allowUpdates = true)
        val model = try {
            withTimeoutOrNull(4000) { api.packageStatus().routerInfo?.model }
        } catch (_: java.io.IOException) { null } ?: return@operation
        jobs.checkOwner()
        savedCatalog.rememberModel(saved, model)
        presentation.publish(mutableState.value)
    }

    suspend fun refreshRouterAbout() = jobs.operation(indicateBusy = false) {
        val connection = panel.requireConnection(allowUpdates = true)
        val info = connection.first.packageStatus()
        jobs.checkOwner()
        val country = provisioner.routerCountry(connection.first, connection.second)
        jobs.checkOwner()
        presentation.publish(
            mutableState.value.copy(
                about = info,
                aboutPairingId = mutableState.value.selectedRouterId,
                routerCountryCode = country,
                lastAuthenticatedPackageVersion = info.packageVersion ?: mutableState.value.lastAuthenticatedPackageVersion
            )
        )
    }

    private suspend fun withPhoneTransferSession(
        transfer: suspend (Pair<RouterPanelApi, RouterPanelSession>) -> RouterProfileTransfer,
    ) {
        val preferences = requireNotNull(mutableState.value.preferences)
        loadActionPairing(preferences)
        try {
            if (!panel.connected) reopen(preferences.copy(enabled = true))
            val connection = panel.requireConnection()
            val transferred = transfer(connection)
            jobs.checkOwner()
            presentation.publish(
                mutableState.value.copy(snapshot = transferred.snapshot, selectedServerId = transferred.profileId)
            )
        } finally {
            if (!preferences.enabled && owner == jobs.generation()) {
                panel.close()
                presentation.publish(
                    mutableState.value.copy(
                        stage = RouterControlStage.DISABLED,
                        preferences = preferences,
                        snapshot = null
                    )
                )
            }
        }
    }

    private val readCurrentSettingsOnNextOpen = AtomicBoolean(false)

    fun preparePairedOpen() { readCurrentSettingsOnNextOpen.set(true) }

    suspend fun openUserManagement(userVisible: () -> Boolean) = jobs.operation {
        if (userVisible()) openSelectedBounded(identifyConnected = true, userVisible = userVisible)
    }

    suspend fun open() = jobs.operation {
        openSelectedBounded(
            identifyConnected = true,
            currentSettingsOnly = readCurrentSettingsOnNextOpen.getAndSet(false)
        )
    }

    private suspend fun openSelectedBounded(identifyConnected: Boolean, currentSettingsOnly: Boolean = false, userVisible: (() -> Boolean)? = null) {
        val completed = withTimeoutOrNull(40_000) {
            openSelected(identifyConnected, currentSettingsOnly, userVisible)
            true
        } == true
        if (!completed) {
            jobs.checkOwner()
            presentation.fail(owner, RouterWizardError.NETWORK)
        }
    }

    private suspend fun openSelected(identifyConnected: Boolean, currentSettingsOnly: Boolean = false, userVisible: (() -> Boolean)? = null) {
        panel.close()
        savedCatalog.refresh()
        if (mutableState.value.entryAccess == RouterManagementAccess.REMOTE || !transport.hasPhysicalWifi()) {
            openSavedWithoutWifi()
            return
        }
        val match = savedCatalog.identify(identifyConnected)
        val saved = pairingStore.read()
        if (saved == null) {
            presentation.publish(RouterControlState(stage = RouterControlStage.UNPAIRED))
            return
        }
        val needsSetup = mutableState.value.clientCreationNeedsSetup && mutableState.value.preferences?.pairingId == saved.id
        bindSelectedIdentity(saved, match)
        savedCatalog.refresh()
        val preferences = preferenceStore.read(saved.id)
        jobs.checkOwner()
        presentation.publish(
            RouterControlState(
                stage = if (preferences.enabled) RouterControlStage.CONNECTING else RouterControlStage.DISABLED,
                preferences = preferences,
                address = requireNotNull(pairing).identity.endpoint.address,
                clientCreationNeedsSetup = needsSetup,
                lastAuthenticatedPackageVersion = savedCatalog.cachedVersion(requireNotNull(pairing))
            )
        )
        openDiscoveredManagement(preferences, saved, match, currentSettingsOnly, userVisible)
    }

    private suspend fun bindSelectedIdentity(saved: RouterPairing, match: RouterSavedIdentityMatch) {
        try {
            jobs.checkOwner()
            val observed = match.identity?.takeIf { match.pairingId == saved.id }
            val chosen = observed?.let(saved::atVerifiedIdentity) ?: saved
            try {
                if (chosen !== saved && saved.identity != observed) pairingStore.save(chosen)
                jobs.checkOwner()
                pairing?.clear()
                pairing = chosen

                if (chosen !== saved) saved.clear()
            } catch (error: Exception) {
                if (chosen !== saved) chosen.clear()
                throw error
            }
        } catch (error: Exception) {
            saved.clear()
            throw error
        }
    }

    private suspend fun openDiscoveredManagement(
        preferences: RouterControlPreferences,
        saved: RouterPairing,
        match: RouterSavedIdentityMatch,
        currentSettingsOnly: Boolean,
        userVisible: (() -> Boolean)?,
    ) {
        val inactiveSavedRouter = !preferences.enabled && saved.active && match.pairingId == saved.id
        if (inactiveSavedRouter && userVisible?.invoke() == true) {
            // The visible user action may unlock the pinned LAN pair, but background reads
            // must never migrate or re-enable a previously disabled consent preference.
            reopen(preferences.copy(enabled = true), readOnly = true, persistPreferences = false)
            jobs.checkOwner()
            if (mutableState.value.stage == RouterControlStage.CONNECTED && userVisible.invoke()) {
                val verified = requireNotNull(mutableState.value.preferences).copy(enabled = true)
                preferenceStore.save(verified)
                jobs.checkOwner()
                presentation.publish(mutableState.value.copy(preferences = verified))
            } else {
                panel.close()
                presentation.publish(
                    mutableState.value.copy(
                        stage = RouterControlStage.DISABLED,
                        preferences = preferences,
                        snapshot = null
                    )
                )
            }
            return
        }
        if ((preferences.enabled || currentSettingsOnly) && match.pairingId == saved.id) {
            reopen(preferences, readOnly = currentSettingsOnly)
            if (currentSettingsOnly) {
                if (preferences.enabled) {
                    packageUpdates.readOwned(preparePlan = false)
                } else {
                    val current = mutableState.value
                    panel.close()
                    presentation.publish(current.copy(stage = RouterControlStage.DISABLED))
                }
            }
        } else if (preferences.enabled) {
            presentation.publish(
                mutableState.value.copy(
                    stage = RouterControlStage.OFFLINE,
                    error = if (match.unknownIdentity) RouterWizardError.IDENTITY else RouterWizardError.UNAVAILABLE
                )
            )
        }
    }

    private suspend fun openSavedWithoutWifi() {
        val saved = pairingStore.read()
        try { jobs.checkOwner() } catch (failure: Exception) {
            saved?.clear()
            throw failure
        }
        pairing?.clear()
        pairing = saved
        if (saved == null) {
            presentation.publish(RouterControlState(stage = RouterControlStage.UNPAIRED))
            return
        }
        val preferences = preferenceStore.read(saved.id)
        jobs.checkOwner()
        presentation.publish(
            RouterControlState(
                stage = if (preferences.enabled) RouterControlStage.CONNECTING else RouterControlStage.DISABLED,
                preferences = preferences,
                address = saved.identity.endpoint.address,
                lastAuthenticatedPackageVersion = savedCatalog.cachedVersion(saved)
            )
        )
        if (preferences.enabled) reopen(preferences)
    }

    suspend fun setEnabled(enabled: Boolean) = jobs.operation {
        val preferences = requireNotNull(mutableState.value.preferences)
        if (!enabled) {
            if (homeAutomationAvailable && applyHomeAutomation != null) {
                applyHomeAutomation.invoke(
                    false
                )
                jobs.checkOwner()
            }
            panel.close()
            jobs.checkOwner()
            val updated = preferences.copy(enabled = false)
            preferenceStore.save(updated)
            jobs.checkOwner()
            presentation.publish(
                mutableState.value.copy(
                    stage = RouterControlStage.DISABLED,
                    preferences = updated,
                    snapshot = null,
                    selectedServerId = null,
                    homeAutomationEffective = false,
                    engines = RouterEngineControlState()
                )
            )
        } else {
            if (pairing == null) pairing = pairingStore.read() ?: throw RouterApiFailure(RouterApiError.PIN)
            jobs.checkOwner()
            reopen(preferences.copy(enabled = true))
            jobs.checkOwner()
            val updated = requireNotNull(mutableState.value.preferences).copy(enabled = true)
            preferenceStore.save(updated)
            jobs.checkOwner()
            presentation.publish(mutableState.value.copy(preferences = updated))
        }
    }

    suspend fun refresh() = jobs.operation {
        val preferences = requireNotNull(mutableState.value.preferences)
        if (!preferences.enabled) unsupportedRouterAction()
        reopen(preferences)
    }

    suspend fun unpair(expectedId: String, deletePackage: Boolean = false) = jobs.operation {
        if (expectedId != mutableState.value.preferences?.pairingId) {
            val inventory = pairingStore.listSaved()
            jobs.checkOwner()
            if (deletePackage || inventory.selectedId != mutableState.value.selectedRouterId ||
                !inventory.hasUnselectedRouter(expectedId)
            ) {
                conflictingRouterState()
            }
            pairingStore.remove(expectedId)
            jobs.checkOwner()
            savedCatalog.removeUpdateBadge(expectedId)
            savedCatalog.refresh()
            presentation.publish(mutableState.value)
            return@operation
        }
        val saved = pairing ?: pairingStore.read()?.also {
            jobs.checkOwner()
            pairing = it
        } ?: conflictingRouterState()
        if (saved.id != expectedId || mutableState.value.preferences?.pairingId != expectedId) {
            conflictingRouterState()
        }
        applyHomeAutomation?.invoke(false)
        jobs.checkOwner()
        if (deletePackage) {
            val preferences = requireNotNull(mutableState.value.preferences)
            if (!panel.connected) reopen(preferences.copy(enabled = true))
            val connection = panel.requireConnection()
            val revision = requireNotNull(mutableState.value.snapshot).revision
            provisioner.removePackage(connection.first, connection.second, expectedId, revision)
            jobs.checkOwner()
        }
        pairingStore.remove(expectedId)
        jobs.checkOwner()
        savedCatalog.removeUpdateBadge(expectedId)
        panel.close()
        pairing?.clear()
        pairing = null
        savedCatalog.refresh()
        if (savedCatalog.selectedId == null) {
            presentation.publish(RouterControlState(stage = RouterControlStage.UNPAIRED))
        } else {
            val next = requireNotNull(pairingStore.read())
            pairing = next
            val preferences = preferenceStore.read(next.id)
            jobs.checkOwner()
            presentation.publish(
                RouterControlState(
                    stage = if (preferences.enabled) RouterControlStage.OFFLINE else RouterControlStage.DISABLED,
                    preferences = preferences,
                    address = next.identity.endpoint.address
                )
            )
        }
    }

    private suspend fun loadActionPairing(preferences: RouterControlPreferences) {
        val saved = pairingStore.read() ?: conflictingRouterState()
        try {
            jobs.checkOwner()
            if (saved.id != preferences.pairingId) conflictingRouterState()
            pairing?.clear()
            pairing = saved
        } catch (error: Exception) {
            saved.clear()
            throw error
        }
    }

    private suspend fun reopen(preferences: RouterControlPreferences, readOnly: Boolean = false, persistPreferences: Boolean = true) {
        panel.close()
        val saved = pairing ?: pairingStore.read()?.also {
            jobs.checkOwner()
            pairing = it
        } ?: throw RouterApiFailure(RouterApiError.PIN)
        val (client, unlocked) = panel.open(saved, preferences)
        val current = provisioner.snapshot(client, unlocked)
        jobs.checkOwner()
        val observedPreferences = preferences.withPublicIpv4Evidence(current.publicIpv4Available)
            .copy(authenticatedHomeServerEnabled = routerVpnServerEnabled(current)).let {
                if (client.homeVpnBound) it else transport.authenticatedWifiPreferences(saved, it)
            }
        if (persistPreferences && observedPreferences != preferences) {
            preferenceStore.save(observedPreferences)
            jobs.checkOwner()
        }
        if (!saved.active) {
            val activated = saved.activated()
            try {
                pairingStore.save(activated)
                jobs.checkOwner()
            } finally { activated.clear() }
        }
        val automation = home.monitoringEffective(observedPreferences)
        presentation.publish(
            mutableState.value.copy(
                stage = RouterControlStage.CONNECTED,
                preferences = observedPreferences,
                snapshot = current,
                selectedServerId = current.desiredServerId ?: mutableState.value.selectedServerId?.takeIf { id ->
                    current.servers.any {
                        it.routerControlText("id") == id
                    }
                }
                    ?: current.servers.singleOrNull()?.routerControlText("id"),
                homeAutomationEffective = automation,
                clientCreationNeedsSetup = mutableState.value.clientCreationNeedsSetup && current.clients.none {
                    it["provisioned"] == JsonPrimitive(true)
                },
                remoteClients = unknownRouterClientStatuses(current),
                routerCountryCode = null
            )
        )
        if (readOnly) return
        refreshCountryAfterReopen(client, unlocked, observedPreferences)
    }

    private suspend fun refreshCountryAfterReopen(
        client: RouterPanelApi,
        unlocked: RouterPanelSession,
        observedPreferences: RouterControlPreferences,
    ) {
        // Discover a surviving manual/automatic transaction before any normal country-policy write.
        packageUpdates.readOwned()
        if (mutableState.value.updates.running) return
        val country = provisioner.routerCountry(client, unlocked)
        jobs.checkOwner()
        presentation.publish(mutableState.value.copy(routerCountryCode = country))
        if (observedPreferences.countryAuto && country != null) {
            val live = mutableState.value
            val old = live.preferences ?: observedPreferences
            val direct = routerCountryDirectControl(old, country, live.snapshot).checked
            val display = old.copy(countryCode = country, countrySitesDirect = direct)
            if (display != old) {
                preferenceStore.save(display)
                jobs.checkOwner()
                presentation.publish(mutableState.value.copy(preferences = display))
            }
        }
    }

    override fun close() {
        routing.clearConfirmation()
        savedCatalog.clearStatuses()
        jobs.cancel()
        panel.close()
        pairing?.clear()
        pairing = null
        presentation.closed()
    }
}
