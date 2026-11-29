package com.foxhole.core.runtime

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream

@Serializable
data class GeoIpDatabaseMetadata(
    val version: String,
    @SerialName("source_repo") val sourceRepo: String,
    val license: String,
    @SerialName("downloaded_at_ms") val downloadedAtMs: Long,
    @SerialName("ipv4_ranges") val ipv4Ranges: Int,
    @SerialName("ipv6_ranges") val ipv6Ranges: Int,
)

data class GeoIpDatabaseInfo(

    val installed: GeoIpDatabaseMetadata?,

    val bundledLabel: String?,

    val lastCheckedAtMs: Long? = null,
)

class GeoIpDatabaseStore(
    context: Context,
    private val json: Json,
    private val nowProvider: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext

    fun currentInfo(): GeoIpDatabaseInfo =
        GeoIpDatabaseInfo(
            installed = readMetadata(),
            bundledLabel = bundledDatabaseLabel(),
            lastCheckedAtMs = readLastCheckedAtMs(),
        )

    fun markChecked(timestampMs: Long = nowProvider()) {
        runCatching {
            checkStateFile().writeText(timestampMs.toString())
        }
    }

    fun readLastCheckedAtMs(): Long? =
        runCatching {
            checkStateFile()
                .takeIf(File::isFile)
                ?.readText()
                ?.trim()
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
        }.getOrNull()

    private fun checkStateFile(): File = File(appContext.filesDir, CHECK_STATE_FILE_NAME)

    fun readMetadata(): GeoIpDatabaseMetadata? =
        runCatching {
            metadataFile()
                .takeIf(File::isFile)
                ?.readText()
                ?.let { content -> json.decodeFromString<GeoIpDatabaseMetadata>(content) }
        }.getOrNull()
            ?.takeIf { metadata ->
                TorGeoIpCountryResolver.overrideIpv4File(appContext).isFile &&
                    TorGeoIpCountryResolver.overrideIpv6File(appContext).isFile
            }

    fun installedSizesMatch(ipv4Bytes: Long, ipv6Bytes: Long): Boolean {
        val directory = TorGeoIpCountryResolver.overrideDirectory(appContext)
        return File(directory, TorGeoIpCountryResolver.OVERRIDE_IPV4_FILE_NAME).let { it.isFile && it.length() == ipv4Bytes } &&
            File(directory, TorGeoIpCountryResolver.OVERRIDE_IPV6_FILE_NAME).let { it.isFile && it.length() == ipv6Bytes }
    }

    @JvmOverloads
    fun install(
        version: String,
        sourceRepo: String,
        license: String,
        ipv4File: File,
        ipv6File: File,
        checkCancelled: () -> Unit = {},
    ): GeoIpDatabaseMetadata {
        val ipv4Count = ipv4File.countValidRanges(
            checkCancelled
        ) { line -> TorGeoIpCountryResolver.parseIpv4Range(line) != null }
        require(ipv4Count >= MIN_RANGES_PER_FAMILY) { "ipv4 database too small: $ipv4Count ranges" }
        val ipv6Count = ipv6File.countValidRanges(
            checkCancelled
        ) { line -> TorGeoIpCountryResolver.parseIpv6Range(line) != null }
        require(ipv6Count >= MIN_RANGES_PER_FAMILY) { "ipv6 database too small: $ipv6Count ranges" }
        checkCancelled()
        val metadata =
            GeoIpDatabaseMetadata(
                version = version,
                sourceRepo = sourceRepo,
                license = license,
                downloadedAtMs = nowProvider(),
                ipv4Ranges = ipv4Count,
                ipv6Ranges = ipv6Count,
            )
        GeoIpInstallDirectory(appContext.filesDir).publish(checkCancelled) { staged ->
            moveInto(ipv4File, File(staged, TorGeoIpCountryResolver.OVERRIDE_IPV4_FILE_NAME))
            moveInto(ipv6File, File(staged, TorGeoIpCountryResolver.OVERRIDE_IPV6_FILE_NAME))
            File(
                staged,
                METADATA_FILE_NAME
            ).writeText(json.encodeToString(GeoIpDatabaseMetadata.serializer(), metadata))
        }
        TorGeoIpCountryResolver.invalidateShared()
        return metadata
    }

    fun clearOverride(): Boolean {
        val removed = GeoIpInstallDirectory(appContext.filesDir).clear()
        TorGeoIpCountryResolver.invalidateShared()
        return removed
    }

    private fun metadataFile(): File =
        File(TorGeoIpCountryResolver.overrideDirectory(appContext), METADATA_FILE_NAME)

    private fun bundledDatabaseLabel(): String? =
        runCatching {
            BUNDLED_ASSET_CANDIDATES.firstNotNullOfOrNull { assetPath ->
                runCatching { appContext.assets.open(assetPath).use(InputStream::readHeaderLabel) }.getOrNull()
            }
        }.getOrNull()

    private fun moveInto(
        source: File,
        target: File,
    ) {
        target.parentFile?.mkdirs()
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }

    private fun File.countValidRanges(checkCancelled: () -> Unit, isValid: (String) -> Boolean): Int {
        var count = 0
        var lines = 0
        bufferedReader().use { reader ->
            reader.forEachLine { line ->
                if (lines++ % 1024 == 0) checkCancelled()
                if (isValid(line)) {
                    count += 1
                }
            }
        }
        return count
    }

    companion object {
        const val METADATA_FILE_NAME = "geoip-meta.json"
        const val CHECK_STATE_FILE_NAME = "geoip-last-check"
        const val MIN_RANGES_PER_FAMILY = 50_000

        private val BUNDLED_ASSET_CANDIDATES =
            listOf(
                "geoip/geoip",
            )
    }
}

@Suppress("LoopWithTooManyJumpStatements")
private fun InputStream.readHeaderLabel(): String? {
    var generated: String? = null
    var vendor: String? = null
    bufferedReader().useLines { lines ->
        for (line in lines.take(MAX_HEADER_LINES)) {
            if (!line.startsWith("#")) {
                break
            }
            val content = line.trimStart('#').trim()
            when {
                content.startsWith("Generated:") -> generated = content.removePrefix("Generated:").trim()
                content.startsWith("Vendor:") -> vendor = content.removePrefix("Vendor:").trim()
            }
            if (generated != null && vendor != null) {
                break
            }
        }
    }
    val vendorLabel = vendor ?: return null
    return generated?.let { date -> "$vendorLabel · $date" } ?: vendorLabel
}

private const val MAX_HEADER_LINES = 40
