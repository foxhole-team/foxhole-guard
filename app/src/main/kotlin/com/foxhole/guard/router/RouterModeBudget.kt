package com.foxhole.guard.router

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

internal fun verifyRouterModeBudget(
    value: JsonObject,
    mode: RouterStorageMode,
    variant: RouterInstallVariant,
    system: RouterSystemInspection,
    manifest: Map<String, String>,
    serverProducer: RouterServerProducer? = null
): Pair<RouterInstallBudget, List<RouterPackageIdentity>> {
    val core = verifyBudgetPlatform(value, mode, variant, system)
    val runtime = verifyBudgetMemory(value)
    val compressed = value.budgetBytes("compressedBytes", positive = true)
    val installed = value.budgetBytes("installedFlashBytes", positive = true)
    val volatile = value.budgetBytes("installedRamBytes")
    require(mode == RouterStorageMode.RAM || volatile == 0L)
    val packageValues = (value["packages"] as? JsonArray ?: error("router_budget_invalid")).map { item ->
        item as? JsonObject ?: error("router_budget_invalid")
    }
    val required =
        verifyBudgetTotals(
            value,
            packageValues,
            manifest,
            variant.architecture,
            compressed,
            installed,
            volatile,
            runtime
        )
    val rootPackages = verifyRootPackages(value, packageValues)
    val packages = verifyPackageIdentities(packageValues, manifest, core, mode, rootPackages, system)
    val serverAsset = variant.serverProducer
    verifyBudgetServer(value, mode, serverAsset, serverProducer, manifest, packages, rootPackages, core)
    verifyVolatilePayload(value, mode, variant, serverProducer, manifest, volatile)
    return required to packages
}

private fun verifyBudgetPlatform(
    value: JsonObject,
    mode: RouterStorageMode,
    variant: RouterInstallVariant,
    system: RouterSystemInspection,
): JsonObject {
    require(value.installNumber("schema") == 1)
    require(value.installText("architecture") == variant.architecture)
    require(value.installText("mode") == mode.name.lowercase())
    require(value.installText("coreProducerSha256") == variant.coreProducerSha256)
    require(value.installText("capabilitiesSha256") == variant.capabilitiesSha256)
    require(system.platform.target in value.installStrings("supportedTargets"))
    require(system.openWrtVersion in value.installStrings("supportedOpenWrt"))
    require(value.installStrings("protocols").toSet() == variant.protocols.map { it.canonical }.toSet())
    val verification = value["verification"] as? JsonObject ?: error("router_budget_invalid")
    val platformPackages = value["platformPackages"] as? JsonObject ?: error("router_budget_invalid")
    require(system.kernelVersion != null && platformPackages.installText("kernel") == system.kernelVersion)
    require(
        (verification["signatures"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true &&
            verification.installText("resolver") == "apk add --simulate --no-network"
    )
    val core = value["corePackage"] as? JsonObject ?: error("router_budget_invalid")
    require((core["payloadVerified"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true)
    require(core.installText("binarySha256") == variant.coreBinarySha256)
    require(core.installText("producerSha256") == variant.coreProducerSha256)
    return core
}

private fun verifyBudgetMemory(value: JsonObject): Long {
    val memory = value["memoryEvidence"] as? JsonObject ?: error("router_budget_invalid")
    val runtime = value.budgetBytes("runtimeMemoryBytes", positive = true)
    require(memory.installNumber("schema") == 1)
    require(memory.installText("type") in setOf("measured", "conservative"))
    require(memory.installText("description").length in 1..4096)
    require(memory.budgetBytes("runtimeMemoryBytes", positive = true) == runtime)
    memory["provisional"]?.let {
        require((it as? JsonPrimitive)?.takeIf { flag -> !flag.isString }?.booleanOrNull == false)
    }
    memory["acceptedForRelease"]?.let {
        require((it as? JsonPrimitive)?.takeIf { flag -> !flag.isString }?.booleanOrNull == true)
    }
    return runtime
}

private fun verifyBudgetTotals(
    value: JsonObject,
    packageValues: List<JsonObject>,
    manifest: Map<String, String>,
    architecture: String,
    compressed: Long,
    installed: Long,
    volatile: Long,
    runtime: Long,
): RouterInstallBudget {
    val repositoryBytes = verifyRouterRepositoryAuthentication(value, packageValues, manifest, architecture)
    val payloadStaging = Math.addExact(Math.addExact(Math.multiplyExact(compressed, 2L), installed), volatile)
    val metadataStaging = Math.addExact(Math.multiplyExact(repositoryBytes.indexes, 2L), repositoryBytes.keys)
    val staging = Math.addExact(payloadStaging, metadataStaging)
    require(value.budgetBytes("stagingBytes", positive = true) == staging)
    val flash = Math.addExact(installed, value.budgetBytes("flashReserveBytes", positive = true))
    val ram = Math.addExact(Math.addExact(staging, runtime), value.budgetBytes("ramReserveBytes", positive = true))
    require(
        value.budgetBytes("requiredFlashBytes", positive = true) == flash && value.budgetBytes("requiredRamBytes", positive = true) == ram
    )
    require(
        packageValues.fold(0L) { sum, item -> Math.addExact(sum, item.budgetBytes("archiveBytes", positive = true)) } == compressed &&
            packageValues.fold(0L) { sum, item -> Math.addExact(sum, item.budgetBytes("installedBytes")) } == installed
    )
    return RouterInstallBudget(flash, flash, ram, ram)
}

private fun verifyRootPackages(value: JsonObject, packageValues: List<JsonObject>): Set<String> {
    val rootPackages = value.installStrings("rootPackages").toSet()
    require(rootPackages.isNotEmpty())
    require(rootPackages.all { name -> packageValues.any { it.installText("name") == name } })
    require(
        packageValues.filter { it.installText("name") !in rootPackages }.fold(0L) { sum, item ->
            Math.addExact(sum, item.budgetBytes("installedBytes"))
        } == value.budgetBytes("dependencyInstalledBytes")
    )
    return rootPackages
}

private fun verifyPackageIdentities(
    packageValues: List<JsonObject>,
    manifest: Map<String, String>,
    core: JsonObject,
    mode: RouterStorageMode,
    rootPackages: Set<String>,
    system: RouterSystemInspection,
): List<RouterPackageIdentity> {
    val packages = packageValues.map { entry ->
        RouterPackageIdentity(
            entry.installText("name"),
            entry.installText("version"),
            entry.installText("file"),
            entry.installText("sha256")
        )
    }
    require(packages.size in 1..256)
    require(packages.map { it.name }.distinct().size == packages.size)
    require(
        packages.all {
            it.name.matches(Regex("[A-Za-z0-9][A-Za-z0-9.+_-]{0,127}")) &&
                it.version.matches(Regex("[A-Za-z0-9][A-Za-z0-9.+_~:-]{0,159}")) &&
                it.file.matches(ROUTER_RELEASE_FILE) && it.sha256.matches(ROUTER_RELEASE_HASH) && manifest[it.file] == it.sha256
        }
    )
    require(
        packages.count { it.name in setOf("foxcore-cli", "foxcore-cli-ram") } == 1 &&
            packages.any { it.name == if (mode == RouterStorageMode.FLASH) "foxcore-cli" else "foxcore-cli-ram" }
    )
    val corePackageName = if (mode == RouterStorageMode.FLASH) "foxcore-cli" else "foxcore-cli-ram"
    require(
        packages.single { it.name == corePackageName }.let {
            it.name in rootPackages && it.file == core.installText("file") && it.sha256 == core.installText("sha256")
        }
    )
    require(packages.singleOrNull { it.name == "kernel" }?.version == system.kernelVersion)
    return packages
}

private fun verifyBudgetServer(
    value: JsonObject,
    mode: RouterStorageMode,
    serverAsset: RouterInstallAsset?,
    serverProducer: RouterServerProducer?,
    manifest: Map<String, String>,
    packages: List<RouterPackageIdentity>,
    rootPackages: Set<String>,
    core: JsonObject,
) {
    if (serverAsset != null) {
        val server = value["serverPackage"] as? JsonObject ?: error("router_budget_invalid")
        val serverPackageName = if (mode == RouterStorageMode.FLASH) "hysteria" else "hysteria-server-ram"
        require(serverProducer != null)
        require(manifest[serverAsset.file] == serverAsset.sha256)
        require(value.installText("serverProducerSha256") == serverAsset.sha256)
        require(server.installText("producerSha256") == serverAsset.sha256)
        require(server.installText("binarySha256") == serverProducer.binarySha256)
        require((server["payloadVerified"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true)
        require(server.installText("file") != core.installText("file"))
        require(packages.count { it.name in setOf("hysteria", "hysteria-server-ram") } == 1)
        require(
            packages.singleOrNull { it.name == serverPackageName }?.let {
                it.name in rootPackages && it.file == server.installText("file") && it.sha256 == server.installText("sha256")
            } == true
        )
    } else {
        require(serverProducer == null)
        require("serverPackage" !in value)
        require("serverProducerSha256" !in value)
    }
}

private fun verifyVolatilePayload(
    value: JsonObject,
    mode: RouterStorageMode,
    variant: RouterInstallVariant,
    serverProducer: RouterServerProducer?,
    manifest: Map<String, String>,
    volatile: Long,
) {
    val serverAsset = variant.serverProducer
    val dependencyValues = value["volatileDependencies"]
    val volatileDependencies = if (dependencyValues == null) {
        emptyList()
    } else {
        (dependencyValues as? JsonArray ?: error("router_budget_invalid")).map {
            it as? JsonObject ?: error("router_budget_invalid")
        }
    }
    require(volatileDependencies.size <= 1)
    if (mode == RouterStorageMode.RAM) {
        val binary = value["volatileBinary"] as? JsonObject ?: error("router_budget_invalid")
        val coreBytes = binary.budgetBytes("bytes", positive = true)
        require(binary.installText("file").matches(ROUTER_RELEASE_FILE))
        require(binary.installText("sha256") == variant.coreBinarySha256)
        require(manifest[binary.installText("file")] == variant.coreBinarySha256)
        require(volatileDependencies.size == if (serverAsset != null) 1 else 0)
        val extraBytes = volatileDependencies.fold(0L) { sum, dependency ->
            val extraProducer = requireNotNull(serverProducer)
            val extraAsset = requireNotNull(serverAsset)
            require(dependency.keys == setOf("file", "bytes", "sha256", "producerFile", "producerSha256"))
            require(dependency.installText("file").matches(ROUTER_RELEASE_FILE))
            require(dependency.installText("file") != binary.installText("file"))
            require(dependency.installText("sha256") == extraProducer.binarySha256)
            require(dependency.budgetBytes("bytes", positive = true) == extraProducer.binaryBytes)
            require(dependency.installText("producerFile") == extraAsset.file)
            require(dependency.installText("producerSha256") == extraAsset.sha256)
            require(manifest[dependency.installText("file")] == dependency.installText("sha256"))
            Math.addExact(sum, dependency.budgetBytes("bytes", positive = true))
        }
        require(volatile > 0 && Math.addExact(coreBytes, extraBytes) == volatile)
    } else {
        require(volatileDependencies.isEmpty() && "volatileBinary" !in value)
    }
}

internal fun JsonObject.budgetBytes(key: String, positive: Boolean = false): Long {
    val value = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: error("router_budget_invalid")
    require(value in (if (positive) 1L else 0L)..9007199254740991L)
    return value
}
