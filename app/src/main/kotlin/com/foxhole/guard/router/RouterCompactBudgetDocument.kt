package com.foxhole.guard.router

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun composeRouterCompactBudget(
    platform: RouterCompactPlatform,
    system: RouterSystemInspection,
    selection: RouterInstallProtocolSelection,
    mode: RouterStorageMode,
    modules: List<RouterCompactClient>,
    server: JsonObject?,
    universe: JsonObject,
    manifest: Map<String, String>,
    accountingProfile: RouterFreshInstallProfile? = null,
): RouterCompactModeBudget {
    require(modules.map { it.protocol }.toSet() == selection.protocols)
    require(modules.size == selection.protocols.size)
    require(modules.all { it.storage == mode })
    require((server != null) == selection.includeServer)
    val graph = selectedPackages(universe, platform, modules, server)
    val repository = trustedRepositoryFiles(universe, graph.auth)
    val sizes = measurePackageSet(universe, manifest, graph, repository)
    verifySelectedPayloads(graph, repository, platform, modules, server, system)
    val allocation = runtimeAllocation(platform, modules, mode, server, universe, manifest)
    val flashReserve = universe.compactLong("flashReserveBytes", 16777216L..2147483648L)
    val ramReserve = universe.compactLong("ramReserveBytes", 16777216L..2147483648L)
    val accounting = accountingProfile?.let { profile ->
        profile.account(requireNotNull(system.installedPackages), graph.packages, graph.auth, mode)
    }
    val additional = accounting?.additionalInstalledBytes ?: sizes.installed
    val overhead = accountingProfile?.guardStagingBytes ?: 0L
    val staging = Math.addExact(
        Math.addExact(
            Math.addExact(
                Math.addExact(Math.multiplyExact(sizes.compressed, 2L), additional),
                allocation.volatileBytes
            ),
            Math.addExact(Math.multiplyExact(sizes.indexBytes, 2L), sizes.keyBytes)
        ),
        overhead
    )
    val requiredFlash = Math.addExact(additional, flashReserve)
    val requiredRam = Math.addExact(Math.addExact(staging, allocation.runtimeBytes), ramReserve)
    listOf(
        sizes.compressed,
        sizes.installed,
        allocation.volatileBytes,
        staging,
        allocation.runtimeBytes,
        requiredFlash,
        requiredRam
    ).forEach {
        require(it in 0L..9007199254740991L)
    }
    val memory = universe.compactObject("memoryEvidence")
    require(memory.compactLong("schema") == 1L)
    require(memory.compactText("type") == "conservative")
    require(memory.compactText("description").length in 1..4096)
    for ((key, wanted) in listOf(
        "provisional" to false,
        "acceptedForRelease" to true,
        "measured" to false
    )) if (key in memory) require(memory.compactBoolean(key) == wanted)
    val document = buildJsonObject {
        put("schema", if (accounting == null) 2 else 3)
        put("kind", if (accounting == null) "compact-selected-budget-v1" else "compact-selected-budget-v2")
        if (accounting != null) {
            put(
                "installAccounting",
                accounting.document(requireNotNull(platform.freshInstallAccounting), requireNotNull(accountingProfile))
            )
        }
        putSelectedPlatform(platform, mode, selection, modules, server)
        put("verification", universe.compactObject("verification"))
        put("packages", JsonArray(graph.packages))
        put("packageAuthentications", JsonArray(graph.auth))
        put("repositoryIndexes", JsonArray(repository.indexes))
        put("trustKeys", JsonArray(repository.keys))
        put("filesSha256", JsonObject(sizes.files))
        put("rootPackages", compactArray(graph.roots))
        put("repositoryIndexBytes", sizes.indexBytes)
        put("trustKeyBytes", sizes.keyBytes)
        put("volatile", JsonArray(allocation.binaries))
        put("platformPackages", buildJsonObject { put("kernel", system.kernelVersion) })
        put("compressedBytes", sizes.compressed)
        put("installedFlashBytes", sizes.installed)
        put("installedRamBytes", allocation.volatileBytes)
        put("dependencyInstalledBytes", sizes.installed - sizes.rootInstalled)
        put("stagingBytes", staging)
        put("runtimeMemoryBytes", allocation.runtimeBytes)
        put("flashReserveBytes", flashReserve)
        put("ramReserveBytes", ramReserve)
        put("requiredFlashBytes", requiredFlash)
        put("requiredRamBytes", requiredRam)
        put(
            "memoryEvidence",
            buildJsonObject {
                put("schema", 1)
                put("type", "conservative")
                put("description", memory.compactText("description"))
                put("runtimeMemoryBytes", allocation.runtimeBytes)
            }
        )
    }
    val verification = document.compactObject("verification")
    require(
        verification.compactBoolean("signatures") && verification.compactText("resolver") == "apk add --simulate --no-network"
    )
    verifyRouterCompactRepositoryAuthentication(
        document,
        graph.packages,
        manifest,
        platform.architecture,
        graph.rootNames
    )
    val identities = graph.packages.map {
        RouterPackageIdentity(
            it.compactText("name"),
            it.compactText("version"),
            it.compactFile("file"),
            it.compactHash("sha256")
        )
    }
    val binding =
        RouterCompactInstallBinding(platform, modules, server, routerReleaseSha256(document.toString().toByteArray()))
    return RouterCompactModeBudget(document, binding, identities)
}

private data class SelectedPackages(
    val byName: Map<String, JsonObject>,
    val roots: List<String>,
    val rootNames: Set<String>,
    val packages: List<JsonObject>,
    val auth: List<JsonObject>,
)

private data class TrustedRepositoryFiles(val indexes: List<JsonObject>, val keys: List<JsonObject>)

private data class PackageSizes(
    val compressed: Long,
    val installed: Long,
    val rootInstalled: Long,
    val indexBytes: Long,
    val keyBytes: Long,
    val files: Map<String, JsonElement>,
)

private data class RuntimeAllocation(val binaries: List<JsonObject>, val volatileBytes: Long, val runtimeBytes: Long)

private fun selectedPackages(universe: JsonObject, platform: RouterCompactPlatform, modules: List<RouterCompactClient>, server: JsonObject?): SelectedPackages {
    val all = universe.compactObjects("packages", 1..512)
    val byName = all.associateBy { item ->
        item.compactText("name").also {
            require(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.+-]{0,127}")))
        }
    }
    require(byName.size == all.size)
    val requires = universe.compactObject("requires")
    require(requires.keys == byName.keys)
    val edges = readDependencyGraph(requires, byName)
    val roots = listOf(platform.basePackage.name) + modules.map {
        it.packageName
    } + listOfNotNull(server?.compactText("name"))
    val selected = linkedSetOf<String>()
    val pending = java.util.ArrayDeque<String>()
    pending.add("kernel")
    roots.forEach { pending.add(it) }
    while (pending.isNotEmpty()) {
        val name = pending.removeFirst()
        if (!selected.add(name)) continue
        require(selected.size <= 512 && name in byName)
        edges.getValue(name).forEach { if (it !in selected) pending.add(it) }
    }
    val packages = all.filter { it.compactText("name") in selected }
    val own = roots.toSet()
    require(
        packages.none { item ->
            val name = item.compactText("name")
            name in setOf("foxcore-cli", "foxcore-cli-ram") ||
                ((name.startsWith("foxcore-engine-") || name in setOf("hysteria", "hysteria-server-ram")) && name !in own)
        }
    )
    val auth = universe.compactObjects("packageAuthentications", 1..512).also { require(it.size == all.size) }
        .filter { it.compactText("name") in selected }
    return SelectedPackages(byName, roots, own, packages, auth)
}

private fun readDependencyGraph(requires: JsonObject, byName: Map<String, JsonObject>): Map<String, List<String>> =
    requires.mapValues { (_, raw) ->
        val array = raw as? JsonArray ?: error("compact_dependencies")
        require(array.size <= 64)
        array.map { (it as? JsonPrimitive)?.takeIf { item -> item.isString }?.content ?: error("compact_dependency") }.also {
            require(it.distinct().size == it.size && it.all { name -> name in byName })
        }
    }

private fun trustedRepositoryFiles(universe: JsonObject, auth: List<JsonObject>): TrustedRepositoryFiles {
    val usedIndexes = auth.map { it.compactFile("indexFile") }.toSet()
    val indexes = universe.compactObjects("repositoryIndexes", 1..16).filter { it.compactFile("file") in usedIndexes }
    val usedKeys = indexes.flatMap { it.compactStrings("trustKeyFiles", 1..16) }.toSet()
    val keys = universe.compactObjects("trustKeys", 1..32).filter { it.compactFile("file") in usedKeys }
    return TrustedRepositoryFiles(indexes, keys)
}

private fun measurePackageSet(universe: JsonObject, manifest: Map<String, String>, graph: SelectedPackages, repository: TrustedRepositoryFiles): PackageSizes {
    val universeFiles = universe.compactObject("filesSha256")
    val files = linkedMapOf<String, JsonElement>()
    var compressed = 0L
    var installed = 0L
    var rootInstalled = 0L
    fun add(item: JsonObject) {
        val file = item.compactFile("file")
        val hash = item.compactHash("sha256")
        require(file !in files)
        require(
            (universeFiles[file] as? JsonPrimitive)?.takeIf {
                it.isString
            }?.content == hash
        )
        require(manifest[file] == hash)
        files[file] = JsonPrimitive(hash)
    }
    for (item in graph.packages) {
        add(item)
        require(item.compactFile("file").endsWith(".apk"))
        compressed = Math.addExact(compressed, item.compactLong("archiveBytes", 1L..536870912L))
        installed = Math.addExact(installed, item.compactLong("installedBytes", 0L..2147483648L))
        if (item.compactText("name") in graph.rootNames) rootInstalled = Math.addExact(rootInstalled, item.compactLong("installedBytes"))
    }
    var indexBytes = 0L
    var keyBytes = 0L
    for (item in repository.indexes) {
        add(item)
        indexBytes = Math.addExact(indexBytes, item.compactLong("bytes", 1L..8388608L))
    }
    for (item in repository.keys) {
        add(item)
        keyBytes = Math.addExact(keyBytes, item.compactLong("bytes", 1L..16384L))
    }
    return PackageSizes(compressed, installed, rootInstalled, indexBytes, keyBytes, files)
}

private fun verifySelectedPayloads(graph: SelectedPackages, repository: TrustedRepositoryFiles, platform: RouterCompactPlatform, modules: List<RouterCompactClient>, server: JsonObject?, system: RouterSystemInspection) {
    val kernel = requireNotNull(graph.byName["kernel"])
    require(system.kernelVersion != null && kernel.compactText("version") == system.kernelVersion)
    val base = requireNotNull(graph.byName[platform.basePackage.name])
    require(base.compactFile("file") == platform.basePackage.file)
    require(base.compactHash("sha256") == platform.basePackage.sha256)
    require(
        graph.auth.singleOrNull {
            it.compactFile("file") == platform.basePackage.file
        }?.compactHash("packageIdentity") == platform.basePackage.packageIdentity
    )
    for (client in modules) {
        val item = requireNotNull(graph.byName[client.packageName])
        val entry = client.entry
        require(item.compactFile("file") == client.packageFile)
        require(item.compactHash("sha256") == entry.compactHash("packageSha256"))
        require(item.compactText("version") == entry.compactText("packageVersion"))
        require(item.compactText("arch") == platform.architecture)
        require(item.compactLong("archiveBytes") == entry.compactLong("archiveBytes"))
        require(item.compactLong("installedBytes") == entry.compactLong("installedBytes"))
        val indexFile = requireNotNull(
            graph.auth.singleOrNull {
                it.compactFile("file") == client.packageFile
            }
        ).compactFile("indexFile")
        val index = requireNotNull(repository.indexes.singleOrNull { it.compactFile("file") == indexFile })
        require(index.compactText("role") == "foxhole")
        require(index.compactHash("sha256") == entry.compactHash("indexSha256"))
        require(index.compactLong("bytes") == entry.compactLong("indexBytes"))
        require(index.compactText("sourceUrl") == entry.compactText("indexUrl"))
    }
    if (server != null) {
        require(
            graph.byName[server.compactText("name")]?.let {
                it.compactFile("file") == server.compactFile("file") && it.compactHash("sha256") == server.compactHash("sha256")
            } == true
        )
    }
}

private fun runtimeAllocation(platform: RouterCompactPlatform, modules: List<RouterCompactClient>, mode: RouterStorageMode, server: JsonObject?, universe: JsonObject, manifest: Map<String, String>): RuntimeAllocation {
    val volatile = mutableListOf<JsonObject>()
    var volatileBytes = 0L
    var runtime = modules.maxOf { it.entry.compactLong("runtimeMemoryBytes") }
    for (client in modules) if (mode == RouterStorageMode.RAM) {
        val file = "engine-${client.protocol.canonical}-${platform.architecture}-${client.entry.compactHash(
            "binarySha256"
        )}.bin"
        require(manifest[file] == client.entry.compactHash("binarySha256"))
        val bytes = client.entry.compactLong("binaryBytes")
        volatileBytes = Math.addExact(volatileBytes, bytes)
        volatile += buildJsonObject {
            put("id", client.protocol.canonical)
            put("file", file)
            put("sha256", client.entry.compactHash("binarySha256"))
            put("bytes", bytes)
        }
    }
    runtime = Math.addExact(runtime, universe.compactLong("baseRuntimeMemoryBytes", 1L..2147483648L))
    if (server != null) {
        runtime = Math.addExact(runtime, server.compactLong("runtimeMemoryBytes"))
        if (mode == RouterStorageMode.RAM) {
            val bytes = server.compactLong("binaryBytes")
            volatileBytes = Math.addExact(volatileBytes, bytes)
            volatile += buildJsonObject {
                put("id", "server")
                put("file", server.compactFile("volatileFile"))
                put("sha256", server.compactHash("binarySha256"))
                put("bytes", bytes)
            }
        }
    }
    return RuntimeAllocation(volatile, volatileBytes, runtime)
}

private fun JsonObjectBuilder.putSelectedPlatform(
    platform: RouterCompactPlatform,
    mode: RouterStorageMode,
    selection: RouterInstallProtocolSelection,
    modules: List<RouterCompactClient>,
    server: JsonObject?,
) {
    put("architecture", platform.architecture)
    put("mode", mode.name.lowercase())
    put("supportedTargets", compactArray(platform.supportedTargets))
    put("supportedOpenWrt", compactArray(platform.supportedOpenWrt))
    put(
        "protocols",
        compactArray(
            selection.protocols.map {
                it.canonical
            }.sorted()
        )
    )
    put("includeServer", selection.includeServer)
    put("modules", JsonArray(modules.map(::compactClientJson)))
    put("server", server ?: JsonNull)
    put(
        "basePackage",
        buildJsonObject {
            put("name", platform.basePackage.name)
            put("file", platform.basePackage.file)
            put("sha256", platform.basePackage.sha256)
            put("packageIdentity", platform.basePackage.packageIdentity)
        }
    )
    put("engineCatalogSha256", platform.engineCatalog.sha256)
}
