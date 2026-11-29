package com.foxhole.guard.router

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RouterControlCoordinatorTest {
    private val identity = RouterTlsIdentity(RouterEndpoint("192.168.1.1"), "a".repeat(64))
    private val pair = RouterPairing(identity, "pair-" + "b".repeat(32), ByteArray(32) { 7 }, "Phone", true)
    private class PairStore(pair: RouterPairing) : RouterPairingStore {
        private var current = pair.copy()
        override suspend fun read() = current.copy()
        override suspend fun save(pairing: RouterPairing) {
            current.clear()
            current = pairing.copy()
        }
        override suspend fun remove(expectedId: String) = error("unrelated")
    }
    private class Preferences(var value: RouterControlPreferences) : RouterControlPreferenceStore {
        override suspend fun read(pairingId: String) = value
        override suspend fun save(preferences: RouterControlPreferences) { value = preferences }
    }
    private class Fixture {
        var selected: String? = null
        var revision = 1
        var hold: String? = null
        var delayed: (() -> Unit)? = null
        var cancellations = 0
        val cancelled = CompletableDeferred<Unit>()
        var revoked = false
        var proofConnected = true
        var reportedConnected: Boolean? = null
        var reportedRevision: Int? = null
        var wanCountry: String? = null
        var homeServerEnabled: Boolean? = null
        var network: JsonObject? = null
        var installedProtocols: JsonObject? = null
        var clients = JsonArray(emptyList())
        var countries = JsonArray(emptyList())
        var devices = JsonArray(emptyList())
        var sites = JsonArray(emptyList())
        var gamesDirect: Boolean? = null
        var gamesReadbackOverride: Boolean? = null
        val settingsPayloads = mutableListOf<JsonObject>()
        val actions = mutableListOf<String>()
        fun state(readback: Boolean = false) = buildJsonObject {
            put("schema", 1)
            put("revision", revision)
            put(
                "settings",
                buildJsonObject {
                    put("localRules", true)
                    put("localScope", "all")
                    homeServerEnabled?.let { put("vpnServerEnabled", it) }
                    (gamesReadbackOverride.takeIf { readback } ?: gamesDirect)?.let { put("gamesDirect", it) }
                }
            )
            put("countries", countries)
            put("devices", devices)
            put("sites", sites)
            put("clients", clients)
            network?.let { put("network", it) }
            installedProtocols?.let { put("installedProtocols", it) }
            put(
                "servers",
                JsonArray(
                    listOf(
                        buildJsonObject {
                            put(
                                "id",
                                "server-000000000001"
                            )
                            put("name", "Home")
                            put("protocol", "hysteria2")
                            put("endpoint", "vpn.example.com:443")
                        }
                    )
                )
            )
            put(
                "runtime",
                buildJsonObject {
                    put(
                        "desiredServerId",
                        selected?.let(::JsonPrimitive) ?: JsonNull
                    )
                    put("connected", selected != null && proofConnected)
                }
            )
        }
        fun api(identity: RouterTlsIdentity): RouterPanelApi = RouterPanelApi(
            identity,
            Call.Factory { request ->
                val payload = kotlinx.serialization.json.Json.parseToJsonElement(
                    Buffer().also { requireNotNull(request.body).writeTo(it) }.readUtf8()
                ).jsonObject
                val action = payload["action"]!!.jsonPrimitive.content
                actions += action
                object : Call by OkHttpClient().newCall(request) {
                    override fun enqueue(responseCallback: Callback) {
                        val reply = {
                            val body = when (action) {
                                "phone.capabilities" -> UpdateDocuments.capabilities()
                                "pair.unlock" -> buildJsonObject {
                                    if (revoked) {
                                        put(
                                            "_foxhole_error",
                                            "unauthorized"
                                        )
                                    } else {
                                        put("token", "p1." + "c".repeat(64))
                                    }
                                }
                                "server.start" -> {
                                    selected = payload["payload"]!!.jsonObject["id"]!!.jsonPrimitive.content
                                    revision++
                                    state()
                                }
                                "server.stop" -> {
                                    selected = null
                                    revision++
                                    state()
                                }
                                "state" -> state(readback = true).let { original ->
                                    val runtime = original.getValue("runtime").jsonObject
                                    JsonObject(
                                        original + (
                                            "runtime" to JsonObject(
                                                runtime + (
                                                    "connected" to
                                                        (reportedConnected?.let(::JsonPrimitive) ?: runtime.getValue("connected"))
                                                    )
                                            )
                                            ) +
                                            ("revision" to (reportedRevision?.let(::JsonPrimitive) ?: original.getValue("revision")))
                                    )
                                }
                                "telemetry" -> buildJsonObject {
                                    put(
                                        "sample",
                                        buildJsonObject {
                                            put(
                                                "wan",
                                                buildJsonObject {
                                                    put(
                                                        "country",
                                                        wanCountry?.let(::JsonPrimitive) ?: JsonNull
                                                    )
                                                }
                                            )
                                            put("vpn", buildJsonObject { put("country", "US") })
                                        }
                                    )
                                }
                                "settings" -> {
                                    val config = payload.getValue("payload").jsonObject
                                    settingsPayloads += config
                                    countries = config.getValue("countries") as JsonArray
                                    config.getValue("settings").jsonObject["gamesDirect"]?.let {
                                        gamesDirect = it == JsonPrimitive(true)
                                    }
                                    revision++
                                    state()
                                }
                                else -> error("unexpected action $action")
                            }
                            responseCallback.onResponse(
                                this,
                                Response.Builder().request(
                                    request
                                ).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                                    .body(body.toString().toResponseBody("application/json".toMediaType())).build()
                            )
                        }
                        if (hold == action) delayed = reply else reply()
                    }
                    override fun cancel() {
                        cancellations++
                        cancelled.complete(Unit)
                    }
                }
            }
        )
    }
    private fun transport(fixture: Fixture) = object : RouterWizardTransport {
        override fun gateway() = "192.168.1.1"
        override suspend fun inspectIdentity(endpoint: RouterEndpoint): RouterTlsIdentity = identity
        override fun api(identity: RouterTlsIdentity) = fixture.api(identity)
    }

    @Test fun removingAnOfflineSavedRouterKeepsTheCurrentConnectionAndCredentials() = runTest {
        val fixture = Fixture()
        val store = MemoryRouterPairingStore()
        val other = RouterPairing(
            RouterTlsIdentity(RouterEndpoint("192.168.2.1"), "e".repeat(64)),
            "pair-" + "d".repeat(32),
            ByteArray(32) { 9 },
            "Other phone",
            true
        )
        var homeChanges = 0
        store.save(pair)
        store.save(other)
        store.selectSaved(pair.id)
        store.save(RouterControlPreferences(pair.id, enabled = true, countryCode = "NL", publicIpConfirmed = true))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            store,
            store,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            applyHomeAutomation = { homeChanges++ },
            copyProfile = {}
        )
        try {
            coordinator.preparePairedOpen()
            coordinator.open()
            assertEquals(RouterControlStage.CONNECTED, coordinator.state.value.stage)
            val snapshot = coordinator.state.value.snapshot
            fixture.actions.clear()
            val changesBefore = homeChanges
            coordinator.unpair(other.id)
            assertEquals(listOf(pair.id), store.listSaved().routers.map { it.id })
            assertEquals(pair.id, store.listSaved().selectedId)
            assertEquals(snapshot, coordinator.state.value.snapshot)
            assertEquals(RouterControlStage.CONNECTED, coordinator.state.value.stage)
            assertEquals(changesBefore, homeChanges)
            assertTrue(fixture.actions.isEmpty())
            val retained = requireNotNull(store.readById(pair.id))
            try {
                org.junit.Assert.assertArrayEquals(
                    pair.credential,
                    retained.credential
                )
            } finally { retained.clear() }
        } finally {
            coordinator.close()
            store.close()
            other.clear()
        }
    }

    @Test fun pairedOpenReadsCurrentSnapshotWithoutEnablingManagementOrWritingSettings() = runTest {
        val fixture = Fixture().also { it.selected = "server-000000000001" }
        val original = RouterControlPreferences(pair.id, enabled = false, countryCode = "DE", countryAuto = false)
        val preferences = Preferences(original)
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.loadPairingState()
        coordinator.preparePairedOpen()
        coordinator.open()
        assertEquals(RouterControlStage.DISABLED, coordinator.state.value.stage)
        assertEquals("server-000000000001", coordinator.state.value.snapshot?.desiredServerId)
        assertEquals(original, preferences.value)
        assertEquals(1, fixture.revision)
        assertFalse(fixture.actions.any { it in setOf("settings", "phone.provision", "server.start", "server.stop") })
        coordinator.close()
    }

    @Test fun closingTheRuntimeDoesNotPoisonTheNextOpenOrErasePairing() = runTest {
        val fixture = Fixture()
        val store = PairStore(pair)
        val preferences = Preferences(RouterControlPreferences(pair.id, true, "NL"))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            store,
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        assertEquals(RouterControlStage.CONNECTED, coordinator.state.value.stage)
        coordinator.close()
        coordinator.loadPairingState()
        coordinator.open()
        assertEquals(RouterControlStage.CONNECTED, coordinator.state.value.stage)
        assertTrue(preferences.value.enabled)
        val retained = store.read()
        try {
            assertEquals(pair.id, retained.id)
            org.junit.Assert.assertArrayEquals(pair.credential, retained.credential)
        } finally {
            retained.clear()
            coordinator.close()
        }
    }

    @Test fun storedKeyReopensWithoutAPinAndControlOffDoesNotConnect() = runTest {
        val fixture = Fixture()
        val preferences = Preferences(RouterControlPreferences(pair.id, countryCode = "NL"))
        val provisioner =
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler))
        val coordinator =
            RouterControlCoordinator(transport(fixture), PairStore(pair), preferences, provisioner, copyProfile = {})
        coordinator.open()
        assertEquals(RouterControlStage.DISABLED, coordinator.state.value.stage)
        assertTrue(fixture.actions.isEmpty())
        coordinator.setEnabled(true)
        assertEquals(RouterControlStage.CONNECTED, coordinator.state.value.stage)
        assertEquals(listOf("pair.unlock", "state", "phone.capabilities", "telemetry"), fixture.actions)
        assertTrue(preferences.value.enabled)
    }

    @Test fun rejectedPairingCannotEnableManagementFromSettings() = runTest {
        val fixture = Fixture().apply { revoked = true }
        val preferences = Preferences(RouterControlPreferences(pair.id))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.loadPairingState()
        assertTrue(coordinator.state.value.canToggleManagement)
        coordinator.setEnabled(true)
        assertFalse(preferences.value.enabled)
        assertFalse(coordinator.state.value.managementEnabled)
        assertFalse(coordinator.state.value.canToggleManagement)
        assertEquals(RouterControlStage.PAIRING_REQUIRED, coordinator.state.value.stage)
        assertEquals(listOf("pair.unlock"), fixture.actions)
        coordinator.close()
    }

    @Test fun autoCountryUsesRouterWanAndPreservesExplicitManualSelection() = runTest {
        val fixture = Fixture().also { it.wanCountry = "DE" }
        val preferences = Preferences(RouterControlPreferences(pair.id, true, "NL"))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        assertEquals(RouterControlStage.CONNECTED, coordinator.state.value.stage)
        assertEquals("DE", preferences.value.countryCode)
        assertEquals("DE", coordinator.state.value.routerCountryCode)
        assertEquals(false, coordinator.state.value.countryDirectEffective)
        coordinator.routing.setCountry("GB", true)
        assertFalse(preferences.value.countryAuto)
        fixture.wanCountry = "NL"
        coordinator.refresh()
        assertEquals("GB", preferences.value.countryCode)
        assertEquals("NL", coordinator.state.value.routerCountryCode)
        coordinator.routing.setCountryAuto(true)
        assertTrue(preferences.value.countryAuto)
        assertEquals("NL", preferences.value.countryCode)
    }

    @Test fun enablingControlPreservesTheFreshlyObservedAutomaticCountryWithoutWritingRules() = runTest {
        val fixture = Fixture().also { it.wanCountry = "NL" }
        val preferences = Preferences(RouterControlPreferences(pair.id, countryCode = "DE"))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        coordinator.setEnabled(true)
        assertEquals(null, coordinator.state.value.error)
        assertEquals("NL", preferences.value.countryCode)
        assertEquals("NL", coordinator.state.value.preferences?.countryCode)
        assertEquals(false, coordinator.state.value.countryDirectEffective)
        coordinator.setEnabled(false)
        fixture.wanCountry = "GB"
        coordinator.setEnabled(true)
        assertEquals("GB", preferences.value.countryCode)
        assertEquals("GB", coordinator.state.value.preferences?.countryCode)
        assertTrue(preferences.value.countryAuto)
        coordinator.close()
    }

    @Test fun unknownWanCanDisableTheOnlyExplicitDirectCountryWithoutGuessingLocation() = runTest {
        val fixture = Fixture()
        fixture.countries = JsonArray(
            listOf(
                buildJsonObject {
                    put("code", "RU")
                    put("route", "direct")
                }
            )
        )
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = true))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        assertEquals(null, coordinator.state.value.routerCountryCode)
        coordinator.routing.setCountryDirect(false)
        assertEquals(null, coordinator.state.value.error)
        assertEquals("vpn", fixture.countries.single().jsonObject["route"]?.jsonPrimitive?.content)
        assertEquals("RU", fixture.countries.single().jsonObject["code"]?.jsonPrimitive?.content)
        assertEquals(JsonPrimitive(true), coordinator.state.value.snapshot?.settings?.get("localRules"))
        assertEquals(null, coordinator.state.value.routerCountryCode)
        assertFalse(preferences.value.countrySitesDirect)
        coordinator.close()
    }

    @Test fun knownWanNeverReenablesAnExternallyDisabledCountryRuleOnOpenOrRefresh() = runTest {
        val fixture = Fixture().also { it.wanCountry = "RU" }
        fixture.countries = JsonArray(
            listOf(
                buildJsonObject {
                    put("code", "RU")
                    put("route", "vpn")
                }
            )
        )
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = true, countrySitesDirect = true))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        coordinator.refresh()
        assertFalse(fixture.actions.contains("settings"))
        assertEquals("vpn", fixture.countries.single().jsonObject["route"]?.jsonPrimitive?.content)
        assertEquals(false, coordinator.state.value.countryDirectEffective)
        coordinator.routing.setCountry("DE", false)
        coordinator.routing.setCountryAuto(true)
        assertFalse(fixture.actions.contains("settings"))
        assertEquals("vpn", fixture.countries.single().jsonObject["route"]?.jsonPrimitive?.content)
        coordinator.close()
    }

    @Test fun onlyAnInteractivePinnedLanOpenCanEnableTheHiddenLocalManagementPreference() = runTest {
        val fixture = Fixture()
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = false))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        assertFalse(preferences.value.enabled)
        coordinator.openUserManagement { false }
        assertFalse(preferences.value.enabled)
        coordinator.openUserManagement { true }
        assertEquals(RouterControlStage.CONNECTED, coordinator.state.value.stage)
        assertTrue(preferences.value.enabled)
        assertFalse(fixture.actions.contains("settings"))
        coordinator.close()
    }

    @Test fun leavingInteractiveManagementBeforeAuthenticatedSnapshotDoesNotSaveConsent() = runTest {
        val fixture = Fixture().apply { hold = "state" }
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = false))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        var visible = true
        val open = launch { coordinator.openUserManagement { visible } }
        runCurrent()
        assertFalse(preferences.value.enabled)
        visible = false
        fixture.hold = null
        requireNotNull(fixture.delayed).invoke()
        open.join()
        assertFalse(preferences.value.enabled)
        assertEquals(RouterControlStage.DISABLED, coordinator.state.value.stage)
        assertFalse(coordinator.state.value.controlsAvailable)
        coordinator.close()
    }

    @Test fun smartOnRequiresVisibleUserActionAndAcknowledgedServerWithExplicitConsents() = runTest {
        val fixture = Fixture().also { it.homeServerEnabled = true }
        val preferences =
            Preferences(
                RouterControlPreferences(
                    pair.id,
                    enabled = true,
                    publicIpConfirmed = true,
                    homeVpnManagementEnabled = true
                )
            )
        var callbacks = 0
        var active = false
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {},
            smartHomeAvailable = true,
            applySmartHome = {
                callbacks++
                active = it
            },
            smartHomeActive = { active }
        )
        coordinator.open()
        coordinator.home.setSmartHome(true) { false }
        assertEquals(0, callbacks)
        assertFalse(preferences.value.homeAutodetection)
        coordinator.home.setSmartHome(true) { true }
        assertEquals(
            1,
            callbacks
        )
        assertTrue(preferences.value.homeAutodetection)
        assertTrue(coordinator.state.value.homeAutomationEffective)
        coordinator.home.setSmartHome(false)
        assertEquals(
            2,
            callbacks
        )
        assertFalse(
            preferences.value.homeAutodetection
        )
        assertFalse(coordinator.state.value.homeAutomationEffective)
        coordinator.close()
    }

    @Test fun unknownHomeServerOrMissingMobileConsentCannotStartSmartForegroundWork() = runTest {
        val fixture = Fixture()
        val preferences =
            Preferences(
                RouterControlPreferences(
                    pair.id,
                    enabled = true,
                    publicIpConfirmed = true,
                    homeVpnManagementEnabled = true
                )
            )
        var starts = 0
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {},
            smartHomeAvailable = true,
            applySmartHome = { if (it) starts++ }
        )
        coordinator.open()
        coordinator.home.setSmartHome(true) { true }
        assertEquals(0, starts)
        assertFalse(preferences.value.homeAutodetection)
        coordinator.close()
    }

    @Test fun revokedPairingCannotEnableHiddenManagementThroughInteractiveOpen() = runTest {
        val fixture = Fixture().also { it.revoked = true }
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = false))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.openUserManagement { true }
        assertFalse(preferences.value.enabled)
        assertFalse(coordinator.state.value.controlsAvailable)
        coordinator.close()
    }

    @Test fun unknownWanDoesNotRewriteExistingRulesOrClaimVpnServerCountry() = runTest {
        val fixture = Fixture()
        fixture.countries = JsonArray(
            listOf(
                buildJsonObject {
                    put("code", "NL")
                    put("route", "direct")
                }
            )
        )
        val preferences = Preferences(RouterControlPreferences(pair.id, true, "NL"))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        assertEquals("NL", preferences.value.countryCode)
        assertEquals(null, coordinator.state.value.routerCountryCode)
        assertEquals(null, coordinator.state.value.countryDirectEffective)
        assertFalse(fixture.actions.contains("settings"))
        assertEquals(1, fixture.revision)
    }

    @Test fun offlineWifiCannotFallBackOrInventAConnectedState() = runTest {
        var attempts = 0
        val transport = object : RouterWizardTransport {
            override fun gateway() = "192.168.1.1"
            override suspend fun inspectIdentity(endpoint: RouterEndpoint): RouterTlsIdentity = identity
            override fun api(identity: RouterTlsIdentity): RouterPanelApi {
                attempts++
                throw RouterWifiRequired()
            }
        }
        val coordinator =
            RouterControlCoordinator(
                transport,
                PairStore(pair),
                Preferences(RouterControlPreferences(pair.id, true, "NL")),
                RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
                copyProfile = {}
            )
        coordinator.open()
        assertEquals(1, attempts)
        assertEquals(RouterControlStage.OFFLINE, coordinator.state.value.stage)
        assertEquals(RouterWizardError.WIFI, coordinator.state.value.error)
        assertFalse(coordinator.state.value.controlsAvailable)
    }

    @Test fun vpnActionBecomesCurrentOnlyAfterTheActualAcknowledgment() = runTest {
        val fixture = Fixture()
        val coordinator =
            RouterControlCoordinator(
                transport(fixture),
                PairStore(pair),
                Preferences(RouterControlPreferences(pair.id, true, "NL")),
                RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
                copyProfile = {}
            )
        coordinator.open()
        coordinator.tunnel.selectServer("server-000000000001")
        fixture.hold = "server.start"
        val job = launch { coordinator.tunnel.setVpn(true) }
        runCurrent()
        assertEquals(null, coordinator.state.value.snapshot?.desiredServerId)
        fixture.delayed!!.invoke()
        runCurrent()
        assertTrue(job.isCompleted)
        assertEquals("server-000000000001", coordinator.state.value.snapshot?.desiredServerId)
    }

    @Test fun closingCancelsAnExactRequestAndItsLateReplyCannotOverwriteReopen() = runTest {
        val fixture = Fixture()
        val coordinator =
            RouterControlCoordinator(
                transport(fixture),
                PairStore(pair),
                Preferences(RouterControlPreferences(pair.id, true, "NL")),
                RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
                copyProfile = {}
            )
        fixture.hold = "pair.unlock"
        val first = launch { coordinator.open() }
        runCurrent()
        val oldReply = fixture.delayed!!
        coordinator.close()
        fixture.cancelled.await()
        runCurrent()
        assertTrue(first.isCompleted)
        assertFalse(first.isCancelled)
        assertTrue(fixture.cancellations > 0)
        fixture.hold = null
        coordinator.open()
        val current = coordinator.state.value
        oldReply()
        runCurrent()
        assertEquals(current, coordinator.state.value)
    }

    @Test fun disablingManagementDoesNotStopRouterVpnOrEnableUnprovenAutomation() = runTest {
        val fixture = Fixture().apply { selected = "server-000000000001" }
        val preferences = Preferences(RouterControlPreferences(pair.id, true, "NL"))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        coordinator.home.setHomeAutodetection(true)
        assertEquals(RouterWizardError.UNSUPPORTED, coordinator.state.value.error)
        assertFalse(preferences.value.homeAutodetection)
        coordinator.setEnabled(false)
        assertFalse(preferences.value.enabled)
        assertEquals("server-000000000001", fixture.selected)
        assertFalse(fixture.actions.contains("server.stop"))
    }

    @Test fun startWaitsForFreshRuntimeProofAndCoalescesDuplicateRequests() = runTest {
        val fixture = Fixture().apply { proofConnected = false }
        val control =
            RouterControlCoordinator(
                transport(fixture),
                PairStore(pair),
                Preferences(RouterControlPreferences(pair.id, true, "NL")),
                RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
                copyProfile = {}
            )
        try {
            control.open()
            val start = launch { control.tunnel.setVpn(true) }
            runCurrent()
            assertTrue(control.state.value.vpnChange != null)
            assertNull(routerStatusPresentation(control.state.value).connected)
            control.tunnel.setVpn(true)
            fixture.proofConnected = true
            testScheduler.advanceTimeBy(1000)
            runCurrent()
            start.join()
            assertNull(control.state.value.vpnChange)
            assertEquals(true, routerStatusPresentation(control.state.value).connected)
            assertEquals(1, fixture.actions.count { it == "server.start" })
        } finally { control.close() }
    }

    @Test fun stopRemainsAvailableDuringStartAndRejectsContradictoryOrStaleReadback() = runTest {
        val fixture = Fixture().apply { proofConnected = false }
        val control =
            RouterControlCoordinator(
                transport(fixture),
                PairStore(pair),
                Preferences(RouterControlPreferences(pair.id, true, "NL")),
                RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
                copyProfile = {}
            )
        try {
            control.open()
            val start = launch { control.tunnel.setVpn(true) }
            runCurrent()
            assertTrue(control.state.value.canStopVpn)
            fixture.reportedConnected = true
            val stop = launch { control.tunnel.setVpn(false) }
            runCurrent()
            assertTrue(control.state.value.routerVpnStopPending)
            assertNull(routerStatusPresentation(control.state.value).connected)
            control.tunnel.setVpn(false)
            fixture.reportedConnected = false
            fixture.reportedRevision = 0
            testScheduler.advanceTimeBy(1000)
            runCurrent()
            assertTrue(control.state.value.routerVpnStopPending)
            fixture.reportedRevision = null
            testScheduler.advanceTimeBy(1000)
            runCurrent()
            start.join()
            stop.join()
            assertEquals(false, routerStatusPresentation(control.state.value).connected)
            assertNull(control.state.value.vpnChange)
            assertEquals(1, fixture.actions.count { it == "server.stop" })
        } finally { control.close() }
    }

    @Test fun confirmationTimeoutBecomesUnknownAndCanRecoverFromOneRead() = runTest {
        val fixture = Fixture().apply { proofConnected = false }
        val control =
            RouterControlCoordinator(
                transport(fixture),
                PairStore(pair),
                Preferences(RouterControlPreferences(pair.id, true, "NL")),
                RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
                copyProfile = {}
            )
        try {
            control.open()
            control.tunnel.setVpn(true)
            assertTrue(control.state.value.vpnStatusUnknown)
            assertNull(control.state.value.vpnChange)
            assertNull(routerStatusPresentation(control.state.value).connected)
            assertEquals(RouterWizardError.UNAVAILABLE, control.state.value.error)
            fixture.proofConnected = true
            fixture.actions.clear()
            control.tunnel.refreshRuntimeStatus()
            assertEquals(listOf("state"), fixture.actions)
            assertEquals(true, routerStatusPresentation(control.state.value).connected)
            assertNull(control.state.value.error)
        } finally { control.close() }
    }

    @Test fun aRequestedButNotYetValidatedProfileDoesNotCauseDuplicateStarts() = runTest {
        val fixture = Fixture().apply { proofConnected = false }
        val coordinator =
            RouterControlCoordinator(
                transport(fixture),
                PairStore(pair),
                Preferences(RouterControlPreferences(pair.id, true, "NL")),
                RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
                copyProfile = {}
            )
        coordinator.open()
        coordinator.tunnel.setVpn(true)
        coordinator.tunnel.setVpn(true)
        assertEquals("server-000000000001", coordinator.state.value.snapshot?.desiredServerId)
        assertFalse(requireNotNull(coordinator.state.value.snapshot).connected)
        assertEquals(1, fixture.actions.count { it == "server.start" })
    }

    @Test fun aRevokedKeyRequiresPairingWithoutInventingAPinEntryOrErasingData() = runTest {
        val fixture = Fixture().apply { revoked = true }
        val store = PairStore(pair)
        val coordinator =
            RouterControlCoordinator(
                transport(fixture),
                store,
                Preferences(RouterControlPreferences(pair.id, true, "NL")),
                RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
                copyProfile = {}
            )
        coordinator.open()
        assertEquals(RouterControlStage.PAIRING_REQUIRED, coordinator.state.value.stage)
        assertFalse(coordinator.state.value.controlsAvailable)
        assertEquals(pair.id, store.read().id)
        assertFalse(fixture.actions.contains("unlock"))
    }

    @Test fun closingTheSheetAfterAdmittedHomeEnableKeepsTheAuthoritativeFlag() = runTest {
        val fixture = Fixture()
        val preferences = Preferences(RouterControlPreferences(pair.id, true, "NL"))
        var homeActive = false
        lateinit var coordinator: RouterControlCoordinator
        coordinator = RouterControlCoordinator(
            transport(fixture), PairStore(pair), preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            homeAutomationAvailable = true, applyHomeAutomation = { enabled ->
                preferences.save(preferences.value.copy(homeAutodetection = enabled))
                homeActive = enabled
                coordinator.close()
            }, homeAutomationActive = { homeActive }, copyProfile = {}
        )
        coordinator.open()
        val enable = launch { coordinator.home.setHomeAutodetection(true) }
        runCurrent()
        assertTrue(enable.isCompleted)
        assertTrue(homeActive)
        assertTrue(preferences.value.homeAutodetection)
        coordinator.open()
        assertTrue(coordinator.state.value.homeAutomationEffective)
        assertTrue(requireNotNull(coordinator.state.value.preferences).homeAutodetection)
        coordinator.close()
    }

    @Test fun backgroundHomeOffUpdatesTheVisibleSwitchWithoutDisturbingABusyVpnAction() = runTest {
        val fixture = Fixture()
        val preferences = Preferences(RouterControlPreferences(pair.id, true, "NL", homeAutodetection = true))
        var active = true
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            homeAutomationAvailable = true,
            applyHomeAutomation = {},
            homeAutomationActive = { active },
            copyProfile = {}
        )
        coordinator.open()
        assertTrue(coordinator.state.value.homeAutomationEffective)
        fixture.hold = "server.start"
        val start = launch { coordinator.tunnel.setVpn(true) }
        runCurrent()
        val before = coordinator.state.value
        active = false
        coordinator.home.homeMonitoringChanged(false)
        assertFalse(coordinator.state.value.homeAutomationEffective)
        assertTrue(coordinator.state.value.busy)
        assertEquals(before.snapshot, coordinator.state.value.snapshot)
        assertEquals(before.selectedServerId, coordinator.state.value.selectedServerId)
        fixture.delayed!!.invoke()
        runCurrent()
        assertTrue(start.isCompleted)
        assertFalse(coordinator.state.value.busy)
        assertFalse(coordinator.state.value.homeAutomationEffective)
        assertEquals("server-000000000001", coordinator.state.value.snapshot?.desiredServerId)
        coordinator.close()
    }

    @Test fun reopeningAPersistedHomePreferenceNeverAdmitsAnInactiveMonitor() = runTest {
        val fixture = Fixture()
        val preferences = Preferences(RouterControlPreferences(pair.id, true, "NL", homeAutodetection = true))
        var admissions = 0
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            homeAutomationAvailable = true,
            applyHomeAutomation = { admissions++ },
            homeAutomationActive = { false },
            copyProfile = {}
        )
        coordinator.open()
        coordinator.close()
        coordinator.open()
        assertEquals(0, admissions)
        assertFalse(coordinator.state.value.homeAutomationEffective)
        assertTrue(preferences.value.homeAutodetection)
        coordinator.close()
    }

    @Test fun authenticatedPairOpenPreservesPublicOptOutAndLoadsExistingClientsWithoutRouterMutations() = runTest {
        val fixture = Fixture().also {
            it.network = buildJsonObject {
                put("schema", 1)
                put("source", "default-uplink")
                put("publicIpv4Available", true)
            }
            it.clients = JsonArray(
                listOf(
                    buildJsonObject {
                        put("id", "client-000000000001")
                        put("name", "Existing")
                        put("provisioned", true)
                    }
                )
            )
        }
        val original = RouterControlPreferences(
            pair.id,
            countryCode = "DE",
            countryAuto = false
        ).afterSuccessfulPairing()
        val preferences = Preferences(original)
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.preparePairedOpen()
        coordinator.open()
        assertEquals(RouterControlStage.CONNECTED, coordinator.state.value.stage)
        assertEquals(true, coordinator.state.value.snapshot?.publicIpv4Available)
        assertEquals(1, coordinator.state.value.snapshot?.clients?.size)
        assertTrue(coordinator.state.value.remoteClientHubAvailable)
        assertTrue(preferences.value.enabled)
        assertFalse(preferences.value.homeVpnManagementEnabled)
        assertFalse(preferences.value.publicIpConfirmed)
        assertFalse(preferences.value.homeVpnDefaultPending)
        assertEquals("DE", preferences.value.countryCode)
        assertFalse(preferences.value.countryAuto)
        assertFalse(
            fixture.actions.any { it in setOf("settings", "phone.provision", "client.save", "server.start", "server.stop") }
        )
        coordinator.close()
    }

    @Test fun explicitRemoteOptOutClearsPendingDefaultsWithoutAnyNetworkCall() = runTest {
        val fixture = Fixture()
        val preferences = Preferences(RouterControlPreferences(pair.id).afterSuccessfulPairing())
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.loadPairingState()
        coordinator.home.setPublicIpConfirmed(false)
        assertFalse(preferences.value.homeVpnDefaultPending)
        preferences.value = preferences.value.afterSuccessfulPairing()
        coordinator.loadPairingState()
        coordinator.home.setHomeVpnManagement(false)
        assertFalse(preferences.value.homeVpnDefaultPending)
        assertFalse(preferences.value.homeVpnManagementEnabled)
        assertTrue(fixture.actions.isEmpty())
        coordinator.close()
    }

    @Test fun hideOfflineDevicesDefaultsOnAndExplicitChoiceIsLocalOnly() = runTest {
        val fixture = Fixture()
        val preferences = Preferences(RouterControlPreferences(pair.id))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.loadPairingState()
        assertTrue(preferences.value.hideOfflineDevices)
        coordinator.home.setHideOfflineDevices(false)
        assertFalse(preferences.value.hideOfflineDevices)
        coordinator.home.setHideOfflineDevices(true)
        assertTrue(preferences.value.hideOfflineDevices)
        assertTrue(fixture.actions.isEmpty())
        coordinator.close()
    }

    @Test fun installedProtocolFactsComeFromTheAuthenticatedSnapshotWithoutNewRpcOrVpnStart() = runTest {
        val fixture = Fixture().also {
            it.installedProtocols = buildJsonObject {
                put("schema", 1)
                put("protocols", JsonArray(listOf(JsonPrimitive("hysteria2"))))
            }
        }
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = true, countryAuto = false))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.preparePairedOpen()
        coordinator.open()
        assertEquals(setOf(RouterInstallProtocol.HYSTERIA2), coordinator.state.value.snapshot?.installedProtocols)
        assertEquals(
            listOf(RouterInstallProtocol.HYSTERIA2),
            routerInstalledProtocols(coordinator.state.value.snapshot?.installedProtocols, null)
        )
        assertFalse(
            fixture.actions.any {
                it in setOf("settings", "phone.provision", "client.save", "server.start", "server.stop", "engines.status")
            }
        )
        coordinator.close()
    }

    @Test fun liveStatusRefreshObservesEstablishedTunnelWithoutRestartOrReopen() = runTest {
        val fixture = Fixture().apply { proofConnected = false }
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            Preferences(RouterControlPreferences(pair.id, true, "NL")),
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        try {
            coordinator.open()
            coordinator.tunnel.setVpn(true)
            assertFalse(requireNotNull(coordinator.state.value.snapshot).connected)
            fixture.actions.clear()
            fixture.proofConnected = true
            coordinator.tunnel.refreshRuntimeStatus()
            assertTrue(requireNotNull(coordinator.state.value.snapshot).connected)
            assertFalse(coordinator.state.value.busy)
            assertEquals(listOf("state"), fixture.actions)
        } finally { coordinator.close() }
    }

    @Test fun anOlderStatusReplyCannotReplaceCurrentRouterRevision() = runTest {
        val fixture = Fixture()
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            Preferences(RouterControlPreferences(pair.id, true, "NL")),
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        try {
            coordinator.open()
            coordinator.tunnel.setVpn(true)
            val before = coordinator.state.value.snapshot
            fixture.revision = 0
            fixture.proofConnected = false
            coordinator.tunnel.refreshRuntimeStatus()
            assertEquals(before, coordinator.state.value.snapshot)
        } finally { coordinator.close() }
    }

    @Test fun countryExceptionDoesNotMutateUntilConfirmedAndCancelledConsentCannotReplay() = runTest {
        val fixture = Fixture()
        fixture.countries = JsonArray(
            listOf(
                buildJsonObject {
                    put("code", "RU")
                    put("route", "direct")
                }
            )
        )
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = true))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        val count = fixture.actions.size
        val cancelled = requireNotNull(coordinator.routing.requestCountryDirectChange(false))
        assertEquals(count, fixture.actions.size)
        assertEquals("direct", fixture.countries.single().jsonObject["route"]?.jsonPrimitive?.content)
        coordinator.routing.cancelCountryDirectChange(cancelled)
        coordinator.routing.confirmCountryDirectChange(cancelled)
        assertEquals(count, fixture.actions.size)
        val approved = requireNotNull(coordinator.routing.requestCountryDirectChange(false))
        coordinator.routing.confirmCountryDirectChange(approved)
        assertEquals("vpn", fixture.countries.single().jsonObject["route"]?.jsonPrimitive?.content)
        val after = fixture.actions.size
        coordinator.routing.confirmCountryDirectChange(approved)
        assertEquals(after, fixture.actions.size)
        coordinator.close()
    }

    @Test fun changedNativeRevisionInvalidatesCountryConsentBeforeAnyMutation() = runTest {
        val fixture = Fixture()
        fixture.countries = JsonArray(
            listOf(
                buildJsonObject {
                    put("code", "RU")
                    put("route", "direct")
                }
            )
        )
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = true))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        val approved = requireNotNull(coordinator.routing.requestCountryDirectChange(false))
        fixture.revision++
        coordinator.refresh()
        val count = fixture.actions.size
        coordinator.routing.confirmCountryDirectChange(approved)
        assertEquals(count, fixture.actions.size)
        assertEquals("direct", fixture.countries.single().jsonObject["route"]?.jsonPrimitive?.content)
        coordinator.close()
    }

    @Test fun gamesRoutingPreservesOtherSettingsAndRequiresAuthenticatedReadback() = runTest {
        val fixture = Fixture().apply {
            gamesDirect = true
            homeServerEnabled = true
            countries = JsonArray(
                listOf(
                    buildJsonObject {
                        put("code", "RU")
                        put("route", "direct")
                    }
                )
            )
            devices = JsonArray(
                listOf(
                    buildJsonObject {
                        put("id", "device-000000000001")
                        put("bindMac", true)
                        put("route", "vpn")
                    }
                )
            )
            sites = JsonArray(
                listOf(
                    buildJsonObject {
                        put("id", "site-000000000001")
                        put("route", "vpn")
                    }
                )
            )
        }
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = true))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        val state = coordinator.state.value
        val routerId = requireNotNull(state.selectedRouterId)
        val before = requireNotNull(state.snapshot)
        coordinator.routing.setGamesDirect(routerId, before.revision, false)

        val payload = fixture.settingsPayloads.single()
        assertEquals(JsonPrimitive(before.revision), payload["revision"])
        assertEquals(JsonObject(before.settings + ("gamesDirect" to JsonPrimitive(false))), payload["settings"])
        assertEquals(before.countries, payload["countries"])
        assertEquals(before.devices, payload["devices"])
        assertEquals(before.sites, payload["sites"])
        assertEquals(false, coordinator.state.value.snapshot?.gamesDirect)
        assertNull(coordinator.state.value.error)
        assertEquals(listOf("settings", "state"), fixture.actions.takeLast(2))

        coordinator.routing.setGamesDirect(routerId, before.revision, true)
        assertEquals(1, fixture.settingsPayloads.size)

        val currentRevision = requireNotNull(coordinator.state.value.snapshot).revision
        fixture.gamesReadbackOverride = false
        coordinator.routing.setGamesDirect(routerId, currentRevision, true)
        assertEquals(2, fixture.settingsPayloads.size)
        assertEquals(false, coordinator.state.value.snapshot?.gamesDirect)
        assertEquals(RouterWizardError.UNAVAILABLE, coordinator.state.value.error)
        coordinator.close()
    }

    @Test fun gamesRoutingDoesNotWriteUnsupportedOrInactiveCountrySettings() = runTest {
        val fixture = Fixture().apply {
            countries = JsonArray(
                listOf(
                    buildJsonObject {
                        put("code", "RU")
                        put("route", "direct")
                    }
                )
            )
        }
        val preferences = Preferences(RouterControlPreferences(pair.id, enabled = true))
        val coordinator = RouterControlCoordinator(
            transport(fixture),
            PairStore(pair),
            preferences,
            RouterHttpProvisioner(localAddress = { "192.168.1.101" }, io = StandardTestDispatcher(testScheduler)),
            copyProfile = {}
        )
        coordinator.open()
        val routerId = requireNotNull(coordinator.state.value.selectedRouterId)
        val legacy = requireNotNull(coordinator.state.value.snapshot)
        assertNull(legacy.gamesDirect)
        coordinator.routing.setGamesDirect(routerId, legacy.revision, false)
        assertTrue(fixture.settingsPayloads.isEmpty())

        fixture.gamesDirect = true
        fixture.countries = JsonArray(emptyList())
        fixture.revision++
        coordinator.refresh()
        val current = requireNotNull(coordinator.state.value.snapshot)
        assertEquals(true, current.gamesDirect)
        coordinator.routing.setGamesDirect(routerId, current.revision, false)
        assertTrue(fixture.settingsPayloads.isEmpty())
        assertEquals(RouterWizardError.UNSUPPORTED, coordinator.state.value.error)
        coordinator.close()
    }
}
