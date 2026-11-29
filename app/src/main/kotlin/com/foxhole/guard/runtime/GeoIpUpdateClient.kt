package com.foxhole.guard.runtime

import android.content.Context
import com.foxhole.core.network.RemoteHostResolver
import com.foxhole.core.network.ensurePublicHttpsUrl
import com.foxhole.core.network.requirePublicHttpsUrl
import com.foxhole.core.runtime.GeoIpDatabaseMetadata
import com.foxhole.core.runtime.GeoIpDatabaseStore
import com.foxhole.core.runtime.network.PublicRemoteDns
import com.foxhole.guard.BuildConfig
import com.foxhole.guard.core.data.executeCancellableResponse
import com.foxhole.guard.core.data.withBoundedRemoteFetchTimeouts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Instant

enum class GeoIpUpdateStatus {
    UPDATED,
    UP_TO_DATE,
    FAILED,
}

internal enum class GeoIpInstallDecision {
    INSTALL,
    UP_TO_DATE,
    ROLLBACK,
}

internal fun geoIpInstallDecision(
    incomingGeneratedAt: Instant,
    incomingVersion: String,
    installedGeneratedAt: Instant?,
    installedVersion: String?,
): GeoIpInstallDecision =
    when {
        installedGeneratedAt != null && incomingGeneratedAt.isBefore(installedGeneratedAt) ->
            GeoIpInstallDecision.ROLLBACK

        installedVersion != null && (incomingGeneratedAt == installedGeneratedAt || incomingVersion == installedVersion) ->
            GeoIpInstallDecision.UP_TO_DATE

        else -> GeoIpInstallDecision.INSTALL
    }

data class GeoIpUpdateResult(
    val status: GeoIpUpdateStatus,
    val metadata: GeoIpDatabaseMetadata? = null,
    val reason: String? = null,
    val failure: GeoIpFailure? = null,
)

@Serializable
private data class FoxholeGeoIpManifest(
    val schema: Int,
    val name: String,
    val format: String,
    @SerialName("generated_at") val generatedAt: String,
    val version: String,
    val artifacts: List<FoxholeGeoIpArtifact>,
    val compatibility: FoxholeGeoIpCompatibility,
)

@Serializable
private data class FoxholeGeoIpArtifact(
    val file: String,
    val size: Long,
    val sha256: String,
)

@Serializable
private data class FoxholeGeoIpCompatibility(
    @SerialName("min_app_version") val minAppVersion: String,
)

class GeoIpUpdateClient(
    context: Context,
    private val httpClient: OkHttpClient,
    private val json: Json,
    private val resolver: RemoteHostResolver? = null,

    private val manifestUrl: () -> String = { FOXHOLE_GEOIP_MANIFEST_URL },
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
    private val now: () -> Instant = Instant::now,
) {
    private val appContext = context.applicationContext

    private val installedStamp = File(appContext.filesDir, INSTALLED_STAMP_FILE)

    suspend fun checkForUpdate(store: GeoIpDatabaseStore): Boolean? =
        withContext(Dispatchers.IO) {
            runCatching {
                val (_, manifest) = guardedClient().fetchVerifiedManifest(manifestUrl().asPublicHttpsUrl())
                manifest.decide(store) == GeoIpInstallDecision.INSTALL
            }.getOrElse { if (it is CancellationException || it is Error) throw it else null }
        }

    private fun FoxholeGeoIpManifest.decide(store: GeoIpDatabaseStore): GeoIpInstallDecision =
        geoIpInstallDecision(
            incomingGeneratedAt = Instant.parse(generatedAt),
            incomingVersion = version,
            installedGeneratedAt = installedGeneratedAt(),
            installedVersion = store.readMetadata()?.version?.takeIf {
                store.installedSizesMatch(
                    artifactNamed(EXPECTED_IPV4_FILE).size,
                    artifactNamed(EXPECTED_IPV6_FILE).size
                )
            },
        )

    suspend fun update(
        store: GeoIpDatabaseStore,
        onPhase: (RemoteUpdatePhase) -> Unit = {},
        onProgress: (RemoteDownloadProgress) -> Unit = {},
    ): GeoIpUpdateResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val client = guardedClient()
                onPhase(RemoteUpdatePhase.CHECKING)
                val (manifestUrl, manifest) = client.fetchVerifiedManifest(manifestUrl().asPublicHttpsUrl())
                when (manifest.decide(store)) {
                    GeoIpInstallDecision.UP_TO_DATE ->
                        return@runCatching GeoIpUpdateResult(status = GeoIpUpdateStatus.UP_TO_DATE)

                    GeoIpInstallDecision.ROLLBACK ->
                        throw GeoIpFailureException(GeoIpFailure.MANIFEST, "GeoIP feed rollback refused")

                    GeoIpInstallDecision.INSTALL -> Unit
                }
                val ipv4 = manifest.artifactNamed(EXPECTED_IPV4_FILE)
                val ipv6 = manifest.artifactNamed(EXPECTED_IPV6_FILE)
                onPhase(RemoteUpdatePhase.DOWNLOADING)
                val totalBytes = ipv4.size + ipv6.size
                val ipv4File =
                    client.downloadVerified(manifestUrl, ipv4, "geoip ipv4 ranges") { downloaded ->
                        onProgress(RemoteDownloadProgress(downloaded, totalBytes))
                    }
                val ipv6File =
                    runCatching {
                        client.downloadVerified(manifestUrl, ipv6, "geoip ipv6 ranges") { downloaded ->
                            onProgress(RemoteDownloadProgress(ipv4.size + downloaded, totalBytes))
                        }
                    }
                        .onFailure { ipv4File.delete() }
                        .getOrThrow()
                onPhase(RemoteUpdatePhase.VERIFYING)
                val metadata =
                    try {
                        val coroutine = currentCoroutineContext()
                        try {
                            store.install(
                                version = manifest.version,
                                sourceRepo = SOURCE_REPO,
                                license = SOURCE_LICENSE,
                                ipv4File = ipv4File,
                                ipv6File = ipv6File,
                                checkCancelled = { coroutine.ensureActive() },
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            throw GeoIpFailureException(GeoIpFailure.INSTALL, "GeoIP installation failed", failure)
                        }
                    } finally {
                        ipv4File.delete()
                        ipv6File.delete()
                    }
                recordInstalledGeneratedAt(manifest.generatedAt)
                GeoIpUpdateResult(status = GeoIpUpdateStatus.UPDATED, metadata = metadata)
            }.getOrElse { error ->
                if (error is CancellationException || error is Error) throw error
                val safe = error as? GeoIpFailureException
                GeoIpUpdateResult(
                    status = GeoIpUpdateStatus.FAILED,
                    reason = safe?.message ?: "GeoIP transport failed (${error.javaClass.simpleName})",
                    failure = safe?.kind ?: GeoIpFailure.NETWORK
                )
            }
        }

    /** Manifest + detached signature, verified against the pinned FoxHole DB key, then validated. */
    private suspend fun OkHttpClient.fetchVerifiedManifest(start: HttpUrl): Pair<HttpUrl, FoxholeGeoIpManifest> {
        val signed = readVerifiedGeoIpPair { revalidate ->
            val manifest =
                getGeo(
                    start,
                    "manifest",
                    revalidate
                ) { url, body -> url to body.boundedMetadata(MAX_PACKAGE_BYTES, GeoIpFailure.MANIFEST) }
            val signature =
                getGeo(
                    manifest.first.signatureUrl(),
                    "signature",
                    revalidate
                ) { _, body -> body.boundedMetadata(MAX_SIGNATURE_BYTES, GeoIpFailure.SIGNATURE) }
            GeoIpSignedDocument(manifest.first, manifest.second, signature)
        }
        val manifest = try {
            json.decodeFromString<FoxholeGeoIpManifest>(
                signed.bytes.toString(Charsets.UTF_8)
            ).also { it.requireValid() }
        } catch (failure: IllegalArgumentException) {
            throw GeoIpFailureException(GeoIpFailure.MANIFEST, "Invalid signed GeoIP metadata", failure)
        }
        return signed.url to manifest
    }

    private fun ResponseBody.boundedMetadata(limit: Long, failure: GeoIpFailure): ByteArray =
        try { readBytesCapped(limit) } catch (
            problem: IllegalArgumentException
        ) { throw GeoIpFailureException(failure, "GeoIP response exceeds its size limit", problem) } catch (
            problem: IllegalStateException
        ) { throw GeoIpFailureException(failure, "Invalid GeoIP response size", problem) }

    private fun FoxholeGeoIpManifest.requireValid() {
        require(schema == EXPECTED_MANIFEST_SCHEMA) { "unsupported geoip manifest schema" }
        require(name == EXPECTED_MANIFEST_NAME) { "unexpected geoip manifest name" }
        require(format == EXPECTED_ARTIFACT_FORMAT) { "unexpected geoip artifact format" }
        require(version.isNotBlank()) { "empty geoip source version" }
        require(compareAppVersions(currentVersionName, compatibility.minAppVersion) >= 0) {
            "app version is too old for the geoip feed"
        }
        requireFreshFoxholeDbManifest(generatedAt, "geoip", now())
        artifactNamed(EXPECTED_IPV4_FILE)
        artifactNamed(EXPECTED_IPV6_FILE)
    }

    private fun installedGeneratedAt(): Instant? =
        installedStamp
            .takeIf(File::isFile)
            ?.let { file -> runCatching(file::readText).getOrNull() }
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { stamp -> runCatching { Instant.parse(stamp) }.getOrNull() }

    private fun recordInstalledGeneratedAt(generatedAt: String) {
        runCatching {
            val temporary = File(appContext.filesDir, "$INSTALLED_STAMP_FILE.tmp")
            temporary.writeText(generatedAt)
            if (!temporary.renameTo(installedStamp)) {
                temporary.delete()
            }
        }
    }

    private fun FoxholeGeoIpManifest.artifactNamed(file: String): FoxholeGeoIpArtifact {
        val artifact =
            requireNotNull(artifacts.firstOrNull { candidate -> candidate.file == file }) {
                "geoip manifest is missing $file"
            }
        require(artifact.size in MIN_DATABASE_BYTES..MAX_DATABASE_BYTES) { "unexpected size of $file" }
        require(artifact.sha256.isSha256Hex()) { "invalid sha256 of $file" }
        return artifact
    }

    private suspend fun OkHttpClient.downloadVerified(
        manifestUrl: HttpUrl,
        artifact: FoxholeGeoIpArtifact,
        label: String,
        onProgress: (Long) -> Unit,
    ): File {
        val url = requireNotNull(manifestUrl.resolve(artifact.file))
        val digest = MessageDigest.getInstance("SHA-256")
        val target = try { File.createTempFile("geoip-download", ".csv", appContext.cacheDir) } catch (
            failure: IOException
        ) { throw GeoIpFailureException(GeoIpFailure.INSTALL, "Cannot stage GeoIP file", failure) }
        var keep = false
        try {
            val count = DigestOutputStream(target.outputStream().buffered(), digest).use { output ->
                getGeo(url, label, false) { _, body ->
                    body.byteStream().use {
                        it.copyCappedTo(output, artifact.size, label, onProgress)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (count != artifact.size || actual != artifact.sha256) {
                throw GeoIpFailureException(GeoIpFailure.INTEGRITY, "GeoIP artifact size or SHA-256 differs")
            }
            keep = true
            return target
        } finally { if (!keep) target.delete() }
    }

    private fun guardedClient(): OkHttpClient =
        httpClient
            .withBoundedRemoteFetchTimeouts(
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
                callTimeoutMs = CALL_TIMEOUT_MS,
            ).newBuilder()
            .dns(PublicRemoteDns(httpClient.dns::lookup))
            .build()

    private fun String.asPublicHttpsUrl(): HttpUrl =
        ensurePublicHttpsUrl(resolveHost = true, resolver = resolver)

    private suspend fun <T : Any> OkHttpClient.getGeo(
        initial: HttpUrl,
        label: String,
        revalidate: Boolean,
        read: (HttpUrl, ResponseBody) -> T
    ): T {
        var url = initial
        repeat(6) {
            currentCoroutineContext().ensureActive()
            url.requirePublicHttpsUrl(resolveHost = true, resolver = resolver)
            val request = Request.Builder().url(url).apply {
                if (revalidate) cacheControl(CacheControl.FORCE_NETWORK)
            }.get().build()
            var next: HttpUrl? = null
            val result = executeCancellableResponse(request) { response ->
                if (response.isRedirect) {
                    next = validatedRedirect(response.header("Location")?.let(url::resolve), initial)
                    null
                } else {
                    if (!response.isSuccessful) {
                        throw GeoIpFailureException(
                            GeoIpFailure.NETWORK,
                            "GeoIP $label HTTP ${response.code}"
                        )
                    }
                    read(url, requireNotNull(response.body))
                }
            }
            if (result != null) return result
            url = requireNotNull(next)
        }
        throw IOException("Too many GeoIP redirects")
    }

    private fun validatedRedirect(destination: HttpUrl?, initial: HttpUrl): HttpUrl {
        val target = destination ?: throw IOException("Invalid GeoIP redirect")
        val sameOrigin = target.scheme == "https" && target.host == initial.host && target.port == initial.port
        if (!sameOrigin || target.username.isNotEmpty() || target.password.isNotEmpty()) {
            throw IOException("Invalid GeoIP redirect")
        }
        return target
    }

    private fun HttpUrl.signatureUrl(): HttpUrl = newBuilder().encodedPath("$encodedPath.sig").build()

    private fun InputStream.copyCappedTo(
        output: OutputStream,
        maxBytes: Long,
        label: String,
        onProgress: (Long) -> Unit,
    ): Long {
        var total = 0L
        val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
        while (true) {
            val read = read(buffer)
            if (read == -1) {
                break
            }
            total += read
            if (total > maxBytes) {
                throw GeoIpFailureException(GeoIpFailure.INTEGRITY, "$label exceeds signed size")
            }
            try { output.write(buffer, 0, read) } catch (
                failure: IOException
            ) { throw GeoIpFailureException(GeoIpFailure.INSTALL, "Cannot write GeoIP staging file", failure) }
            onProgress(total)
        }
        return total
    }

    companion object {
        const val SOURCE_REPO = "https://github.com/sapics/ip-location-db"
        const val SOURCE_LICENSE = "CC BY 4.0 (DB-IP Lite)"

        const val FOXHOLE_GEOIP_MANIFEST_URL = "$FOXHOLE_DB_PAGES_BASE_URL/geoip-manifest.json"
        private const val EXPECTED_MANIFEST_SCHEMA = 1
        private const val EXPECTED_MANIFEST_NAME = "foxhole-geoip"
        private const val EXPECTED_ARTIFACT_FORMAT = "dbip-country-csv"
        private const val EXPECTED_IPV4_FILE = "dbip-country-ipv4.csv"
        private const val EXPECTED_IPV6_FILE = "dbip-country-ipv6.csv"
        private const val INSTALLED_STAMP_FILE = "geoip-manifest.generated-at"
        private const val MAX_SIGNATURE_BYTES = MAX_FOXHOLE_DB_SIGNATURE_BYTES
        private const val MAX_PACKAGE_BYTES = 64L * 1024L
        private const val MAX_DATABASE_BYTES = 64L * 1024L * 1024L
        private const val MIN_DATABASE_BYTES = 1024L * 1024L
        private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 10_000L
        private const val READ_TIMEOUT_MS = 60_000L
        private const val CALL_TIMEOUT_MS = 180_000L
    }
}
