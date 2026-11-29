package com.foxhole.guard.router

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

class RouterDiscoveryCoordinatorTest {
    private val identity = RouterTlsIdentity(RouterEndpoint("192.168.1.1"), "a".repeat(64))
    private class Store : RouterPairingStore {
        var value: RouterPairing? = null
        var otherRouter: RouterPairing? = null
        var saveCalls = 0
        override suspend fun read() = value?.copy()
        override suspend fun readAll() = listOfNotNull(value?.copy(), otherRouter?.copy())
        override suspend fun save(pairing: RouterPairing) {
            saveCalls++
            value?.clear()
            value = pairing.copy()
        }
        override suspend fun remove(expectedId: String) {
            if (value?.id == expectedId) {
                value?.clear()
                value = null
            }
        }
    }
    private class FixtureCall(
        private val request: Request,
        private val answer: String?
    ) : Call by OkHttpClient().newCall(
        request
    ) {
        override fun execute(): Response = error("blocking fixture forbidden")
        override fun enqueue(callback: Callback) {
            if (answer == null) {
                callback.onFailure(this, IOException("synthetic lost reset reply"))
            } else {
                callback.onResponse(
                    this,
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                        .message("fixture").body(answer.toResponseBody("application/json".toMediaType())).build()
                )
            }
        }
    }
    private inner class Fixture(
        val store: Store = Store(),
        var configured: Boolean = true,
        var tlsAvailable: Boolean = true,
        var statusValid: Boolean = true,
    ) {
        var statusOverride: String? = null
        var advertised = listOf<RouterTlsIdentity>()
        var observedIdentity = identity
        var packageVersion: String? = null
        var openWrtVersion: String? = null
        val actions = mutableListOf<String>()
        var resetReplyLost = false
        var resetObservation: (() -> Unit)? = null
        var sshInspections = 0
        var tlsInspections = 0
        var sshAvailable = true
        var discoveryAccess: suspend () -> Unit = {}
        var tlsInspection: suspend () -> Unit = {}
        val enrolled = mutableListOf<String>()
        val transport = object : RouterWizardTransport {
            override suspend fun requireDiscoveryAccess(endpoint: RouterEndpoint) { discoveryAccess() }
            override fun gateway() = "192.168.1.1"
            override suspend fun advertisedCandidates() = advertised.map { it.endpoint }
            override suspend fun inspectIdentity(endpoint: RouterEndpoint): RouterTlsIdentity {
                tlsInspections++
                tlsInspection()
                if (!tlsAvailable) throw ConnectException("no synthetic TLS endpoint")
                return advertised.firstOrNull { it.endpoint == endpoint } ?: observedIdentity
            }
            override fun api(identity: RouterTlsIdentity) = RouterPanelApi(
                identity,
                Call.Factory { request ->
                    val body = Json.parseToJsonElement(
                        Buffer().also { requireNotNull(request.body).writeTo(it) }.readUtf8()
                    ).jsonObject
                    val action = requireNotNull(body["action"]).jsonPrimitive.content
                    val payload = requireNotNull(body["payload"]).jsonObject
                    actions += action
                    val answer = when (action) {
                        "package.status" -> statusOverride ?: if (statusValid) """{"schema":1,"product":"foxhole","installed":true,"pinConfigured":$configured,"resetSupported":true${packageVersion?.let { ",\"version\":\"$it\"" }.orEmpty()}${openWrtVersion?.let { ",\"openWrtVersion\":\"$it\"" }.orEmpty()}}""" else "{}"
                        "unlock" -> """{"token":"${"b".repeat(64)}","pinChangeRequired":false}"""
                        "state" -> """{"revision":7}"""
                        "setup.reset" -> {
                            assertEquals("true", payload["confirm"]?.jsonPrimitive?.content)
                            assertEquals("7", payload["revision"]?.jsonPrimitive?.content)
                            resetObservation?.invoke()
                            if (resetReplyLost) {
                                null
                            } else {
                                configured = false
                                """{"schema":1,"scope":"foxhole","reset":true,"revision":8,"token":"${"d".repeat(
                                    64
                                )}","pinChangeRequired":true}"""
                            }
                        }
                        "pin.change" -> """{"token":"${"e".repeat(64)}"}"""
                        "pair.create" -> {
                            val id = requireNotNull(payload["id"]).jsonPrimitive.content
                            enrolled += id
                            """{"id":"$id"}"""
                        }
                        "pair.unlock" -> """{"token":"p1.${"c".repeat(64)}"}"""
                        "lock" -> "{}"
                        else -> error("unexpected fixture action")
                    }
                    FixtureCall(request, answer)
                }
            )
        }
        val setup = object : RouterSetupService {
            override val installCatalog = RouterInstallCatalogTest.catalog(setOf(RouterInstallProtocol.HYSTERIA2))
            override suspend fun inspectSshIdentity(address: String): ByteArray {
                sshInspections++
                if (!sshAvailable) throw IOException("no synthetic SSH endpoint")
                return byteArrayOf(1, 2, 3)
            }
            override suspend fun inspect(
                address: String,
                hostKey: ByteArray,
                password: CharArray,
                selection: RouterInstallProtocolSelection
            ): RouterInstallProposal = error("no password during discovery")
            override suspend fun install(proposal: RouterInstallProposal): RouterInstallResult = error(
                "no install during discovery"
            )
        }
        val coordinator = RouterWizardCoordinator(
            transport,
            store,
            "Phone",
            setup,
            object : RouterWizardProvisioner {
                override val supportedInboundProtocols = setOf("hysteria2")
                override val supportsHomeAutodetection = false
                override suspend fun routerCountry(api: RouterPanelApi, session: RouterPanelSession) = "NL"
                override suspend fun availableInboundProtocols(
                    api: RouterPanelApi,
                    session: RouterPanelSession
                ) = supportedInboundProtocols
                override suspend fun finish(
                    api: RouterPanelApi,
                    session: RouterPanelSession,
                    pairing: RouterPairing,
                    options: RouterWizardOptions,
                    selectedProfile: RouterProfileSelection?
                ) = RouterWizardResult(pairing.id)
            },
            { null },
            { true }
        )
        suspend fun find(
            addingNew: Boolean = false,
            openPairing: Boolean = false,
            excludeCurrent: Boolean = false
        ) = coroutineScope {
            coordinator.begin(RouterWizardPath.PAIR, "NL", addingNew = addingNew)
            // Await the owned operation on a real clock: production cleanup uses real IO.
            launch(Dispatchers.Default) { coordinator.findRouter(openPairing, excludeCurrent) }.join()
        }
        fun oldPair() = RouterPairing(
            identity,
            "pair-" + "1".repeat(32),
            ByteArray(32) { 3 },
            "Phone",
            true,
            "server-" + "2".repeat(12),
            "3".repeat(64)
        )
    }

    @Test fun findReportsAlreadyAddedOnlyAfterCheckingOtherDiscoveryCandidates() = runBlocking {
        val f = Fixture()
        val saved = f.oldPair()
        f.store.value = saved
        try {
            f.find(addingNew = true, openPairing = true, excludeCurrent = true)
            assertEquals(RouterDiscoveryIssue.ALREADY_ADDED, f.coordinator.state.value.discovery?.issue)
            assertEquals(RouterWizardStage.ENTRY, f.coordinator.state.value.stage)
            assertEquals(null, f.coordinator.state.value.error)
            assertEquals(listOf("package.status"), f.actions)
            val other = RouterTlsIdentity(RouterEndpoint("192.168.1.2"), "b".repeat(64))
            f.advertised = listOf(other)
            f.find(addingNew = true, openPairing = true, excludeCurrent = true)
            assertEquals(null, f.coordinator.state.value.error)
            assertEquals(RouterWizardStage.LOGIN, f.coordinator.state.value.stage)
            assertEquals(other.endpoint.address, f.coordinator.state.value.discovery?.address)
            assertEquals(RouterDiscoveryKind.INSTALLED, f.coordinator.state.value.discovery?.kind)
            assertEquals(listOf("package.status", "package.status", "package.status"), f.actions)
            assertEquals(0, f.store.saveCalls)
            assertEquals(saved.identity, f.store.value?.identity)
        } finally {
            f.coordinator.close()
            saved.clear()
        }
    }

    @Test fun findOpensPinnedLoginDirectlyOnLegacyRamUpdaterError() = runBlocking {
        val f = Fixture()
        f.statusOverride = """{"_foxhole_error":"update_package_verification_failed"}"""
        f.find(openPairing = true)
        assertEquals(RouterDiscoveryIssue.UPDATE_VERIFICATION, f.coordinator.state.value.discovery?.issue)
        assertEquals(RouterWizardStage.LOGIN, f.coordinator.state.value.stage)
        assertEquals(listOf("package.status"), f.actions)
        f.coordinator.login("567890".toCharArray())
        assertEquals(RouterWizardStage.COMPLETE, f.coordinator.state.value.stage)
        assertEquals(listOf("package.status", "unlock", "pair.create", "pair.unlock", "lock"), f.actions)
        assertEquals(f.store.value?.id, f.coordinator.state.value.pairedId)
        f.coordinator.close()
    }

    @Test fun findOpensTheOwnerPinForAnInstalledRouterAndKeepsForeignResponsesAtEntry() = runBlocking {
        val ready = Fixture()
        ready.find(openPairing = true)
        assertEquals(RouterWizardStage.LOGIN, ready.coordinator.state.value.stage)
        assertEquals(listOf("package.status"), ready.actions)
        val unknown = Fixture(statusValid = false)
        unknown.find(openPairing = true)
        assertEquals(RouterWizardStage.ENTRY, unknown.coordinator.state.value.stage)
        assertEquals(listOf("package.status"), unknown.actions)
        ready.coordinator.close()
        unknown.coordinator.close()
    }

    @Test fun legacyRecoveryRejectsChangedCertificateAndReset() = runBlocking {
        val f = Fixture()
        f.statusOverride = """{"_foxhole_error":"update_package_verification_failed"}"""
        f.find()
        f.coordinator.connectDiscovered(true)
        assertEquals(RouterWizardError.UNSUPPORTED, f.coordinator.state.value.error)
        f.find()
        f.observedIdentity = identity.copy(certificateSha256 = "d".repeat(64))
        f.coordinator.connectDiscovered()
        assertEquals(RouterWizardError.IDENTITY, f.coordinator.state.value.error)
        assertTrue(f.actions.all { it == "package.status" })
        assertEquals(0, f.store.saveCalls)
        f.coordinator.close()
    }

    @Test fun retryKeepsNotFoundVisibleThroughBeginAndPendingDiscovery() = runTest {
        val f = Fixture(tlsAvailable = false)
        f.sshAvailable = false
        f.find()
        val previous = requireNotNull(f.coordinator.state.value.discovery)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.tlsInspection = {
            entered.complete(Unit)
            release.await()
        }
        f.coordinator.begin(RouterWizardPath.PAIR, null, keepNotFoundPresentation = true)
        assertEquals(previous, f.coordinator.state.value.discovery)
        val job = launch { f.coordinator.findRouter() }
        entered.await()
        assertTrue(f.coordinator.state.value.busy)
        assertEquals(previous, f.coordinator.state.value.discovery)
        release.complete(Unit)
        job.join()
        assertFalse(f.coordinator.state.value.busy)
        assertEquals(RouterDiscoveryKind.NOT_FOUND, f.coordinator.state.value.discovery?.kind)
        assertNotEquals(previous.discoveryId, f.coordinator.state.value.discovery?.discoveryId)
        f.coordinator.close()
    }

    @Test fun retryNeverRetainsInstalledAuthorityOrAnOldResultId() = runBlocking {
        val f = Fixture()
        f.find()
        val previous = requireNotNull(f.coordinator.state.value.discovery)
        assertEquals(RouterDiscoveryKind.INSTALLED, previous.kind)
        f.coordinator.begin(RouterWizardPath.PAIR, null, keepNotFoundPresentation = true)
        assertEquals(null, f.coordinator.state.value.discovery)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.tlsInspection = {
            entered.complete(Unit)
            release.await()
        }
        val job = launch { f.coordinator.findRouter() }
        entered.await()
        assertTrue(f.coordinator.state.value.busy)
        assertEquals(null, f.coordinator.state.value.discovery)
        release.complete(Unit)
        job.join()
        assertEquals(RouterDiscoveryKind.INSTALLED, f.coordinator.state.value.discovery?.kind)
        assertNotEquals(previous.discoveryId, f.coordinator.state.value.discovery?.discoveryId)
        f.coordinator.close()
    }

    @Test fun closeThenBeginFindsAgainWithANewOperationGeneration() = runTest {
        val f = Fixture()
        f.find()
        assertEquals(RouterDiscoveryKind.INSTALLED, f.coordinator.state.value.discovery?.kind)
        f.coordinator.close()
        f.find()
        assertEquals(RouterDiscoveryKind.INSTALLED, f.coordinator.state.value.discovery?.kind)
        assertEquals(null, f.coordinator.state.value.error)
        assertEquals(2, f.tlsInspections)
        f.coordinator.close()
    }

    @Test fun unprotectableVpnShowsTheWarningBeforeAnyDiscoveryAttempt() = runTest {
        val f = Fixture()
        f.discoveryAccess = { throw RouterVpnSocketUnavailable() }
        f.find()
        assertEquals(RouterWizardError.VPN_ACTIVE, f.coordinator.state.value.error)
        assertEquals(0, f.tlsInspections)
        assertEquals(0, f.sshInspections)
        assertTrue(f.actions.isEmpty())
    }

    @Test fun closingDuringPreflightPreventsALateTlsAttempt() = runTest {
        val f = Fixture()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.discoveryAccess = {
            entered.complete(Unit)
            release.await()
        }
        f.coordinator.begin(RouterWizardPath.PAIR, "NL")
        val job = launch { f.coordinator.findRouter() }
        entered.await()
        f.coordinator.close()
        release.complete(Unit)
        job.join()
        runCurrent()
        assertEquals(0, f.tlsInspections)
        assertEquals(0, f.sshInspections)
        assertTrue(f.actions.isEmpty())
    }

    @Test fun installedOtherFirmwareAndPackagePairBeforeSetupCatalogAdmission() = runTest {
        val f = Fixture()
        f.packageVersion = "9.7.1-r4"
        f.openWrtVersion = "26.01.0"
        f.coordinator.begin(RouterWizardPath.SETUP, null)
        withContext(Dispatchers.Default) { f.coordinator.inspectAddress(identity.endpoint.address) }
        assertEquals(RouterWizardPath.PAIR, f.coordinator.state.value.path)
        assertEquals(RouterWizardStage.LOGIN, f.coordinator.state.value.stage)
        assertEquals("9.7.1-r4", f.coordinator.state.value.discovery?.packageVersion)
        assertEquals(0, f.sshInspections)
        withContext(Dispatchers.Default) { f.coordinator.login("123456".toCharArray()) }
        assertEquals(RouterWizardStage.COMPLETE, f.coordinator.state.value.stage)
        assertFalse(f.coordinator.state.value.installedInThisWizard)
        assertFalse(f.actions.contains("setup.reset"))
        f.coordinator.close()
    }

    @Test fun absentPackageKeepsGenericSetupOnStrictInstallationPath() = runTest {
        val f = Fixture(tlsAvailable = false)
        f.coordinator.begin(RouterWizardPath.SETUP, null)
        withContext(Dispatchers.Default) { f.coordinator.inspectAddress(identity.endpoint.address) }
        assertEquals(RouterWizardPath.SETUP, f.coordinator.state.value.path)
        assertEquals(RouterWizardStage.IDENTITY, f.coordinator.state.value.stage)
        assertEquals(1, f.sshInspections)
        assertTrue(f.actions.isEmpty())
        f.coordinator.close()
    }

    @Test fun missingRequiredPackageApiDoesNotFallBackToInstallAdmission() = runTest {
        val f = Fixture(statusValid = false)
        f.coordinator.begin(RouterWizardPath.SETUP, null)
        withContext(Dispatchers.Default) { f.coordinator.inspectAddress(identity.endpoint.address) }
        assertEquals(RouterWizardError.UNAVAILABLE, f.coordinator.state.value.error)
        assertEquals(0, f.sshInspections)
        assertEquals(listOf("package.status"), f.actions)
        assertFalse(f.coordinator.state.value.stage == RouterWizardStage.COMPLETE)
        f.coordinator.close()
    }

    @Test fun installedDiscoveryIsTypedAndDoesNotSendAnyCredential() = runTest {
        val f = Fixture()
        f.find()
        assertEquals(RouterWizardStage.ENTRY, f.coordinator.state.value.stage)
        assertEquals(RouterDiscoveryKind.INSTALLED, f.coordinator.state.value.discovery?.kind)
        assertEquals(listOf("package.status"), f.actions)
        assertEquals(0, f.sshInspections)
        f.coordinator.connectDiscovered()
        assertEquals(RouterWizardStage.LOGIN, f.coordinator.state.value.stage)
        assertFalse(f.actions.contains("setup.reset"))
    }

    @Test fun unconfiguredPackageRequiresAuthenticatedLuciSetupWithoutAnInitialPinAttempt() = runTest {
        val f = Fixture(configured = false)
        f.find()
        f.coordinator.connectDiscovered()
        assertEquals(RouterWizardStage.PIN_SETUP_REQUIRED, f.coordinator.state.value.stage)
        val secret = "1234".toCharArray()
        f.coordinator.login(secret)
        assertArrayEquals(CharArray(4), secret)
        assertFalse(f.actions.contains("unlock"))
    }

    @Test fun sshReachabilityDoesNotClaimPackageAbsenceAndCanSelectInstallWithoutPassword() = runTest {
        val f = Fixture(tlsAvailable = false)
        f.find()
        assertEquals(RouterDiscoveryKind.SSH_AVAILABLE, f.coordinator.state.value.discovery?.kind)
        assertEquals(null, f.coordinator.state.value.discovery?.pinConfigured)
        assertTrue(f.actions.isEmpty())
        f.coordinator.installDiscovered()
        assertTrue(f.actions.isEmpty())
        assertEquals(RouterWizardStage.LOGIN, f.coordinator.state.value.stage)
        assertEquals(setOf(RouterInstallProtocol.HYSTERIA2), f.coordinator.state.value.installSelection?.protocols)
    }

    @Test fun foreignTlsMetadataIsUnknownAndDoesNotSilentlyChooseInstallation() = runTest {
        val f = Fixture(statusValid = false)
        f.find()
        assertEquals(RouterDiscoveryKind.UNKNOWN, f.coordinator.state.value.discovery?.kind)
        assertEquals(0, f.sshInspections)
        f.coordinator.installDiscovered()
        assertEquals(RouterWizardError.UNAVAILABLE, f.coordinator.state.value.error)
    }

    @Test fun changedStoredIdentityIsRejectedAfterPublicStatusBeforeCredentialsWithoutChangingSavedTrust() = runTest {
        val f = Fixture()
        val original = RouterPairing.create(RouterTlsIdentity(identity.endpoint, "f".repeat(64)), "Phone")
        f.store.value = original.copy()
        try {
            f.find()
            assertEquals(RouterWizardError.IDENTITY, f.coordinator.state.value.error)
            assertEquals(listOf("package.status"), f.actions)
            assertEquals(0, f.sshInspections)
            assertEquals(0, f.store.saveCalls)
            assertEquals(original.id, f.store.value?.id)
            assertEquals(original.identity, f.store.value?.identity)
            assertArrayEquals(original.credential, requireNotNull(f.store.value).credential)
        } finally {
            f.coordinator.close()
            original.clear()
            f.store.value?.clear()
        }
    }

    @Test fun genericNetworkFailureDoesNotInventPackageAbsenceOrChooseSsh() = runTest {
        val f = Fixture()
        f.tlsInspection = { throw IOException("synthetic network reset") }
        f.find()
        assertEquals(RouterDiscoveryKind.UNKNOWN, f.coordinator.state.value.discovery?.kind)
        assertEquals(RouterDiscoveryIssue.NETWORK, f.coordinator.state.value.discovery?.issue)
        assertEquals(0, f.sshInspections)
        assertTrue(f.actions.isEmpty())
        f.coordinator.close()
    }

    @Test fun connectWithoutResetPreservesExistingPairingAndPendingSync() = runTest {
        val f = Fixture()
        f.store.value = f.oldPair()
        f.find()
        f.coordinator.connectDiscovered()
        f.coordinator.login("567890".toCharArray())
        assertEquals(RouterWizardStage.COMPLETE, f.coordinator.state.value.stage)
        assertFalse(f.actions.contains("setup.reset"))
        assertEquals("pair-" + "1".repeat(32), f.store.value?.id)
        assertEquals("server-" + "2".repeat(12), f.store.value?.pendingServerId)
    }

    @Test fun resetAcknowledgmentRemovesOnlyOldRouterSyncIdentityAndCreatesFreshEnrollment() = runBlocking {
        val f = Fixture()
        f.store.value = f.oldPair()
        val oldId = requireNotNull(f.store.value).id
        val oldKey = requireNotNull(f.store.value).credential.copyOf()
        f.resetObservation = {
            assertEquals(oldId, f.store.value?.id)
            assertEquals("server-" + "2".repeat(12), f.store.value?.pendingServerId)
        }
        f.find()
        f.coordinator.connectDiscovered(resetFoxHole = true)
        f.coordinator.login("567890".toCharArray())
        assertEquals(RouterWizardStage.PIN_SETUP_REQUIRED, f.coordinator.state.value.stage)
        assertFalse(f.configured)
        assertEquals(null, f.store.value)
        // Initial PIN setup is performed in LuCI before authenticated rediscovery.
        assertFalse(f.actions.contains("pin.change"))
        f.configured = true
        f.find()
        f.coordinator.connectDiscovered()
        val pin = "789012".toCharArray()
        f.coordinator.login(pin)
        assertArrayEquals(CharArray(6), pin)
        assertEquals(RouterWizardStage.COMPLETE, f.coordinator.state.value.stage)
        assertNotEquals(oldId, f.store.value?.id)
        assertFalse(oldKey.contentEquals(requireNotNull(f.store.value).credential))
        assertEquals(null, f.store.value?.pendingServerId)
        assertEquals(null, f.store.value?.pendingSyncSha256)
        assertEquals(listOf(requireNotNull(f.store.value).id), f.enrolled)
    }

    @Test fun lostResetReplyRetainsTheOldPairAndPendingSyncForHonestRecovery() = runTest {
        val f = Fixture()
        f.store.value = f.oldPair()
        f.resetReplyLost = true
        f.find()
        f.coordinator.connectDiscovered(resetFoxHole = true)
        f.coordinator.login("567890".toCharArray())
        assertEquals(RouterWizardError.NETWORK, f.coordinator.state.value.error)
        assertEquals(RouterWizardStage.LOGIN, f.coordinator.state.value.stage)
        assertEquals("pair-" + "1".repeat(32), f.store.value?.id)
        assertEquals("server-" + "2".repeat(12), f.store.value?.pendingServerId)
        assertTrue(f.enrolled.isEmpty())
    }

    @Test fun anotherLocalPairCreatedDuringResetReplyIsPreservedAndNotReenrolled() = runTest {
        val f = Fixture()
        f.store.value = f.oldPair()
        val replacement = RouterPairing.create(identity, "Other phone")
        f.resetObservation = {
            f.store.value?.clear()
            f.store.value = replacement.copy()
        }
        f.find()
        f.coordinator.connectDiscovered(resetFoxHole = true)
        f.coordinator.login("567890".toCharArray())
        assertEquals(RouterWizardError.UNAVAILABLE, f.coordinator.state.value.error)
        assertEquals(replacement.id, f.store.value?.id)
        assertTrue(f.enrolled.isEmpty())
        replacement.clear()
    }

    @Test fun resetAcknowledgmentPreservesAnUnrelatedRouterThroughFreshEnrollment() = runBlocking {
        val f = Fixture()
        f.store.value = f.oldPair()
        val other = RouterPairing.create(
            RouterTlsIdentity(RouterEndpoint("192.168.50.1"), "f".repeat(64)),
            "Other router"
        )
        f.store.otherRouter = other.copy()
        try {
            f.find()
            f.coordinator.connectDiscovered(resetFoxHole = true)
            f.coordinator.login("567890".toCharArray())
            assertEquals(RouterWizardStage.PIN_SETUP_REQUIRED, f.coordinator.state.value.stage)
            assertFalse(f.configured)
            assertEquals(null, f.coordinator.state.value.error)
            assertEquals(other.id, f.store.otherRouter?.id)
            // Initial PIN setup is performed in LuCI before authenticated rediscovery.
            assertFalse(f.actions.contains("pin.change"))
            f.configured = true
            f.find(addingNew = true)
            f.coordinator.connectDiscovered()
            val pin = "789012".toCharArray()
            f.coordinator.login(pin)
            assertArrayEquals(CharArray(6), pin)
            assertEquals(RouterWizardStage.COMPLETE, f.coordinator.state.value.stage)
            val created = requireNotNull(f.store.value)
            assertNotEquals(other.id, created.id)
            assertEquals(listOf(created.id), f.enrolled)
            assertEquals(other.id, f.store.otherRouter?.id)
            assertArrayEquals(other.credential, requireNotNull(f.store.otherRouter).credential)
        } finally {
            f.coordinator.close()
            f.store.value?.clear()
            f.store.otherRouter?.clear()
            other.clear()
        }
    }
}
