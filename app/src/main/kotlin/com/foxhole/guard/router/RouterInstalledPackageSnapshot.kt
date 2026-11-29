package com.foxhole.guard.router

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64

private const val PACKAGE_FIELDS = "CPVASTULomtcDprqsfgFMRaZikI"
private val PACKAGE_NAME = Regex("[A-Za-z0-9.][A-Za-z0-9_.+-]{0,127}")
private val PACKAGE_VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._+~:-]{0,159}")
private val PACKAGE_ARCHITECTURE = Regex("[a-z0-9][a-z0-9_-]{0,63}")
private val PACKAGE_CONTENT_ID = Regex("Q1[A-Za-z0-9+/]{27}=")

internal data class RouterInstalledPackageIdentity(
    val name: String,
    val version: String,
    val architecture: String,
    val nativeCid160: String,
    val flags: String,
)

internal class RouterInstalledPackageSnapshot private constructor(
    val sha256: String,
    val bytes: Int,
    val packages: Map<String, RouterInstalledPackageIdentity>,
) {
    companion object {
        fun parse(raw: ByteArray): RouterInstalledPackageSnapshot {
            require(raw.size in 1..1_048_576)
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString()
            require('\u0000' !in text && '\r' !in text && text.endsWith("\n\n"))
            val records = text.removeSuffix("\n\n").split("\n\n")
            require(records.size in 1..4096 && records.none(String::isEmpty))
            val result = linkedMapOf<String, RouterInstalledPackageIdentity>()
            val cids = mutableSetOf<String>()
            for (record in records) {
                val item = parseInstalledPackage(record)
                require(cids.add(item.nativeCid160) && item.name !in result)
                result[item.name] = item
            }
            return RouterInstalledPackageSnapshot(routerReleaseSha256(raw), raw.size, result.toMap())
        }
    }
}

internal data class RouterExtractionCandidate(
    val name: String,
    val version: String,
    val architecture: String,
    val packageIdentity: String,
    val installedBytes: Long,
)

private fun parseInstalledPackage(record: String): RouterInstalledPackageIdentity {
    val fields = mutableMapOf<Char, String>()
    for (line in record.split('\n')) {
        require(line.length in 2..65536 && line[1] == ':' && line[0] in PACKAGE_FIELDS)
        if (line[0] in "PVACf") require(fields.put(line[0], line.substring(2)) == null)
    }
    val name = requireNotNull(fields['P'])
    val version = requireNotNull(fields['V'])
    val architecture = requireNotNull(fields['A'])
    val encoded = requireNotNull(fields['C'])
    val flags = fields['f'].orEmpty()
    require(
        name.matches(PACKAGE_NAME) &&
            version.matches(PACKAGE_VERSION) &&
            architecture.matches(PACKAGE_ARCHITECTURE)
    )
    require(
        encoded.matches(PACKAGE_CONTENT_ID) && flags.all { it in "Sfsx" } &&
            flags.toSet().size == flags.length
    )
    val decoded = Base64.getDecoder().decode(encoded.substring(2))
    require(decoded.size == 20 && Base64.getEncoder().encodeToString(decoded) == encoded.substring(2))
    val cid = decoded.joinToString("") { "%02x".format(it.toInt() and 255) }
    return RouterInstalledPackageIdentity(name, version, architecture, cid, flags)
}

internal data class RouterFreshFlashAccounting(
    val snapshotSha256: String,
    val snapshotBytes: Int,
    val fullInstalledBytes: Long,
    val retainedInstalledBytes: Long,
    val additionalInstalledBytes: Long,
    val retained: List<RouterExtractionCandidate>,
)

internal fun routerFreshFlashAccounting(
    snapshot: RouterInstalledPackageSnapshot,
    selected: List<RouterExtractionCandidate>,
    mode: RouterStorageMode
): RouterFreshFlashAccounting {
    require(
        mode == RouterStorageMode.FLASH && selected.size in 1..512 && selected.map {
            it.name
        }.distinct().size == selected.size
    )
    val identities = mutableSetOf<String>()
    var full = 0L
    var retainedBytes = 0L
    val retained = mutableListOf<RouterExtractionCandidate>()
    for (item in selected.sortedBy { it.name }) {
        require(item.packageIdentity.matches(Regex("[a-f0-9]{64}")) && item.installedBytes in 0L..2_147_483_648L)
        val cid = item.packageIdentity.take(40)
        require(identities.add(cid))
        require(snapshot.packages.values.none { it.nativeCid160 == cid && it.name != item.name })
        full = Math.addExact(full, item.installedBytes)
        val current = snapshot.packages[item.name] ?: continue
        // Q1 is native 160-bit storage; only S denotes a clean SHA256-160 installed record.
        require(current.flags == "S")
        if (current.version == item.version && current.architecture == item.architecture && current.nativeCid160 == cid) {
            retained += item
            retainedBytes = Math.addExact(retainedBytes, item.installedBytes)
        }
    }
    require(full in 0L..9_007_199_254_740_991L && retainedBytes <= full)
    return RouterFreshFlashAccounting(
        snapshot.sha256,
        snapshot.bytes,
        full,
        retainedBytes,
        full - retainedBytes,
        retained
    )
}
