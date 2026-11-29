package com.foxhole.guard.router

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class RouterCompactModeBudget(
    val document: JsonObject,
    val binding: RouterCompactInstallBinding,
    val packages: List<RouterPackageIdentity>,
) {
    fun resources(backupBytes: Long): RouterInstallBudget {
        require(backupBytes in 0L..536870912L)
        val flash = document.compactLong("requiredFlashBytes")
        val ram = Math.addExact(document.compactLong("requiredRamBytes"), backupBytes)
        require(ram <= 9007199254740991L)
        return RouterInstallBudget(flash, flash, ram, ram)
    }
}
internal data class RouterCompactPayload(val modes: Map<RouterStorageMode, RouterCompactModeBudget>)

internal suspend fun routerCompactPayload(
    platform: RouterCompactPlatform,
    system: RouterSystemInspection,
    selection: RouterInstallProtocolSelection,
    manifest: Map<String, String>,
    read: suspend (RouterInstallAsset, Int) -> ByteArray,
): RouterCompactPayload {
    require(platform.architecture == system.platform.architecture)
    require(system.platform.target in platform.supportedTargets)
    require(system.openWrtVersion in platform.supportedOpenWrt)
    require(system.compactBackupBytes != null)
    verifyFactoryInventory(platform, system, selection, manifest, read)
    val accounting = platform.freshInstallAccounting?.let { asset ->
        require(manifest[asset.file] == asset.sha256)
        RouterFreshInstallProfile.parse(routerCompactDocument(read(asset, 65536), 65536))
    }
    val modes = platform.modes(selection.protocols, selection.includeServer).filter {
        accounting == null || it == RouterStorageMode.FLASH
    }.toSet()
    require(modes.isNotEmpty())
    val universe = routerCompactDocument(read(platform.packageUniverse, 2097152), 2097152)
    universe.compactExact(
        "schema", "kind", "architecture", "supportedTargets", "supportedOpenWrt", "verification", "packages",
        "packageAuthentications", "repositoryIndexes", "trustKeys", "filesSha256", "requires", "server", "baseRuntimeMemoryBytes",
        "flashReserveBytes", "ramReserveBytes", "memoryEvidence"
    )
    require(universe.compactLong("schema") == 2L)
    require(universe.compactText("kind") == "compact-package-universe-v1")
    require(universe.compactText("architecture") == platform.architecture)
    require(universe.compactStrings("supportedTargets", 1..1) == platform.supportedTargets.toList())
    require(universe.compactStrings("supportedOpenWrt", 1..32) == platform.supportedOpenWrt.toList())
    val catalog = routerCompactDocument(read(platform.engineCatalog, 524288), 524288)
    catalog.compactExact("schema", "entries")
    require(catalog.compactLong("schema") == 1L)
    val published = catalog.compactObjects("entries", 0..72).filter {
        it.compactText("architecture") == platform.architecture
    }
    require(published.size == platform.clients.size)
    for (client in platform.clients) {
        require(
            published.singleOrNull {
                it.compactText("id") == client.protocol.canonical && it.compactText("storage") == client.storage.name
            } == client.entry
        )
    }
    val documents = mutableMapOf<RouterInstallAsset, JsonObject>()
    for (client in platform.clients.filter { it.protocol in selection.protocols }) {
        for (asset in listOf(client.producer, client.capabilities, client.slotManifest)) {
            if (asset !in documents) documents[asset] = routerCompactDocument(read(asset, 131072), 131072)
        }
        verifyRouterCompactProducer(
            client,
            documents.getValue(client.producer),
            documents.getValue(client.capabilities),
            documents.getValue(client.slotManifest),
            platform.architecture
        )
    }
    // Incoming Go server metadata is never requested for an ordinary client-only installation.
    val serverProducer = if (selection.includeServer) {
        val asset = requireNotNull(platform.server).producer
        routerCompactDocument(read(asset, 131072), 131072)
    } else {
        null
    }
    return RouterCompactPayload(
        modes.associateWith { mode ->
            val modules = platform.clients.filter {
                it.protocol in selection.protocols && it.storage == mode
            }.sortedBy { it.protocol.canonical }
            val server = if (selection.includeServer) {
                verifyRouterCompactServer(
                    platform,
                    universe,
                    mode,
                    requireNotNull(serverProducer),
                    manifest
                )
            } else {
                null
            }
            composeRouterCompactBudget(platform, system, selection, mode, modules, server, universe, manifest, accounting)
        }
    )
}

internal fun verifyRouterCompactProducer(
    client: RouterCompactClient,
    producer: JsonObject,
    caps: JsonObject,
    slot: JsonObject,
    architecture: String
) {
    val target = if (architecture == "x86_64") "x86_64-unknown-linux-musl" else "aarch64-unknown-linux-musl"
    val entry = client.entry
    require(producer.compactLong("schema") == 1L)
    require(producer.compactLong("exitCode") == 0L)
    require(producer.compactText("target") == target)
    require(producer.compactHash("binarySha256") == entry.compactHash("binarySha256"))
    require(producer.compactHash("sourceSha256").matches(COMPACT_HASH))
    require(producer.compactText("sourceCommit") == entry.compactText("sourceCommit"))
    require(producer.compactText("coreVersion") == entry.compactText("version"))
    require(producer.compactStrings("protocols", 1..1) == listOf(client.protocol.canonical))
    require(caps.compactLong("schema_version") == 1L)
    require(caps.compactLong("router_contract_version") == 1L)
    require(caps.compactText("platform") == "linux")
    require(caps.compactText("core_version") == producer.compactText("coreVersion"))
    require(caps.compactStrings("protocols", 1..1) == listOf(client.protocol.canonical))
    require(slot.compactLong("schema") == 1L)
    for (field in listOf(
        "id", "storage", "version", "architecture", "binarySha256", "executableSha256", "producerSha256", "capabilitiesSha256",
        "legalProvenanceSha256", "sourceCommit", "binaryBytes", "runtimeMemoryBytes", "reserveBytes"
    )) require(slot[field] == entry[field])
}

internal fun verifyRouterCompactServer(
    platform: RouterCompactPlatform,
    universe: JsonObject,
    mode: RouterStorageMode,
    producer: JsonObject,
    manifest: Map<String, String>
): JsonObject {
    val declared = requireNotNull(platform.server?.modes?.get(mode))
    val server = universe.compactObject("server").compactObject(mode.name.lowercase())
    val fields = setOf("name", "file", "sha256", "producerSha256", "binarySha256", "executableSha256", "runtimeMemoryBytes", "securityReceiptSha256") +
        if (mode == RouterStorageMode.RAM) setOf("volatileFile", "binaryBytes") else emptySet()
    server.compactExact(fields)
    require(server.compactText("name") == declared.name)
    require(server.compactFile("file") == declared.file)
    require(server.compactHash("sha256") == declared.sha256)
    require(server.compactHash("producerSha256") == platform.server?.producer?.sha256)
    server.compactLong("runtimeMemoryBytes", 1L..2147483648L)
    val target = if (platform.architecture == "x86_64") "linux-amd64" else "linux-arm64"
    require(producer.compactLong("schema") == 1L)
    require(producer.compactLong("exitCode") == 0L)
    require(producer.compactText("target") == target)
    require(producer.compactText("name") == "hysteria")
    require(producer.compactText("version") == "2.12.2")
    require(producer.compactText("toolchain").length in 1..256)
    require(
        producer.compactStrings("features", 2..2).toSet() == setOf("incoming-hysteria2", "legacy-outgoing-hysteria2")
    )
    require(producer.compactText("sourceCommit").matches(Regex("[a-f0-9]{40}")))
    require(producer.compactHash("sourceSha256").matches(COMPACT_HASH))
    require(producer.compactHash("binarySha256") == server.compactHash("binarySha256"))
    require(
        producer.compactObject("sourcePatch").compactHash("receiptSha256") == server.compactHash("securityReceiptSha256")
    )
    server.compactHash("executableSha256")
    if (mode == RouterStorageMode.FLASH) {
        require(server.compactHash("executableSha256") == server.compactHash("binarySha256"))
    } else {
        require(server.compactLong("binaryBytes", 1L..67108864L) == producer.compactLong("binaryBytes", 1L..67108864L))
        require(manifest[server.compactFile("volatileFile")] == server.compactHash("binarySha256"))
    }
    return server
}

internal fun compactClientJson(client: RouterCompactClient): JsonObject = buildJsonObject {
    put("id", client.protocol.canonical)
    put("storage", client.storage.name.lowercase())
    put("entry", client.entry)
    for ((key, asset) in listOf(
        "producer" to client.producer,
        "capabilities" to client.capabilities,
        "slotManifest" to client.slotManifest
    )) {
        put(
            key,
            buildJsonObject {
                put("file", asset.file)
                put("sha256", asset.sha256)
            }
        )
    }
}
internal fun compactArray(values: Collection<String>): JsonArray = JsonArray(values.map(::JsonPrimitive))

private suspend fun verifyFactoryInventory(
    platform: RouterCompactPlatform,
    system: RouterSystemInspection,
    selection: RouterInstallProtocolSelection,
    manifest: Map<String, String>,
    read: suspend (RouterInstallAsset, Int) -> ByteArray,
) {
    platform.stockFactoryInventory?.let { asset ->
        val board = requireNotNull(platform.freshInstallBoard)
        require(board.matches(system) && manifest[asset.file] == asset.sha256)
        val witness = routerCompactDocument(read(asset, 1048576), 1048576)
        require(witness.compactLong("schema") == 1L)
        require(witness.compactText("kind") == "stock-installed-files-v1")
        require(witness.compactText("board") == board.boardName)
        require(witness.compactText("release") == board.firmware)
        require(witness.compactText("target") == system.platform.target)
        require(witness.compactText("architecture") == system.platform.architecture)
        require(witness.compactText("storageMode") == board.storage.name.lowercase())
        if (selection.includeServer || selection.protocols.map {
                it.canonical
            }.toSet() != setOf(witness.compactText("protocol"))
        ) {
            throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
        }
    }
}
