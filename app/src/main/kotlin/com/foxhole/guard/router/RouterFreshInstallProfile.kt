package com.foxhole.guard.router

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class RouterFreshInstallProfile(val guardStagingBytes: Long) {
    fun account(
        snapshot: RouterInstalledPackageSnapshot,
        packages: List<JsonObject>,
        authentications: List<JsonObject>,
        mode: RouterStorageMode
    ): RouterFreshFlashAccounting {
        require(packages.size == authentications.size)
        return routerFreshFlashAccounting(
            snapshot,
            packages.map { item ->
                val auth = authentications.single { it.compactFile("file") == item.compactFile("file") }
                require(
                    auth.compactText("name") == item.compactText("name") && auth.compactText("version") == item.compactText("version") &&
                        auth.compactText("architecture") == item.compactText("arch")
                )
                RouterExtractionCandidate(
                    item.compactText("name"),
                    item.compactText("version"),
                    item.compactText("arch"),
                    auth.compactHash("packageIdentity"),
                    item.compactLong("installedBytes", 0L..2147483648L)
                )
            },
            mode
        )
    }

    companion object {
        fun parse(value: JsonObject): RouterFreshInstallProfile {
            value.compactExact(
                "schema", "kind", "requiredMode", "databaseFormat", "nativeApkVersion", "nativeApkPath",
                "nativeApkSha256", "guardStagingBytes", "configs", "hookDirectories"
            )
            require(
                value.compactLong("schema") == 1L && value.compactText("kind") == "fresh-flash-installed-delta-v1" &&
                    value.compactText("requiredMode") == "flash" && value.compactText("databaseFormat") == "apk-v3-q1-sha256-160" &&
                    value.compactText("nativeApkVersion") == "3.0.5" && value.compactText("nativeApkPath") in
                    setOf("/bin/apk", "/sbin/apk", "/usr/bin/apk", "/usr/sbin/apk")
            )
            value.compactHash("nativeApkSha256")
            val overhead = value.compactLong("guardStagingBytes", 6291456L..16777216L)
            val configs = value.compactObjects("configs", 2..2)
            require(configs.map { it.compactText("path") }.toSet() == setOf("/etc/apk/config", "/lib/apk/config"))
            for (entry in configs) {
                entry.compactExact("path", "sha256")
                require(entry["sha256"] == JsonNull || entry.compactHash("sha256").matches(COMPACT_HASH))
            }
            val directories = value.compactObjects("hookDirectories", 2..2)
            require(
                directories.map {
                    it.compactText("path")
                }.toSet() == setOf("/etc/apk/commit_hooks.d", "/lib/apk/commit_hooks.d")
            )
            val names = mutableSetOf<String>()
            for (directory in directories) {
                directory.compactExact("path", "present", "files")
                val files = directory.compactObjects("files", 0..32)
                require(directory.compactBoolean("present") || files.isEmpty())
                for (entry in files) {
                    entry.compactExact("name", "sha256", "mode")
                    val name = entry.compactFile("name")
                    require(name < "zzzz-foxhole-" && names.add(name) && entry.compactLong("mode") in setOf(448L, 493L))
                    entry.compactHash("sha256")
                }
            }
            return RouterFreshInstallProfile(overhead)
        }
    }
}

internal fun RouterFreshFlashAccounting.document(profileAsset: RouterInstallAsset, profile: RouterFreshInstallProfile): JsonObject = buildJsonObject {
    put("schema", 1)
    put("kind", "fresh-flash-installed-delta-v1")
    put("requiredMode", "flash")
    put(
        "profile",
        buildJsonObject {
            put("file", profileAsset.file)
            put("sha256", profileAsset.sha256)
        }
    )
    put(
        "installedDb",
        buildJsonObject {
            put("sha256", snapshotSha256)
            put("bytes", snapshotBytes)
            put("format", "apk-v3-q1-sha256-160")
        }
    )
    put("fullInstalledBytes", fullInstalledBytes)
    put("retainedInstalledBytes", retainedInstalledBytes)
    put("additionalInstalledBytes", additionalInstalledBytes)
    put("guardStagingBytes", profile.guardStagingBytes)
    put(
        "retainedPackages",
        JsonArray(
            retained.map { item ->
                buildJsonObject {
                    put("name", item.name)
                    put("version", item.version)
                    put("architecture", item.architecture)
                    put("nativeCid160", item.packageIdentity.take(40))
                    put("packageIdentity", item.packageIdentity)
                    put("installedBytes", item.installedBytes)
                }
            }
        )
    )
}
