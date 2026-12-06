package com.foxhole.guard.router

import android.net.ConnectivityManager
import android.os.SystemClock
import com.foxhole.core.network.ensurePublicSubscriptionUrl
import com.foxhole.guard.router.profile.ImportedVpnProfiles
import com.foxhole.guard.router.profile.InsecureTlsConsentRequired
import com.foxhole.guard.router.profile.ProfileImportFailure
import com.foxhole.guard.router.profile.VpnProfileImporter
import com.foxhole.guard.router.profile.exportVpnProfile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

internal typealias RouterMobileCall = suspend (RouterPanelApi, RouterMobileAction, JsonObject) -> JsonObject

internal class RouterControlSnapshot(
    val revision: Long,
    val settings: JsonObject,
    val countries: JsonArray,
    val devices: JsonArray,
    val sites: JsonArray,
    val servers: List<JsonObject>,
    val clients: List<JsonObject>,
    val desiredServerId: String?,
    val connected: Boolean,
    val packageRemovalAvailable: Boolean = false,
    val publicIpv4Available: Boolean? = null,
    val installedProtocols: Set<RouterInstallProtocol>? = null,
    val vpnSessionSince: Long? = null,
    val activeServerId: String? = null,
) {
    val gamesDirect: Boolean?
        get() = (settings["gamesDirect"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

    override fun toString(): String = "RouterControlSnapshot(revision=$revision, servers=${servers.size}, clients=${clients.size})"
}

internal data class RouterPhoneHandoffStatus(val claimId: String, val expiresAtElapsedMs: Long, val policyRevision: Long)
internal data class RouterPhoneStatus(
    val pairingId: String,
    val lanDeviceId: String?,
    val address: String,
    val proof: RouterHomeProof?,
    val confirmedOff: RouterHomeOffEvidence? = null,
    val handoff: RouterPhoneHandoffStatus? = null,
    val handoffKnown: Boolean = false,
    val observedUptimeMs: Long? = null,
    val receivedAtElapsedMs: Long? = null,
    val requestDurationMs: Long? = null
)

internal data class RouterPanelCapabilities(
    val coreProtocols: Set<String>,
    val legacyProtocols: Set<String>,
    val inboundProtocols: Set<String>,
    val subscriptionSelection: Boolean,
    val independentPhoneChoices: Boolean,
    val phoneRegistration: Boolean,
    val homeProof: Boolean,
    val phoneHandoff: Boolean = false,
    val providerResolve: Boolean = false,
    val profileSourceImport: Boolean = false,
    val packageUpdates: Boolean = false,
    val coreCohortRelay: Int = 0
)

internal data class RouterClientCreation(val snapshot: RouterControlSnapshot, val clientId: String, val provisioned: Boolean)

internal fun validRouterClientName(value: String): Boolean = value.trim().isNotEmpty() &&
    value.toByteArray(Charsets.UTF_8).size <= 48 && value.none(Char::isISOControl)

internal class RouterHttpProvisioner(
    private val mobileCall: RouterMobileCall = { api, action, payload -> api.mobileRequest(action, payload) },
    private val localAddress: (RouterTlsIdentity) -> String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val elapsedMs: () -> Long = SystemClock::elapsedRealtime,
    private val coreProtocols: Set<String>? = null,
    private val supportsSubscriptionSelection: Boolean? = null,
    private val supportsIndependentPhoneChoices: Boolean? = null,
    private val pairingStore: RouterPairingStore? = null,
) : RouterWizardProvisioner {
    override val supportedInboundProtocols = setOf("hysteria2")
    override val supportsHomeAutodetection = false

    override suspend fun availableInboundProtocols(api: RouterPanelApi, session: RouterPanelSession): Set<String> {
        return capabilities(api, session).inboundProtocols
    }

    override suspend fun routerCountry(api: RouterPanelApi, session: RouterPanelSession): String? = try {
        parseRouterWanCountry(api.telemetry(session))
    } catch (failure: RouterApiFailure) {
        if (failure.kind in setOf(RouterApiError.NETWORK, RouterApiError.UNAVAILABLE, RouterApiError.UNSUPPORTED, RouterApiError.INVALID_RESPONSE)) null else throw failure
    }

    override suspend fun updateStatus(api: RouterPanelApi, session: RouterPanelSession): RouterUpdateStatus =
        parseRouterUpdateStatus(pairedRequest(api, session, RouterMobileAction.UPDATES_STATUS, JsonObject(emptyMap())))

    override suspend fun setUpdateAuto(api: RouterPanelApi, session: RouterPanelSession, status: RouterUpdateStatus, enabled: Boolean): RouterUpdateStatus {
        val updated = parseRouterUpdateStatus(
            pairedRequest(
                api,
                session,
                RouterMobileAction.UPDATES_SETTINGS,
                buildJsonObject {
                    put("expectedRevision", status.revision)
                    put("autoUpdateEnabled", enabled)
                }
            )
        )
        if (updated.routerId != status.routerId || updated.revision < status.revision) invalidEngineResponse()
        val changeWithoutRevision = enabled != status.autoUpdate.enabled && updated.revision == status.revision
        if (changeWithoutRevision || updated.autoUpdate.enabled != enabled) invalidEngineResponse()
        return updated
    }

    suspend fun setCountryRule(
        api: RouterPanelApi,
        session: RouterPanelSession,
        current: RouterControlSnapshot,
        code: String,
        direct: Boolean
    ): RouterControlSnapshot {
        if (code !in COUNTRIES) unsupportedRouterAction()
        val updated = updateCountry(api, session, current, code, direct)
        val verified = snapshot(api, session)
        if (verified.revision < updated.revision || verified.settings["localRules"] != JsonPrimitive(true) ||
            verified.countries.mapNotNull { it as? JsonObject }.singleOrNull { it.optionalString("code") == code }
                ?.optionalString("route") != (if (direct) "direct" else "vpn")
        ) {
            invalidRouterResponse()
        }
        return verified
    }

    suspend fun setGamesDirect(
        api: RouterPanelApi,
        session: RouterPanelSession,
        current: RouterControlSnapshot,
        enabled: Boolean,
    ): RouterControlSnapshot {
        val previous = current.gamesDirect ?: unsupportedRouterAction()
        if (previous == enabled) return current
        val payload = buildJsonObject {
            put("revision", current.revision)
            put("settings", JsonObject(current.settings + ("gamesDirect" to JsonPrimitive(enabled))))
            put("countries", current.countries)
            put("devices", current.devices)
            put("sites", current.sites)
        }
        validateSettingsPayload(payload, session)
        val applied = parseProvisionedRouterSnapshot(pairedRequest(api, session, RouterMobileAction.SETTINGS, payload))
        if (applied.revision <= current.revision || applied.gamesDirect != enabled) invalidRouterResponse()
        val verified = snapshot(api, session)
        if (verified.revision < applied.revision || verified.gamesDirect != enabled) invalidRouterResponse()
        return verified
    }

    suspend fun capabilities(api: RouterPanelApi, session: RouterPanelSession): RouterPanelCapabilities {
        val result = pairedRequest(api, session, RouterMobileAction.PHONE_CAPABILITIES, JsonObject(emptyMap()))
        val actual = parseRouterPanelCapabilities(result)
        return actual.copy(
            coreProtocols = coreProtocols?.let { actual.coreProtocols.intersect(it) } ?: actual.coreProtocols,
            subscriptionSelection = actual.subscriptionSelection && supportsSubscriptionSelection != false,
            independentPhoneChoices = actual.independentPhoneChoices && supportsIndependentPhoneChoices != false
        )
    }

    override suspend fun finish(
        api: RouterPanelApi,
        session: RouterPanelSession,
        pairing: RouterPairing,
        options: RouterWizardOptions,
        selectedProfile: RouterProfileSelection?
    ): RouterWizardResult {
        requirePaired(session)
        require(pairing.identity == api.identity)
        val country = options.countryCode
        val applyCountry = validateProvisioningOptions(options, country, selectedProfile, pairingStore)
        val capability = capabilities(api, session)
        validatePhoneCapabilities(options, selectedProfile, capability)
        val subscription = selectedProfile?.sourceUrl?.let { subscriptionMetadata(selectedProfile) }
        val selected = selectedProfile?.let { compatibleConfiguration(it, capability) }
        val configuration = selected?.value
        if (options.createRemoteProfile && "hysteria2" !in capability.inboundProtocols) unsupportedRouterAction()
        currentCoroutineContext().ensureActive()
        var snapshot = snapshot(api, session)
        if (applyCountry) {
            validateSettingsPayload(
                countryPayload(
                    snapshot,
                    country,
                    options.countrySitesDirect,
                    options.localRules,
                    allLan = options.localRules != null
                ),
                session
            )
        }
        if (configuration != null) {
            snapshot = savePhoneSelection(
                api, session, pairing, requireNotNull(selectedProfile), requireNotNull(selected),
                subscription, snapshot
            ).snapshot
        }
        val applied = applyWizardRouting(api, session, snapshot, country, applyCountry, options)
        if (!options.registerPhone && !options.createRemoteProfile) return RouterWizardResult(pairing.id)
        return provisionPhone(api, session, pairing, options, capability, applied.revision, localAddress, io)
    }

    private suspend fun applyWizardRouting(
        api: RouterPanelApi,
        session: RouterPanelSession,
        snapshot: RouterControlSnapshot,
        country: String,
        applyCountry: Boolean,
        options: RouterWizardOptions,
    ): RouterControlSnapshot {
        if (applyCountry) {
            return updateCountry(
                api,
                session,
                snapshot,
                country,
                options.countrySitesDirect,
                options.localRules,
                allLan = options.localRules != null
            )
        }
        val enabled = options.localRules ?: return snapshot
        val settings = localRoutingSettings(snapshot, enabled, allLan = true)
        if (settings != snapshot.settings) {
            val payload = buildJsonObject {
                put("revision", snapshot.revision)
                put("settings", settings)
                put("countries", snapshot.countries)
                put("devices", snapshot.devices)
                put("sites", snapshot.sites)
            }
            validateSettingsPayload(payload, session)
            val observed =
                parseProvisionedRouterSnapshot(pairedRequest(api, session, RouterMobileAction.SETTINGS, payload))
            if (observed.settings["localRules"] != JsonPrimitive(enabled) || observed.settings["localScope"] != JsonPrimitive("all")) invalidRouterResponse()
            return observed
        }
        return snapshot
    }

    suspend fun snapshot(api: RouterPanelApi, session: RouterPanelSession): RouterControlSnapshot {
        requirePaired(session)
        return parseProvisionedRouterSnapshot(api.state(session))
    }

    suspend fun phoneTransferCapabilities(api: RouterPanelApi, session: RouterPanelSession): RouterPanelCapabilities {
        val capability = capabilities(api, session)
        return routerPhoneTransferCapabilities(capability, snapshot(api, session).installedProtocols)
    }

    suspend fun canTransferPhoneSelection(selection: RouterProfileSelection, capability: RouterPanelCapabilities): Boolean {
        if (selection.sourceUrl != null && !capability.subscriptionSelection) return false
        return try {
            compatibleConfiguration(selection, capability)
            true
        } catch (failure: RouterApiFailure) {
            if (failure.kind in setOf(RouterApiError.UNSUPPORTED, RouterApiError.INSECURE_TLS)) false else throw failure
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    suspend fun validatePhoneSelection(api: RouterPanelApi, session: RouterPanelSession, selection: RouterProfileSelection) {
        val capability = phoneTransferCapabilities(api, session)
        if (selection.sourceUrl != null && !capability.subscriptionSelection) unsupportedRouterAction()
        val selected = compatibleConfiguration(selection, capability)
        val tested = pairedRequest(
            api,
            session,
            RouterMobileAction.PROFILE_TEST,
            buildJsonObject {
                put("config", selected.value)
                if (selected.core) put("engine", "core")
            }
        )
        if (!tested.routerBoolean("valid") || tested.routerString("scope") != "config" || tested.routerString("code") != "validated") invalidRouterResponse()
        val admitted = tested["configSha256"]?.let {
            (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.contentOrNull ?: invalidRouterResponse()
        }
        if (!admitted.validConfigDigest(required = selected.core)) invalidRouterResponse()
    }

    suspend fun sendSelection(
        api: RouterPanelApi,
        session: RouterPanelSession,
        pairing: RouterPairing,
        selection: RouterProfileSelection
    ): RouterProfileTransfer {
        requirePaired(session)
        require(pairing.identity == api.identity)
        if (pairingStore == null) unsupportedRouterAction()
        val capability = capabilities(api, session)
        if (selection.sourceUrl != null && !capability.subscriptionSelection) unsupportedRouterAction()
        val subscription = selection.sourceUrl?.let { subscriptionMetadata(selection) }
        val prepared = compatibleConfiguration(selection, capability)
        val current = snapshot(api, session)
        val actual = routerPhoneTransferCapabilities(capability, current.installedProtocols)
        val selected = if (actual.coreProtocols == capability.coreProtocols) {
            prepared
        } else {
            compatibleConfiguration(
                selection,
                actual
            )
        }
        val saved = savePhoneSelection(api, session, pairing, selection, selected, subscription, current)
        val verified = snapshot(api, session)
        if (verified.revision < saved.snapshot.revision || verified.servers.none {
                it.routerString("id") == saved.profileId
            }
        ) {
            invalidRouterResponse()
        }
        return RouterProfileTransfer(verified, saved.profileId)
    }

    private suspend fun reconcilePendingSelection(
        api: RouterPanelApi,
        session: RouterPanelSession,
        pendingId: String,
        initial: RouterControlSnapshot,
        selected: SelectedConfiguration,
        name: String,
        subscription: JsonObject?,
        admittedDigest: String?,
    ): RouterControlSnapshot {
        val core = selected.core
        val configuration = selected.value
        var snapshot = initial
        val candidate = snapshot.servers.singleOrNull {
            it.routerString("id") == pendingId
        } ?: conflictingRouterState()
        val read = readProfile(api, session, pendingId)
        if (!configurationMatches(
                read,
                configuration,
                admittedDigest,
                core
            )
        ) {
            conflictingRouterState()
        }
        if (read["subscription"].let { if (it == JsonNull) null else it } != subscription) {
            snapshot = parseProvisionedRouterSnapshot(
                pairedRequest(
                    api, session, RouterMobileAction.PROFILE_SAVE,
                    profilePayload(
                        snapshot, configuration,
                        candidate.routerString("id"), name, core, subscription
                    )
                )
            )
        }
        verifyProfile(api, session, pendingId, configuration, admittedDigest, core, subscription)
        return snapshot
    }

    private suspend fun savePhoneSelection(
        api: RouterPanelApi,
        session: RouterPanelSession,
        pairing: RouterPairing,
        selectedProfile: RouterProfileSelection,
        selected: SelectedConfiguration,
        subscription: JsonObject?,
        initial: RouterControlSnapshot
    ): RouterProfileTransfer {
        var snapshot = initial
        val configuration = selected.value
        val core = selected.core
        val tested = pairedRequest(
            api,
            session,
            RouterMobileAction.PROFILE_TEST,
            buildJsonObject {
                put("config", configuration)
                if (core) put("engine", "core")
            }
        )
        if (!tested.routerBoolean("valid") || tested.routerString("scope") != "config" || tested.routerString("code") != "validated") invalidRouterResponse()
        val endpoint = tested.routerString("endpoint")
        val name = routerTransferDisplayName(selectedProfile.displayName)
        if (endpoint.length !in 1..320 || endpoint.any(Char::isISOControl)) invalidRouterResponse()
        val admittedDigest = tested["configSha256"]?.let {
            (it as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: invalidRouterResponse()
        }
        if (!admittedDigest.validConfigDigest(required = core)) invalidRouterResponse()
        var matchingId: String? = null
        val syncIdentity = syncIdentity(configuration, subscription, core)
        val pendingId = requireNotNull(pairingStore).pendingSelection(pairing, syncIdentity)
        if (pendingId != null) {
            snapshot = reconcilePendingSelection(api, session, pendingId, snapshot, selected, name, subscription, admittedDigest)
            matchingId = pendingId
        }
        if (pendingId == null) {
            matchingId = findStoredSelection(api, session, snapshot, endpoint, selected, subscription, admittedDigest)
        }
        if (matchingId == null) {
            val previousIds = snapshot.servers.map { it.routerString("id") }.toSet()
            snapshot = parseProvisionedRouterSnapshot(pairedRequest(api, session, RouterMobileAction.PROFILE_SAVE, profilePayload(snapshot, configuration, "", name, core, subscription)))
            val createdId = snapshot.servers.map {
                it.routerString("id")
            }.filterNot { it in previousIds }.singleOrNull() ?: invalidRouterResponse()
            savePendingSync(pairing, createdId, syncIdentity)
            verifyProfile(api, session, createdId, configuration, admittedDigest, core, subscription)
            matchingId = createdId
        }
        savePendingSync(pairing, null, null)
        return RouterProfileTransfer(snapshot, requireNotNull(matchingId))
    }

    suspend fun sendProfile(api: RouterPanelApi, session: RouterPanelSession, name: String, configuration: String): RouterProfileTransfer {
        requirePaired(session)
        val label = routerTransferDisplayName(name)
        if (configuration.isBlank() || configuration.toByteArray(Charsets.UTF_8).size > 262144 ||
            configuration.contains('\u0000')
        ) {
            unsupportedRouterAction()
        }
        val capability = capabilities(api, session)
        if (configuration.startsWith("https://", true) || configuration.startsWith("ssconf://", true)) {
            configuration.ensurePublicSubscriptionUrl(resolveHost = false)
            if (!capability.profileSourceImport) unsupportedRouterAction()
        }
        val core = capability.coreProtocols.isNotEmpty()
        val wireConfiguration = if (core) configuration else legacyHysteriaConfiguration(configuration)
        val tested = pairedRequest(
            api,
            session,
            RouterMobileAction.PROFILE_TEST,
            buildJsonObject {
                put("config", wireConfiguration)
                if (core) put("engine", "core")
            }
        )
        val admission = transferredAdmission(tested, capability, core)
        val current = snapshot(api, session)
        val matching = findTransferredProfile(api, session, current, admission, core, wireConfiguration)
        if (matching != null) return RouterProfileTransfer(current, matching)
        val prior = current.servers.map { it.routerString("id") }.toSet()
        val saved = parseProvisionedRouterSnapshot(
            pairedRequest(
                api,
                session,
                RouterMobileAction.PROFILE_SAVE,
                profilePayload(current, wireConfiguration, "", label, core, null)
            )
        )
        val id = createdServerId(saved, current.revision, prior)
        if (!transferredProfileMatches(
                readProfile(api, session, id),
                wireConfiguration,
                admission.second,
                core
            )
        ) {
            invalidRouterResponse()
        }
        val verified = snapshot(api, session)
        if (verified.revision < saved.revision || verified.servers.none {
                it.routerString("id") == id
            }
        ) {
            invalidRouterResponse()
        }
        return RouterProfileTransfer(verified, id)
    }

    private suspend fun findTransferredProfile(
        api: RouterPanelApi,
        session: RouterPanelSession,
        current: RouterControlSnapshot,
        admission: Pair<String, String?>,
        core: Boolean,
        wireConfiguration: String,
    ): String? {
        val matches = mutableListOf<String>()
        for (server in current.servers.filter { it.routerString("endpoint") == admission.first }) {
            val id = server.routerString("id")
            if (transferredProfileMatches(
                    readProfile(api, session, id),
                    wireConfiguration,
                    admission.second,
                    core
                )
            ) {
                matches += id
            }
        }
        if (matches.size > 1) conflictingRouterState()
        return matches.singleOrNull()
    }

    private fun transferredAdmission(value: JsonObject, capability: RouterPanelCapabilities, core: Boolean): Pair<String, String?> {
        if (!value.routerBoolean("valid") || value.routerString("scope") != "config" || value.routerString("code") != "validated") invalidRouterResponse()
        val protocols = if (core) capability.coreProtocols else capability.legacyProtocols
        if (value.routerString("protocol") !in protocols) unsupportedRouterAction()
        val endpoint = value.routerString("endpoint")
        if (endpoint.length !in 1..320 || endpoint.any(Char::isISOControl)) invalidRouterResponse()
        val digest = value["configSha256"]?.let {
            (it as? JsonPrimitive)?.takeIf { item -> item.isString }?.contentOrNull ?: invalidRouterResponse()
        }
        if (digest != null && !digest.matches(CONFIG_SHA256)) invalidRouterResponse()
        if (core && digest == null) invalidRouterResponse()
        return endpoint to digest
    }

    private fun transferredProfileMatches(value: JsonObject, raw: String, digest: String?, core: Boolean): Boolean {
        if (!configurationMatches(value, raw, digest, core)) return false
        if (!core) return true
        val portable = value["portableProfile"] as? JsonObject ?: return false
        return portable.routerString("content") == raw && portable.routerString("sha256") == contentDigest(raw) &&
            portable.routerString("configSha256") == digest
    }

    suspend fun phoneStatus(api: RouterPanelApi, session: RouterPanelSession, expectedPairId: String): RouterPhoneStatus {
        requirePaired(session)
        val address = localAddress(
            api.identity
        ).also { if (routerLanAddress(it) == null) invalidRouterResponse() }
        val requestedAt = elapsedMs()
        val result =
            pairedRequest(api, session, RouterMobileAction.PHONE_STATUS, buildJsonObject { put("address", address) })
        val receivedAt = elapsedMs()
        return parsePhoneStatus(result, expectedPairId, address, receivedAt, receivedAt - requestedAt)
    }

    suspend fun resolveProvider(
        api: RouterPanelApi,
        session: RouterPanelSession,
        expectedPair: String,
        host: String,
        routerUptimeNow: () -> Long
    ): RouterProviderResolution {
        requirePaired(session)
        val normalized = routerProviderHostname(host)
        val address = localAddress(
            api.identity
        ).also { if (routerLanAddress(it) == null) invalidRouterResponse() }
        val at = elapsedMs()
        val value = pairedRequest(
            api,
            session,
            RouterMobileAction.PHONE_RESOLVE,
            buildJsonObject {
                put("address", address)
                put("host", normalized)
            }
        )
        currentCoroutineContext().ensureActive()
        val received = elapsedMs()
        return parseRouterProviderResolution(
            value,
            expectedPair,
            normalized,
            routerUptimeNow(),
            received,
            received - at
        )
    }

    private suspend fun compatibleConfiguration(selection: RouterProfileSelection, capability: RouterPanelCapabilities): SelectedConfiguration = withContext(
        io
    ) {
        val export = selection.selectedConfiguration
        if (export.toByteArray(Charsets.UTF_8).size !in 1..262144) unsupportedRouterAction()
        val importer = VpnProfileImporter()
        val imported = importTransferConfiguration(importer, export)
        val profile = imported.profiles.singleOrNull() ?: unsupportedRouterAction()
        val protocol = selection.requireTransferProtocol(
            capability,
            profile.protocol,
            imported.rejected,
            profile.protocolOptions.size,
        )
        val core = protocol in capability.coreProtocols
        val configuration = if (core && export.trimStart().startsWith("{")) {
            profile.normalizedConfigJson.trim()
        } else {
            exportVpnProfile(profile).trim()
        }
        if (configuration.toByteArray(Charsets.UTF_8).size !in 1..262144) unsupportedRouterAction()
        if (!core && (!configuration.startsWith("hysteria2://") || configuration.any(Char::isISOControl))) unsupportedRouterAction()
        SelectedConfiguration(if (core) configuration else legacyHysteriaConfiguration(configuration), core)
    }

    private fun importTransferConfiguration(importer: VpnProfileImporter, export: String): ImportedVpnProfiles =
        try {
            importer.import(export)
        } catch (_: InsecureTlsConsentRequired) {
            throw RouterApiFailure(RouterApiError.INSECURE_TLS)
        } catch (_: ProfileImportFailure) { unsupportedRouterAction() }

    private suspend fun updateCountry(
        api: RouterPanelApi,
        session: RouterPanelSession,
        current: RouterControlSnapshot,
        code: String,
        direct: Boolean,
        localRules: Boolean? = true,
        allLan: Boolean = false
    ): RouterControlSnapshot {
        val payload = countryPayload(current, code, direct, localRules, allLan)
        if (payload["countries"] == current.countries && payload["settings"] == current.settings) return current
        return parseProvisionedRouterSnapshot(pairedRequest(api, session, RouterMobileAction.SETTINGS, payload))
    }

    private suspend fun readProfile(api: RouterPanelApi, session: RouterPanelSession, id: String): JsonObject =
        pairedRequest(
            api,
            session,
            RouterMobileAction.PROFILE_GET,
            buildJsonObject { put("id", id) }
        ).also { if (it.routerString("id") != id) invalidRouterResponse() }

    private suspend fun verifyProfile(
        api: RouterPanelApi,
        session: RouterPanelSession,
        id: String,
        configuration: String,
        admittedDigest: String?,
        core: Boolean,
        subscription: JsonObject?
    ) {
        val actual = readProfile(api, session, id)
        if (!configurationMatches(actual, configuration, admittedDigest, core) ||
            actual["subscription"].let { if (it == JsonNull) null else it } != subscription
        ) {
            unsupportedRouterAction()
        }
    }

    private suspend fun savePendingSync(pairing: RouterPairing, id: String?, digest: String?) {
        val store = pairingStore ?: unsupportedRouterAction()
        val saved = store.read() ?: conflictingRouterState()
        try {
            if (saved.id != pairing.id || saved.identity != pairing.identity) {
                conflictingRouterState()
            }
            val updated = saved.withPendingSync(id, digest)
            try { store.save(updated) } finally { updated.clear() }
        } finally { saved.clear() }
    }

    internal suspend fun pairedRequest(api: RouterPanelApi, session: RouterPanelSession, action: RouterMobileAction, payload: JsonObject): JsonObject {
        requirePaired(session)
        currentCoroutineContext().ensureActive()
        return mobileCall(api, action, JsonObject(payload + ("token" to JsonPrimitive(session.token())))).also {
            currentCoroutineContext().ensureActive()
        }
    }

    companion object {
        fun wifiAddress(manager: ConnectivityManager): (RouterTlsIdentity) -> String = { identity ->
            RouterWifiConnection.select(manager, identity.endpoint).also {
                it.requireCurrent()
            }.localAddress.hostAddress ?: invalidRouterResponse()
        }
    }
}

internal fun parseRouterPhoneStatus(
    value: JsonObject,
    expectedPairId: String,
    expectedAddress: String,
    nowElapsedMs: Long,
    requestDurationMs: Long = 0
): RouterPhoneStatus = parsePhoneStatus(
    value,
    expectedPairId,
    expectedAddress,
    nowElapsedMs,
    requestDurationMs
)

private fun JsonObject.protocolSet(field: String, allowed: Set<String>): Set<String> {
    val names = (this[field] as? JsonArray)?.map {
        (it as? JsonPrimitive)?.takeIf { item -> item.isString }?.contentOrNull ?: invalidRouterResponse()
    } ?: invalidRouterResponse()
    if (names.size > allowed.size || names.distinct().size != names.size || names.any {
            it !in allowed
        }
    ) {
        invalidRouterResponse()
    }
    return names.toSet()
}

private fun JsonObject.optionalFlag(name: String): Boolean = if (name in this) routerBoolean(name) else false

internal fun parseRouterPanelCapabilities(value: JsonObject): RouterPanelCapabilities {
    if (value.routerNumber("schema") != 1L) invalidRouterResponse()
    val core = value.protocolSet("coreProtocols", RouterInstallProtocol.entries.map { it.canonical }.toSet())
    val legacy = value.protocolSet("legacyProtocols", setOf("hysteria2"))
    val inbound = value.protocolSet("inboundProtocols", setOf("hysteria2"))
    val vpnServer = routerVpnServerCapability(value["vpnServer"])
    val canProvision = inbound.isNotEmpty()
    if (value.routerBoolean("phoneRemoteProvisioning") != canProvision) invalidRouterResponse()
    val serverReady = vpnServer?.let { it.first && it.second } ?: ("hysteria2" in legacy)
    if (canProvision && !serverReady) invalidRouterResponse()
    return RouterPanelCapabilities(
        core, legacy, inbound, value.routerBoolean("subscriptionSelection"),
        value.routerBoolean(
            "independentPhoneChoices"
        ),
        value.routerBoolean("phoneRegistration"), value.routerBoolean("homeProof"),
        value.optionalFlag("phoneHandoff"), value.optionalFlag("providerResolve"),
        value.optionalFlag("profileSourceImport"), value.optionalFlag("packageUpdates"),
        if ("coreCohortRelay" in value) {
            value.routerNumber(
                "coreCohortRelay"
            ).also { if (it !in 0..1) invalidRouterResponse() }.toInt()
        } else {
            0
        }
    )
}

private fun parsePhoneStatus(value: JsonObject, expectedPairId: String, address: String, now: Long, requestDurationMs: Long): RouterPhoneStatus {
    if (value.routerNumber("schema") != 1L || value.routerString("pairingId") != expectedPairId || value.routerString("address") != address) invalidRouterResponse()
    if (!expectedPairId.matches(PAIR_ID) || now < 0 || requestDurationMs < 0) invalidRouterResponse()
    val deviceId = value.checkedOptionalId("lanDeviceId", PROVISIONED_DEVICE_ID)
    val serverId = value.checkedOptionalId("serverId", PROVISIONED_SERVER_ID)
    val generation = value.checkedOptionalId("generation", Regex("[a-f0-9]{16}"))
    val age = value.optionalObservationTime("checkedAgeMs", missingAllowed = false)
    val routed = value.validatedPhoneRoute()
    val loss = value.optionalFlag("lossConfirmed")
    val uptime = value.optionalObservationTime("observedUptimeMs", missingAllowed = true)
    val proof = confirmedHomeProof(
        expectedPairId,
        deviceId,
        serverId,
        generation,
        routed && !loss,
        age,
        now,
        requestDurationMs
    )
    val off = if (loss && uptime != null && requestDurationMs <= 5000) {
        RouterHomeOffEvidence(
            expectedPairId,
            now,
            uptime
        )
    } else {
        null
    }
    val handoff = value["handoff"]?.takeUnless { it == JsonNull }?.let { parsePhoneHandoff(it, now, requestDurationMs) }
    return RouterPhoneStatus(expectedPairId, deviceId, address, proof, off, handoff, "handoff" in value, uptime, now, requestDurationMs)
}

private fun JsonObject.checkedOptionalId(name: String, pattern: Regex): String? =
    optionalString(name)?.also { if (!pattern.matches(it)) invalidRouterResponse() }

private fun JsonObject.optionalObservationTime(name: String, missingAllowed: Boolean): Long? {
    if (missingAllowed && name !in this || this[name] == JsonNull) return null
    return routerNumber(name).also { if (it < 0) invalidRouterResponse() }
}

private fun JsonObject.validatedPhoneRoute(): Boolean {
    val validated = routerBoolean("validated")
    val bound = routerBoolean("vpnBound")
    val routed = routerBoolean("routed")
    val failClosed = routerBoolean("failClosed")
    return validated && bound && routed && failClosed
}

private fun confirmedHomeProof(
    pairing: String,
    device: String?,
    server: String?,
    generation: String?,
    routed: Boolean,
    age: Long?,
    now: Long,
    requestDuration: Long,
): RouterHomeProof? {
    if (!routed || device == null || server == null) return null
    if (generation == null || age == null || requestDuration > 5000) return null
    if (age > 5000 - requestDuration || age + requestDuration > now) return null
    return RouterHomeProof(pairing, server, generation, now - age - requestDuration, true, true)
}

private fun parsePhoneHandoff(item: JsonElement, now: Long, duration: Long): RouterPhoneHandoffStatus {
    val entry = item as? JsonObject ?: invalidRouterResponse()
    val claim = entry.routerString("claimId")
    val remaining = entry.routerNumber("remainingMs")
    val revision = entry.routerNumber("policyRevision")
    if (!claim.matches(Regex("[a-f0-9]{32}")) || entry.routerString("mode") != "phone_vpn" || entry.routerString("phase") != "active") invalidRouterResponse()
    if (remaining !in 1..60000 || revision < 0 || now > Long.MAX_VALUE - remaining) invalidRouterResponse()
    return RouterPhoneHandoffStatus(claim, now + (remaining - duration).coerceAtLeast(0), revision)
}

internal fun parseProvisionedRouterSnapshot(value: JsonObject): RouterControlSnapshot {
    if (value.routerNumber("schema") != 1L) invalidRouterResponse()
    val revision = value.routerNumber("revision").also { if (it < 0) invalidRouterResponse() }
    val settings = value["settings"] as? JsonObject ?: invalidRouterResponse()
    settings.routerBoolean("localRules")
    if (settings.routerString("localScope") !in setOf("all", "selected")) invalidRouterResponse()
    val countries = value.array("countries", 249)
    val devices = value.array("devices", 512)
    val sites = value.array("sites", 2048)
    validateCountryRules(countries)
    validateRoutingRules(devices, PROVISIONED_DEVICE_ID, deviceRules = true)
    validateRoutingRules(sites, SITE_ID, deviceRules = false)
    val servers = value.recordsWithIds("servers", PROVISIONED_SERVER_ID)
    val clients = value.recordsWithIds("clients", PROVISIONED_CLIENT_ID)
    val runtime = value["runtime"] as? JsonObject ?: invalidRouterResponse()
    return RouterControlSnapshot(
        revision, settings, countries, devices, sites, servers, clients,
        runtime.optionalString("desiredServerId"), runtime.routerBoolean("connected"),
        value.optionalFlag("packageRemovalAvailable"),
        parseRouterPublicIpv4Evidence(value["network"]), parseRouterInstalledProtocols(value["installedProtocols"]),
        (runtime["since"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 },
        (runtime["activeServerId"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull,
    )
}

private fun validateCountryRules(countries: JsonArray) {
    val codes = countries.map { entry ->
        val code = if (entry is JsonPrimitive && entry.isString) entry.content else (entry as? JsonObject)?.routerString("code") ?: invalidRouterResponse()
        val route = if (entry is JsonObject) entry.routerString("route") else "direct"
        if (code !in COUNTRIES || route !in setOf("direct", "vpn")) invalidRouterResponse()
        code
    }
    if (codes.distinct().size != codes.size) invalidRouterResponse()
}

private fun validateRoutingRules(rows: JsonArray, idPattern: Regex, deviceRules: Boolean) {
    val ids = rows.map { entry ->
        val rule = entry as? JsonObject ?: invalidRouterResponse()
        if (deviceRules) rule.routerBoolean("bindMac")
        if (rule.routerString("route") !in setOf("direct", "vpn")) invalidRouterResponse()
        rule.routerString("id").also { if (!idPattern.matches(it)) invalidRouterResponse() }
    }
    if (ids.distinct().size != ids.size) invalidRouterResponse()
}

private fun JsonObject.recordsWithIds(name: String, idPattern: Regex): List<JsonObject> {
    val records = array(name, 256).map { it as? JsonObject ?: invalidRouterResponse() }
    val ids = records.map { it.routerString("id") }
    if (ids.distinct().size != ids.size || ids.any { !idPattern.matches(it) }) invalidRouterResponse()
    return records
}

internal fun JsonObject.routerString(field: String): String = (this[field] as? JsonPrimitive)?.takeIf {
    it.isString
}?.contentOrNull ?: invalidRouterResponse()
private fun JsonObject.optionalString(
    field: String
): String? = this[field].let {
    if (it == JsonNull) {
        null
    } else {
        (it as? JsonPrimitive)?.takeIf {
            it.isString
        }?.contentOrNull ?: invalidRouterResponse()
    }
}
internal fun JsonObject.routerNumber(
    field: String
): Long = (this[field] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: invalidRouterResponse()
internal fun JsonObject.routerBoolean(
    field: String
): Boolean = (this[field] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: invalidRouterResponse()
private fun JsonObject.array(
    field: String,
    limit: Int
): JsonArray = (this[field] as? JsonArray)?.also {
    if (it.size > limit) invalidRouterResponse()
} ?: invalidRouterResponse()
private fun requirePaired(
    session: RouterPanelSession
) {
    if (!session.token().matches(Regex("p1\\.[a-f0-9]{64}")) || session.changePinRequired) unsupportedRouterAction()
}
private fun routerTransferDisplayName(name: String): String {
    if (name.length !in 1..160 || name.any(Char::isISOControl)) unsupportedRouterAction()
    val trimmed = name.trim().takeIf(String::isNotEmpty) ?: unsupportedRouterAction()
    val points = Character.codePointCount(trimmed, 0, trimmed.length).coerceAtMost(13)
    return trimmed.substring(0, Character.offsetByCodePoints(trimmed, 0, points)).trimEnd()
}

private val PAIR_ID = Regex("pair-[a-f0-9]{32}")
internal val PROVISIONED_SERVER_ID = Regex("server-[a-f0-9]{12}")
internal val PROVISIONED_DEVICE_ID = Regex("device-[a-f0-9]{12}")
internal val PROVISIONED_CLIENT_ID = Regex("client-[a-f0-9]{12}")
private val SITE_ID = Regex("site-[a-f0-9]{12}")
private val COUNTRIES = Locale.getISOCountries().toSet()

private fun contentDigest(raw: String): String = MessageDigest.getInstance("SHA-256")
    .digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

private fun legacyHysteriaConfiguration(configuration: String): String {
    val value = configuration.trim()
    // The standalone parser limits the decoded URI fragment independently of the saved label.
    val fragment = if (value.startsWith("hysteria2://") || value.startsWith("hy2://")) {
        try { URI.create(value).fragment } catch (_: IllegalArgumentException) { unsupportedRouterAction() }
    } else {
        null
    }
    val admitted = if (fragment != null && fragment.toByteArray(Charsets.UTF_8).size > 64) {
        value.substringBefore('#')
    } else {
        value
    }
    if (admitted.toByteArray(Charsets.UTF_8).size !in 1..16384) unsupportedRouterAction()
    return admitted
}

private fun localRoutingSettings(current: RouterControlSnapshot, enabled: Boolean?, allLan: Boolean): JsonObject =
    if (enabled == null) {
        current.settings
    } else {
        JsonObject(
            current.settings +
                ("localRules" to JsonPrimitive(enabled)) + if (allLan) mapOf("localScope" to JsonPrimitive("all")) else emptyMap()
        )
    }

private fun countryPayload(current: RouterControlSnapshot, code: String, direct: Boolean, localRules: Boolean? = true, allLan: Boolean = false): JsonObject {
    val rule = buildJsonObject {
        put("code", code)
        put("route", if (direct) "direct" else "vpn")
    }
    val rest = current.countries.filter { value ->
        (value as? JsonObject)?.optionalString("code") != code &&
            (value as? JsonPrimitive)?.contentOrNull != code
    }
    val countries = JsonArray(rest + rule)
    val settings = localRoutingSettings(current, localRules, allLan)
    return buildJsonObject {
        put("revision", current.revision)
        put("settings", settings)
        put("countries", countries)
        put("devices", current.devices)
        put("sites", current.sites)
    }
}

private fun validateSettingsPayload(payload: JsonObject, session: RouterPanelSession) {
    val body = buildJsonObject {
        put("action", RouterMobileAction.SETTINGS.action)
        put(
            "payload",
            JsonObject(
                payload + ("token" to JsonPrimitive(session.token())) + ("revision" to JsonPrimitive(Long.MAX_VALUE))
            )
        )
    }.toString().toByteArray(Charsets.UTF_8)
    try {
        if (body.size > 300000) unsupportedRouterAction()
        requireBoundedRouterJson(body)
    } finally { body.fill(0) }
}

private fun subscriptionMetadata(selection: RouterProfileSelection): JsonObject {
    val original = requireNotNull(selection.sourceUrl)
    original.ensurePublicSubscriptionUrl(resolveHost = false)
    val source = original
    val optionId = selection.selectedOptionId ?: selection.phoneProfileId
    val fields = listOf(
        source to 4096,
        selection.selectedProtocol to 32,
        selection.selectedNodeName to 512,
        optionId to 128,
        selection.phoneProfileId to 128
    )
    if (fields.any { (value, limit) -> value.isBlank() || value.any(Char::isISOControl) || value.toByteArray(Charsets.UTF_8).size > limit }) unsupportedRouterAction()
    return buildJsonObject {
        put(
            "sourceUrl",
            source
        )
        put("selectedProtocol", selection.selectedProtocol)
        put("selectedNodeName", selection.selectedNodeName)
        put("selectedOptionId", optionId)
        put("phoneProfileId", selection.phoneProfileId)
    }
}

private fun profilePayload(
    snapshot: RouterControlSnapshot,
    configuration: String,
    id: String,
    name: String,
    core: Boolean,
    subscription: JsonObject?
): JsonObject = buildJsonObject {
    put("revision", snapshot.revision)
    put("config", configuration)
    put("id", id)
    put("name", name)
    if (core) put("engine", "core")
    if (subscription != null) put("subscription", subscription)
}

private fun configurationMatches(value: JsonObject, configuration: String, admittedDigest: String?, core: Boolean): Boolean {
    val engine = (value["engine"] as? JsonPrimitive)?.contentOrNull
    if (core != (engine == "core")) return false
    val digest = (value["configSha256"] as? JsonPrimitive)?.contentOrNull
    if (digest != null && !digest.matches(CONFIG_SHA256)) invalidRouterResponse()
    return admittedDigest != null && digest == admittedDigest || !core && value.routerString("config").trim() == configuration
}

private fun syncIdentity(configuration: String, subscription: JsonObject?, core: Boolean): String = MessageDigest.getInstance(
    "SHA-256"
)
    .digest(
        buildJsonObject {
            put(
                "config",
                configuration
            )
            put("subscription", subscription ?: JsonNull)
            put("core", core)
        }
            .toString().toByteArray(Charsets.UTF_8)
    ).joinToString("") { "%02x".format(it.toInt() and 255) }

private val CONFIG_SHA256 = Regex("[a-f0-9]{64}")

private fun String?.validConfigDigest(required: Boolean): Boolean =
    if (this == null) !required else matches(CONFIG_SHA256)

private data class SelectedConfiguration(val value: String, val core: Boolean)

private suspend fun RouterHttpProvisioner.findStoredSelection(
    api: RouterPanelApi,
    session: RouterPanelSession,
    snapshot: RouterControlSnapshot,
    endpoint: String,
    selected: SelectedConfiguration,
    subscription: JsonObject?,
    admittedDigest: String?,
): String? {
    var matchingId: String? = null
    for (server in snapshot.servers.filter { it.routerString("endpoint") == endpoint }) {
        val existing = pairedRequest(
            api,
            session,
            RouterMobileAction.PROFILE_GET,
            buildJsonObject { put("id", server.routerString("id")) }
        )
        if (existing.routerString("id") != server.routerString("id")) invalidRouterResponse()
        if (matchesStoredSelection(existing, selected, subscription, admittedDigest)) {
            if (matchingId != null) conflictingRouterState()
            matchingId = server.routerString("id")
        }
    }
    return matchingId
}

private fun matchesStoredSelection(
    existing: JsonObject,
    selected: SelectedConfiguration,
    subscription: JsonObject?,
    admittedDigest: String?,
): Boolean {
    val stored = existing.routerString("config")
    if (stored.length !in 1..262144) invalidRouterResponse()
    val digest = existing["configSha256"]?.let {
        (it as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: invalidRouterResponse()
    }
    if (digest != null && !digest.matches(CONFIG_SHA256)) invalidRouterResponse()
    val storedEngine = (existing["engine"] as? JsonPrimitive)?.contentOrNull
    if (selected.core != (storedEngine == "core")) return false
    val storedSubscription = existing["subscription"]?.let {
        if (it == JsonNull) null else it as? JsonObject ?: invalidRouterResponse()
    }
    if (storedSubscription != subscription) return false
    val matchesDigest = admittedDigest != null && digest == admittedDigest
    return matchesDigest || !selected.core && stored.trim() == selected.value
}

private suspend fun RouterHttpProvisioner.provisionPhone(
    api: RouterPanelApi,
    session: RouterPanelSession,
    pairing: RouterPairing,
    options: RouterWizardOptions,
    capability: RouterPanelCapabilities,
    minimumRevision: Long,
    resolveLocalAddress: (RouterTlsIdentity) -> String,
    io: CoroutineDispatcher,
): RouterWizardResult {
    val address = resolveLocalAddress(
        api.identity
    ).also { if (routerLanAddress(it) == null) invalidRouterResponse() }
    val provisioned = pairedRequest(
        api,
        session,
        RouterMobileAction.PHONE_PROVISION,
        buildJsonObject {
            put(
                "name",
                pairing.name.take(48)
            )
            put("address", address)
            put("createRemote", options.createRemoteProfile)
            if (capability.independentPhoneChoices) put("registerPhone", options.registerPhone)
        }
    )
    val supplied = readProvisionedPhone(provisioned, minimumRevision, options)
    val lanId = supplied.lanId
    val client = supplied.client
    val profile = supplied.profile
    if (profile != null) verifyProvisionedProfile(profile, io)
    val registered = phoneStatus(api, session, pairing.id)
    if (registered.lanDeviceId != lanId) invalidRouterResponse()
    val marker = profile?.let { routerProfileMarker(provisioned["appMetadata"], it, pairing.id) }
    if (marker != null && marker.clientId != client) invalidRouterResponse()
    return RouterWizardResult(pairing.id, profile, remoteReady = false, remoteProfileMarker = marker)
}

private suspend fun verifyProvisionedProfile(profile: String, io: CoroutineDispatcher) {
    if (profile.length !in 1..16384 || !profile.startsWith("hysteria2://") || profile.any(Char::isISOControl)) invalidRouterResponse()
    try {
        withContext(
            io
        ) {
            if (VpnProfileImporter().import(routerPinnedClientImportUri(profile)).profiles.singleOrNull()?.protocol != "HYSTERIA2") invalidRouterResponse()
        }
    } catch (_: InsecureTlsConsentRequired) {
        throw RouterApiFailure(RouterApiError.INSECURE_TLS)
    } catch (_: ProfileImportFailure) { invalidRouterResponse() }
}

private class ProvisionedPhone(val lanId: String?, val client: String?, val profile: String?)

private fun readProvisionedPhone(provisioned: JsonObject, minimumRevision: Long, options: RouterWizardOptions): ProvisionedPhone {
    val lanId = provisioned.optionalString("lanDeviceId")
    if (provisioned.routerNumber("revision") < minimumRevision) invalidRouterResponse()
    val validRegistration = if (options.registerPhone) lanId?.matches(PROVISIONED_DEVICE_ID) == true else lanId == null
    if (!validRegistration) invalidRouterResponse()
    val client = provisioned.optionalString("remoteClientId")
    val profile = provisioned.optionalString("profileUri")
    val ready = provisioned.routerBoolean("remoteReady")
    if (ready || (client != null) != options.createRemoteProfile || (profile != null) != options.createRemoteProfile) {
        invalidRouterResponse()
    }
    if (client != null && !client.matches(PROVISIONED_CLIENT_ID)) invalidRouterResponse()
    return ProvisionedPhone(lanId, client, profile)
}

private fun createdServerId(saved: RouterControlSnapshot, minimumRevision: Long, prior: Set<String>): String {
    val id = saved.servers.filter {
        it.routerString("id") !in prior
    }.singleOrNull()?.routerString("id") ?: invalidRouterResponse()
    if (saved.revision <= minimumRevision || !saved.servers.map {
            it.routerString("id")
        }.toSet().containsAll(prior)
    ) {
        invalidRouterResponse()
    }
    return id
}

private fun validateProvisioningOptions(options: RouterWizardOptions, country: String, selectedProfile: RouterProfileSelection?, pairingStore: RouterPairingStore?): Boolean {
    if (!options.valid) unsupportedRouterAction()
    val applyCountry = country in COUNTRIES
    if (!applyCountry && !(options.countryAuto && country.isEmpty())) unsupportedRouterAction()
    if (selectedProfile != null && pairingStore == null) unsupportedRouterAction()
    return applyCountry
}
