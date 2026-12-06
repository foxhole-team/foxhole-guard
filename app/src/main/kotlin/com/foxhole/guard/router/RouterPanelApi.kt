package com.foxhole.guard.router

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal enum class RouterApiError { NETWORK, IDENTITY, PIN, CHANGE_PIN, LOCKED, CONFLICT, LIMIT, UNSUPPORTED, INSECURE_TLS, UNAVAILABLE, INVALID_RESPONSE, PIN_SETUP, LICENSE }
internal open class RouterApiFailure(
    val kind: RouterApiError,
    val httpStatus: Int? = null
) : IOException("router_api_${kind.name.lowercase()}")
internal class RouterApiTimeout : RouterApiFailure(RouterApiError.NETWORK)

private fun routerApiIoFailure(error: IOException): RouterApiFailure = when (error) {
    is RouterApiFailure -> error
    is javax.net.ssl.SSLException -> RouterApiFailure(RouterApiError.IDENTITY)
    is java.io.InterruptedIOException -> RouterApiTimeout()
    else -> RouterApiFailure(RouterApiError.NETWORK)
}

internal class RouterPanelSession(
    token: String,
    val changePinRequired: Boolean,
    val licenseRequired: Boolean = false,
    val licenseVersion: Int = 0,
    val initialAutoUpdateSupported: Boolean = false
) : AutoCloseable {
    private val secret = token.toCharArray()
    init { require(token.matches(Regex("(p1\\.)?[a-f0-9]{64}"))) }
    fun token(): String {
        check(secret.any { it != '\u0000' })
        return secret.concatToString()
    }
    override fun close() { secret.fill('\u0000') }
    override fun toString(): String = "RouterPanelSession(changePinRequired=$changePinRequired)"
}

internal class RouterPanelApi internal constructor(
    val identity: RouterTlsIdentity,
    private val calls: Call.Factory,
    closeTransport: () -> Unit = {},
    invalidateTransport: () -> Unit = {}
) : AutoCloseable {
    var homeVpnBound: Boolean = false
        private set
    private var transportCheck: () -> Unit = {}
    fun requireTransportCurrent() { transportCheck() }
    private val closed = AtomicBoolean(false)
    private val cleanup = RouterTransportCleanup(invalidate = invalidateTransport, cleanup = closeTransport)
    private val json = Json {
        ignoreUnknownKeys = false
        isLenient = false
    }
    private val url = HttpUrl.Builder().scheme("https").host(identity.endpoint.address).port(identity.endpoint.port)
        .addPathSegments("cgi-bin/foxhole").build()

    suspend fun packageStatus(): RouterPackageStatus {
        val value = request("package.status", buildJsonObject {})
        val schema = (value["schema"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        val product = (value["product"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val installed = (value["installed"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        val configured = (value["pinConfigured"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        val reset = (value["resetSupported"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        if (schema != 1L || product != "foxhole") invalidRouterResponse()
        if (installed != true || configured == null || reset == null) invalidRouterResponse()
        val version = (value["version"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val storage = (value["storage"] as? JsonPrimitive)?.takeIf {
            it.isString
        }?.contentOrNull?.takeIf { it in setOf("RAM", "FLASH") }
        val license = value["licenseRequired"]?.let { field ->
            (field as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                ?: invalidRouterResponse()
        }
        val hysteria = (value["hysteriaComponent"] as? JsonObject)?.let(::installedRouterComponent)
        return RouterPackageStatus(
            configured,
            reset,
            routerDiscoveryPackageVersion(version),
            storage,
            parseRouterHardwareInfo(value["routerInfo"]),
            license,
            value["updateVerificationUnavailable"] == JsonPrimitive(true),
            hysteria, value["rebootSupported"] == JsonPrimitive(true)
        )
    }

    suspend fun beginDeviceUpdate(
        session: RouterPanelSession,
        expectedRevision: Long,
        requestId: String,
        release: RouterDeviceRelease
    ): RouterDeviceUpload {
        require(requestId.matches(Regex("[a-f0-9]{32}")) && expectedRevision >= 0)
        val reply = pairedDeviceRequest(
            "updates.deviceBegin",
            session,
            buildJsonObject {
                put("expectedRevision", expectedRevision)
                put("requestId", requestId)
                put("releaseTag", release.releaseTag)
                put("version", release.version)
                put("fileSha256", release.sha256)
                put("fileBytes", release.bytes)
            }
        )
        reply.engineSchema()
        val upload = reply.engineText("uploadId").also(::requireRouterDeviceUploadId)
        val offset = reply.engineNumber("nextOffset")
        val chunk = reply.engineNumber("maxChunkBytes")
        if (offset > release.bytes || chunk != 65536L) invalidEngineResponse()
        return RouterDeviceUpload(upload, offset, chunk.toInt())
    }

    suspend fun sendDeviceUpdateChunk(session: RouterPanelSession, uploadId: String, offset: Long, bytes: ByteArray): Long {
        requireRouterDeviceUploadId(uploadId)
        require(offset >= 0 && bytes.size in 1..65536 && offset + bytes.size <= 8388608L)
        val reply = pairedDeviceRequest(
            "updates.deviceChunk",
            session,
            buildJsonObject {
                put("uploadId", uploadId)
                put("offset", offset)
                put(
                    "dataBase64",
                    java.util.Base64.getEncoder().encodeToString(bytes)
                )
                put("chunkSha256", routerReleaseSha256(bytes))
            }
        )
        reply.engineSchema()
        return reply.engineNumber("nextOffset").also { if (it != offset + bytes.size) invalidEngineResponse() }
    }

    suspend fun deviceUpdateStatus(session: RouterPanelSession, uploadId: String): RouterDeviceUploadStatus {
        requireRouterDeviceUploadId(uploadId)
        val reply = pairedDeviceRequest(
            "updates.deviceStatus",
            session,
            buildJsonObject {
                put("uploadId", uploadId)
            }
        )
        reply.engineSchema()
        val offset = reply.engineNumber("nextOffset")
        if (offset > 8388608L) invalidEngineResponse()
        return RouterDeviceUploadStatus(offset, reply.engineBoolean("complete"))
    }

    suspend fun finishDeviceUpdate(session: RouterPanelSession, uploadId: String): RouterUpdateStatus {
        requireRouterDeviceUploadId(uploadId)
        return parseRouterUpdateStatus(
            pairedDeviceRequest(
                "updates.deviceFinish",
                session,
                buildJsonObject {
                    put("uploadId", uploadId)
                }
            )
        )
    }

    internal suspend fun coreUpdateRequest(action: String, session: RouterPanelSession, payload: JsonObject): JsonObject {
        require(
            action in setOf("updates.deviceBegin", "updates.deviceChunk", "updates.deviceStatus", "updates.deviceFinish")
        )
        require(payload.engineText("cohortKind") == "CORE")
        requireRouterCoreAssetId(payload.engineText("assetId"))
        return pairedDeviceRequest(action, session, payload)
    }

    private suspend fun pairedDeviceRequest(action: String, session: RouterPanelSession, payload: JsonObject): JsonObject {
        currentCoroutineContext().ensureActive()
        requireTransportCurrent()
        val value = request(action, JsonObject(payload + ("token" to JsonPrimitive(pairedDeviceToken(session)))))
        currentCoroutineContext().ensureActive()
        requireTransportCurrent()
        return value
    }

    private fun pairedDeviceToken(session: RouterPanelSession): String = session.token().also {
        require(!session.changePinRequired && it.matches(Regex("p1\\.[a-f0-9]{64}")))
    }

    suspend fun resetFoxHole(session: RouterPanelSession): RouterPanelSession {
        require(!session.changePinRequired)
        val current = state(session)
        val revision = (current["revision"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            ?: invalidRouterResponse()
        val result = request(
            "setup.reset",
            buildJsonObject {
                put("token", session.token())
                put("revision", revision)
                put("confirm", true)
            }
        )
        val reset = (result["reset"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        val scope = (result["scope"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val updated = (result["revision"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        val schema = (result["schema"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        if (schema != 1L || revision < 0) invalidRouterResponse()
        if (reset != true || scope != "foxhole") invalidRouterResponse()
        if (updated == null || updated <= revision) invalidRouterResponse()
        val restricted = session(result, requireChangeFlag = true)
        if (!restricted.changePinRequired) {
            restricted.close()
            invalidRouterResponse()
        }
        session.close()
        return restricted
    }

    suspend fun unlock(pin: CharArray): RouterPanelSession {
        try {
            requirePin(pin)
            val result = request("unlock", buildJsonObject { put("pin", pin.concatToString()) })
            return session(result, requireChangeFlag = true)
        } finally { pin.fill('\u0000') }
    }

    suspend fun changePin(
        session: RouterPanelSession,
        newPin: CharArray,
        licenseAccepted: Boolean = false,
        licenseVersion: Int = 0,
        initialAutoUpdateEnabled: Boolean? = null
    ): RouterPanelSession {
        try {
            require(session.changePinRequired)
            requirePin(newPin)
            val license =
                routerPinLicenseFields(
                    RouterLicenseRequirement(session.licenseRequired, session.licenseVersion),
                    licenseAccepted,
                    licenseVersion
                )
            val result = request(
                "pin.change",
                buildJsonObject {
                    put("token", session.token())
                    put("newPin", newPin.concatToString())
                    license.forEach { (name, value) -> put(name, value) }
                    if (session.initialAutoUpdateSupported && initialAutoUpdateEnabled != null) {
                        put("initialAutoUpdateEnabled", initialAutoUpdateEnabled)
                    }
                }
            )
            return session(result, requireChangeFlag = false).also { session.close() }
        } finally { newPin.fill('\u0000') }
    }

    suspend fun createPairing(session: RouterPanelSession, pairing: RouterPairing) {
        require(!session.changePinRequired && pairing.identity == identity)
        pairing.validate()
        val result = request(
            "pair.create",
            buildJsonObject {
                put(
                    "token",
                    session.token()
                )
                put(
                    "id",
                    pairing.id
                )
                put(
                    "credential",
                    credential(pairing)
                )
                put(
                    "name",
                    pairing.name
                )
                put("client", "guard")
                put("clientVersion", com.foxhole.guard.BuildConfig.VERSION_NAME)
            }
        )
        if (result["id"]?.jsonPrimitive?.contentOrNull != pairing.id) {
            invalidRouterResponse()
        }
    }

    suspend fun unlockPairing(pairing: RouterPairing): RouterPanelSession {
        require(pairing.identity == identity)
        pairing.validate()
        val result =
            request(
                "pair.unlock",
                buildJsonObject {
                    put(
                        "id",
                        pairing.id
                    )
                    put(
                        "credential",
                        credential(pairing)
                    )
                    put("client", "guard")
                    put("clientVersion", com.foxhole.guard.BuildConfig.VERSION_NAME)
                }
            )
        val token = result["token"]?.jsonPrimitive?.contentOrNull ?: invalidRouterResponse()
        if (!token.matches(Regex("p1\\.[a-f0-9]{64}"))) invalidRouterResponse()
        return RouterPanelSession(token, false)
    }

    suspend fun reboot(session: RouterPanelSession, revision: Long) {
        val result = pairedDeviceRequest(
            "router.reboot",
            session,
            buildJsonObject {
                put("revision", revision)
                put("confirm", true)
            }
        )
        if (result["accepted"] != JsonPrimitive(true)) invalidRouterResponse()
    }

    suspend fun telemetry(session: RouterPanelSession, currentOnly: Boolean = false): JsonObject = request(
        "telemetry",
        buildJsonObject {
            put("token", session.token())
            if (currentOnly) put("currentOnly", true)
        }
    )

    suspend fun state(session: RouterPanelSession): JsonObject = request(
        "state",
        buildJsonObject { put("token", session.token()) }
    )

    suspend fun mobileRequest(action: RouterMobileAction, payload: JsonObject): JsonObject {
        val token = (payload["token"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        require(token?.matches(Regex("p1\\.[a-f0-9]{64}")) == true && action.acceptsFields(payload.keys))
        payload["engine"]?.let {
            require(
                (it as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull in setOf("", "core")
            )
        }
        if (action == RouterMobileAction.VPN_SERVER_SET) {
            val revision = (payload["revision"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            val enable = (payload["enabled"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            require(revision != null && revision >= 0 && enable != null)
            val remove = payload["removeComponent"]?.let {
                (it as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                    ?: throw IllegalArgumentException("invalid_server_removal_choice")
            } ?: false
            require(!remove || enable == false)
            if (enable || remove) {
                require(
                    (payload["confirmed"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true &&
                        (payload["planSha256"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.matches(Regex("[a-f0-9]{64}")) == true
                )
            }
        }
        if (action == RouterMobileAction.VPN_SERVER_JOB) {
            require(
                (payload["jobId"] as? JsonPrimitive)?.takeIf {
                    it.isString
                }?.contentOrNull?.matches(Regex("[A-Za-z0-9_-]{1,96}")) == true
            )
        }
        validateUpdateRequest(action, payload)
        validateEngineRequest(action, payload)
        return request(action.action, payload)
    }

    suspend fun revoke(session: RouterPanelSession, pairing: RouterPairing) {
        require(pairing.identity == identity)
        request(
            "pair.revoke",
            buildJsonObject {
                put("token", session.token())
                put("id", pairing.id)
            }
        )
    }

    suspend fun lock(session: RouterPanelSession) {
        try { request("lock", buildJsonObject { put("token", session.token()) }) } finally { session.close() }
    }

    private fun session(result: JsonObject, requireChangeFlag: Boolean): RouterPanelSession {
        val token = (result["token"] as? JsonPrimitive)?.contentOrNull ?: invalidRouterResponse()
        if (!token.matches(Regex("[a-f0-9]{64}"))) invalidRouterResponse()
        val required = (result["pinChangeRequired"] as? JsonPrimitive)?.booleanOrNull
        if (requireChangeFlag && required == null) invalidRouterResponse()
        val license = try { routerLicenseRequirement(result) } catch (
            _: IllegalArgumentException
        ) { invalidRouterResponse() }
        if (license.required && required != true) invalidRouterResponse()
        val setting = result["initialAutoUpdateSupported"]
        val supported = setting?.let { value ->
            (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: invalidRouterResponse()
        } ?: false
        return RouterPanelSession(token, required == true, license.required, license.version, supported)
    }

    private suspend fun request(action: String, payload: JsonObject): JsonObject {
        check(!closed.get())
        currentCoroutineContext().ensureActive()
        requireTransportCurrent()
        val bytes = buildJsonObject {
            put(
                "action",
                action
            )
            put("payload", payload)
        }.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= 300000)
        try {
            val request = Request.Builder().url(url).header("Accept", "application/json")
                .header(
                    "Cache-Control",
                    "no-store"
                ).post(bytes.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            val result: JsonObject = try {
                withTimeout(30_000L) {
                    suspendCancellableCoroutine { continuation ->
                        val call = calls.newCall(request)
                        val cancellation = RouterTransportCleanup(cleanup = call::cancel)
                        continuation.invokeOnCancellation { cancellation.close() }
                        call.enqueue(object : Callback {
                            override fun onFailure(call: Call, e: IOException) {
                                if (continuation.isActive) continuation.resumeWithException(routerApiIoFailure(e))
                            }
                            override fun onResponse(call: Call, response: Response) {
                                if (!continuation.isActive) {
                                    response.close()
                                    return
                                }
                                try {
                                    val result = response.use {
                                        readRouterPanelResponse(json, it) { continuation.isActive && !closed.get() }
                                    }
                                    if (continuation.isActive) continuation.resume(result)
                                } catch (error: IOException) {
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(
                                            routerApiIoFailure(error)
                                        )
                                    }
                                } catch (_: SerializationException) {
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(
                                            RouterApiFailure(RouterApiError.INVALID_RESPONSE)
                                        )
                                    }
                                } catch (_: IllegalArgumentException) {
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(
                                            RouterApiFailure(RouterApiError.INVALID_RESPONSE)
                                        )
                                    }
                                }
                            }
                        })
                    }
                }
            } catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                throw RouterApiTimeout()
            }
            currentCoroutineContext().ensureActive()
            check(!closed.get())
            requireTransportCurrent()
            return result
        } finally { bytes.fill(0) }
    }

    companion object {
        fun forWifi(connection: RouterWifiConnection, identity: RouterTlsIdentity): RouterPanelApi {
            require(connection.endpoint == identity.endpoint)
            return forBoundConnection(
                identity,
                connection.socketFactory,
                connection::requireCurrent,
                homeVpnBound = false
            )
        }

        fun forDiscoveryWifi(connection: RouterWifiConnection, identity: RouterTlsIdentity): RouterPanelApi {
            require(connection.endpoint == identity.endpoint)
            return forBoundConnection(
                identity,
                connection.socketFactory,
                connection::requireCurrent,
                homeVpnBound = false,
                discovery = true
            )
        }

        fun forHomeVpn(connection: RouterHomeVpnConnection, identity: RouterTlsIdentity): RouterPanelApi {
            require(connection.endpoint == identity.endpoint)
            return forBoundConnection(
                identity,
                connection.socketFactory,
                connection::requireCurrent,
                homeVpnBound = true
            )
        }

        private fun forBoundConnection(
            identity: RouterTlsIdentity,
            sockets: javax.net.SocketFactory,
            requireCurrent: () -> Unit,
            homeVpnBound: Boolean,
            discovery: Boolean = false
        ): RouterPanelApi {
            requireCurrent()
            val trust = RouterPinnedTls(identity)
            val ownedSockets = RouterOwnedSocketFactory(sockets)
            val client = OkHttpClient.Builder().socketFactory(ownedSockets)
                .sslSocketFactory(trust.socketFactory, trust)
                .hostnameVerifier { hostname, _ -> hostname == identity.endpoint.address }
                .dns(
                    Dns { hostname ->
                        if (hostname != identity.endpoint.address) throw UnknownHostException()
                        listOf(identity.endpoint.socketAddress().address)
                    }
                ).proxy(
                    Proxy.NO_PROXY
                ).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectionSpecs(
                    listOf(ConnectionSpec.MODERN_TLS)
                ).connectTimeout(if (discovery) 2 else 15, TimeUnit.SECONDS)
                .readTimeout(if (discovery) 3 else 20, TimeUnit.SECONDS)
                .writeTimeout(if (discovery) 3 else 20, TimeUnit.SECONDS)
                .callTimeout(if (discovery) 4 else 30, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    requireCurrent()
                    chain.proceed(chain.request())
                }
                .addNetworkInterceptor { chain ->
                    requireCurrent()
                    chain.proceed(chain.request())
                }.build()
            return RouterPanelApi(identity, client, closeTransport = {
                ownedSockets.closeOwnedOnIo()
                client.dispatcher.cancelAll()
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
            }, invalidateTransport = ownedSockets::invalidate).also {
                it.homeVpnBound = homeVpnBound
                it.transportCheck = requireCurrent
            }
        }
    }

    override fun close() { if (closed.compareAndSet(false, true)) cleanup.close() }
    suspend fun closeAndAwait() {
        close()
        cleanup.closeAndAwait()
    }
}

private fun requirePin(pin: CharArray) { require(validRouterPin(pin)) }
private fun credential(
    pairing: RouterPairing
): String = pairing.credential.joinToString("") { "%02x".format(it.toInt() and 255) }

private fun validateUpdateRequest(action: RouterMobileAction, payload: JsonObject) {
    when (action) {
        RouterMobileAction.UPDATES_STATUS -> require(payload.keys == setOf("token"))
        RouterMobileAction.UPDATES_CHECK, RouterMobileAction.UPDATES_PLAN -> {
            require(payload.keys == setOf("token", "expectedRevision"))
            payload.engineNumber("expectedRevision")
        }
        RouterMobileAction.UPDATES_APPLY -> {
            require(payload.keys == setOf("token", "planId", "planSha256", "expectedRevision", "confirmed"))
            payload.updateId(
                "planId",
                "plan"
            )
            payload.engineHash("planSha256")
            payload.engineNumber("expectedRevision")
            require(payload.engineBoolean("confirmed"))
        }
        RouterMobileAction.UPDATES_JOB -> {
            require(payload.keys == setOf("token", "jobId"))
            payload.updateId("jobId", "job")
        }
        RouterMobileAction.UPDATES_SETTINGS -> {
            require(payload.keys == setOf("token", "expectedRevision", "autoUpdateEnabled"))
            payload.engineNumber("expectedRevision")
            payload.engineBoolean("autoUpdateEnabled")
        }
        else -> Unit
    }
}

private fun validateEngineRequest(action: RouterMobileAction, payload: JsonObject) {
    when (action) {
        RouterMobileAction.ENGINES_STATUS -> require(payload.keys == setOf("token"))
        RouterMobileAction.ENGINES_JOB -> {
            require(
                payload.keys == setOf("token", "jobId")
            )
            payload.engineId("jobId")
        }
        RouterMobileAction.ENGINES_PLAN -> {
            require(
                payload.keys == setOf("token", "operation", "engineIds", "storage", "expectedRevision", "catalogSha256")
            )
            payload.engineEnum<RouterEngineOperation>("operation")
            val names = engineStrings(payload["engineIds"], 12)
            require(names.isNotEmpty() && names.distinct().size == names.size)
            names.forEach(::engineProtocol)
            require(payload.engineText("storage") in setOf("AUTO", "FLASH", "RAM"))
            payload.engineNumber("expectedRevision")
            payload.engineHash("catalogSha256")
        }
        RouterMobileAction.ENGINES_APPLY -> {
            require(payload.keys == setOf("token", "planId", "planSha256", "expectedRevision", "confirmed"))
            payload.engineId("planId")
            payload.engineHash("planSha256")
            payload.engineNumber("expectedRevision")
            require(payload.engineBoolean("confirmed"))
        }
        else -> Unit
    }
}
