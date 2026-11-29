package com.foxhole.guard.runtime

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.foxhole.guard.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class AppUpdateApkVerifier(
    context: Context,
) {
    private val appContext = context.applicationContext

    fun verify(
        apk: File,
        manifest: AppUpdateManifest,
    ): Result<Unit> =
        runCatching {
            if (!apk.isFile || apk.length() !in 1..(256L * 1024 * 1024)) {
                throw AppUpdateVerificationException("downloaded package size is invalid")
            }
            verifyDigest(apk, manifest.apkSha256)
            val packageManager = appContext.packageManager
            val archive =
                packageManager.getPackageArchiveInfo(apk.absolutePath, SIGNING_FLAGS)
                    ?: throw AppUpdateVerificationException("downloaded file is not a readable package")
            if (archive.packageName != appContext.packageName) {
                throw AppUpdateVerificationException(
                    "package ${archive.packageName} is not ${appContext.packageName}",
                )
            }
            val archiveVersionCode = archive.longVersionCodeCompat()
            if (archiveVersionCode != manifest.versionCode) {
                throw AppUpdateVerificationException(
                    "version $archiveVersionCode does not match the announced ${manifest.versionCode}",
                )
            }
            val installed = packageManager.getPackageInfo(appContext.packageName, SIGNING_FLAGS)
            verifyBaseVersion(archive, archiveVersionCode, installed, manifest)
            verifyNativeProfile(apk)
            if (!appUpdateSignersMatch(installed.signerDigests(), archive.signerDigests())) {
                throw AppUpdateVerificationException("signing certificate differs from the installed app")
            }
        }

    private fun verifyDigest(apk: File, expected: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        if (!digest.digest().joinToString("") { "%02x".format(it) }.equals(expected, ignoreCase = true)) {
            throw AppUpdateVerificationException("downloaded package digest differs from the manifest")
        }
    }

    private fun verifyNativeProfile(apk: File) {
        val installedPaths = listOf(appContext.applicationInfo.sourceDir) + appContext.applicationInfo.splitSourceDirs.orEmpty()
        val installedAbis = installedPaths.flatMap { appUpdateApkNativeLibraries(File(it)).keys }.toSet()
        val supportedAbis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        val runningAbi = appUpdateRunningAbi(installedAbis, supportedAbis.toList())
        if (!appUpdateNativeProfileCompatible(
                runningAbi,
                appUpdateApkNativeLibraries(apk),
                BuildConfig.UPDATE_MANIFEST_ASSET == AppUpdateClient.ARMV7_MANIFEST_ASSET_NAME,
            )
        ) {
            throw AppUpdateVerificationException("native ABI profile differs from the installed build")
        }
    }

    private fun verifyBaseVersion(archive: PackageInfo, archiveVersionCode: Long, installed: PackageInfo, manifest: AppUpdateManifest) {
        val newerVersion = archiveVersionCode > installed.longVersionCodeCompat() && archive.versionName == manifest.versionName
        if (!newerVersion ||
            archive.applicationInfo?.minSdkVersion?.let { it > Build.VERSION.SDK_INT } != false ||
            !archive.splitNames.isNullOrEmpty()
        ) {
            throw AppUpdateVerificationException("downloaded package is not a compatible newer base package")
        }
    }

    private fun PackageInfo.longVersionCodeCompat(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            longVersionCode
        } else {
            @Suppress("DEPRECATION")
            versionCode.toLong()
        }

    private fun PackageInfo.signerDigests(): Set<String> {
        val signatures =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                signatures
            }
        return signatures.orEmpty().filterNotNull().mapTo(mutableSetOf()) { signature ->
            signature.toByteArray().sha256HexDigest()
        }
    }

    private companion object {
        val SIGNING_FLAGS: Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
    }
}

class AppUpdateVerificationException(
    message: String,
) : Exception(message)

internal fun appUpdateSignersMatch(
    installed: Set<String>,
    candidate: Set<String>,
): Boolean = installed == setOf(AppUpdatePolicy.RELEASE_CERT_SHA256) && installed == candidate

internal val appUpdateRequiredNativeLibraries = setOf(
    "libfoxhole_native.so",
    "libfoxhole_sentinel_yara.so",
    "libi2pd.so",
    "liblyrebird.so",
    "libconjure_client.so",
)

internal fun appUpdateRunningAbi(installedAbis: Set<String>, supportedAbis: List<String>): String? =
    supportedAbis.firstOrNull(installedAbis::contains)

internal fun appUpdateNativeProfileCompatible(
    runningAbi: String?,
    candidate: Map<String, Set<String>>,
    armv7: Boolean,
): Boolean {
    val allowed = if (armv7) setOf("armeabi-v7a") else setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
    return runningAbi != null && runningAbi in allowed && runningAbi in candidate && candidate.keys.all(allowed::contains) &&
        candidate.values.all { it.containsAll(appUpdateRequiredNativeLibraries) }
}

internal fun appUpdateApkNativeLibraries(apk: File): Map<String, Set<String>> = ZipFile(apk).use { zip ->
    if (zip.size() > 50_000) throw AppUpdateVerificationException("APK inventory is oversized")
    val result = linkedMapOf<String, MutableSet<String>>()
    var nativeEntries = 0
    zip.entries().asSequence().forEach { entry ->
        if (entry.name.length > 512) throw AppUpdateVerificationException("APK entry name is oversized")
        if (!entry.name.startsWith("lib/") || !entry.name.removeSuffix("/").endsWith(".so")) return@forEach
        nativeEntries++
        if (nativeEntries > 256 || entry.isDirectory || entry.size < 20) {
            throw AppUpdateVerificationException("invalid native library entry")
        }
        val parts = entry.checkedNativePath()
        zip.verifyEntryAbi(entry, parts[1])
        if (!result.getOrPut(parts[1]) { linkedSetOf() }.add(parts[2])) {
            throw AppUpdateVerificationException("duplicate native library")
        }
    }
    result
}

private fun ZipEntry.checkedNativePath(): List<String> {
    val parts = name.split('/')
    val validSegments = parts.size == 3 && parts.none { it.isEmpty() || it == "." || it == ".." }
    if (!validSegments || name.any { it in "\\:" || it.isISOControl() }) {
        throw AppUpdateVerificationException("invalid native library path")
    }
    return parts
}

private fun ZipFile.verifyEntryAbi(entry: ZipEntry, abi: String) {
    val expected = expectedElfIdentity(abi)
    val header = ByteArray(20)
    var bytesRead = 0
    getInputStream(entry).use { stream ->
        while (bytesRead < header.size) {
            val count = stream.read(header, bytesRead, header.size - bytesRead)
            if (count <= 0) break
            bytesRead += count
        }
    }
    val machine = (header[18].toInt() and 255) or ((header[19].toInt() and 255) shl 8)
    val magic = hasElfSignature(bytesRead, header)
    val littleEndianElf = header[5].toInt() == 1 && header[6].toInt() == 1
    val matchesAbi = header[4].toInt() == expected.first && machine == expected.second
    if (!magic || !littleEndianElf || !matchesAbi) {
        throw AppUpdateVerificationException(
            "native ELF differs from its advertised ABI"
        )
    }
}

private fun expectedElfIdentity(abi: String): Pair<Int, Int> =
    when (abi) {
        "armeabi-v7a" -> 1 to 40
        "arm64-v8a" -> 2 to 183
        "x86" -> 1 to 3
        "x86_64" -> 2 to 62
        else -> throw AppUpdateVerificationException("unknown native ABI")
    }

private fun hasElfSignature(bytesRead: Int, header: ByteArray): Boolean =
    bytesRead == header.size && header[0] == 127.toByte() && header[1] == 'E'.code.toByte() &&
        header[2] == 'L'.code.toByte() && header[3] == 'F'.code.toByte()

internal fun ByteArray.sha256HexDigest(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { byte -> "%02x".format(byte) }
