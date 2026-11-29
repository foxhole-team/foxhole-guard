package com.foxhole.guard.router

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.security.MessageDigest

internal fun interface RouterReleaseAssetSource {
    suspend fun read(name: String, maximumBytes: Int): ByteArray
    suspend fun read(
        name: String,
        maximumBytes: Int,
        onProgress: (Long, Long?) -> Unit
    ): ByteArray = read(name, maximumBytes)
    suspend fun readLargeMetadata(
        name: String,
        maximumBytes: Int,
        onProgress: (Long, Long?) -> Unit
    ): ByteArray = read(name, maximumBytes, onProgress)
}

internal class GithubRouterSetupRelease(
    private val baseUrl: String,
    private val manifestSha256: String,
    private val assets: RouterReleaseAssetSource = GithubRouterReleaseAssets(baseUrl),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : RouterSetupRelease {
    private val mutex = Mutex()

    @Volatile private var loadedCatalog: RouterInstallCatalog? = null
    private var entries = emptyMap<String, String>()
    override val catalog: RouterInstallCatalog? get() = loadedCatalog
    override val supportedPlatforms: Set<RouterPlatform> get() {
        val current = catalog ?: return emptySet()
        return (
            current.variants.flatMap { variant ->
                variant.supportedOpenWrt.flatMap { version ->
                    variant.supportedTargets.map { target ->
                        RouterPlatform(version.substringBeforeLast('.'), target, variant.architecture)
                    }
                }
            } + current.compactPlatforms.flatMap { platform ->
                platform.supportedOpenWrt.flatMap { version ->
                    platform.supportedTargets.map { target ->
                        RouterPlatform(version.substringBeforeLast('.'), target, platform.architecture)
                    }
                }
            }
            ).toSet()
    }

    init {
        routerReleaseBaseUrl(baseUrl)
        require(manifestSha256.matches(ROUTER_RELEASE_HASH))
    }

    override suspend fun initialize() = mutex.withLock {
        if (loadedCatalog != null) return@withLock
        routerReleasePhase { withContext(io) { loadCatalog() } }
    }

    private suspend fun loadCatalog() {
        val manifest = assets.read("SHA256SUMS", 1048576)
        entries = verifyRouterReleaseManifest(manifest, manifestSha256)
        val catalogName = "package-catalog.json"
        val candidate = RouterInstallCatalog.parseVerified(
            readVerified(catalogName, 524288),
            requireNotNull(entries[catalogName]),
            manifestSha256
        )
        require(
            if (candidate.schema == 2) candidate.availableProtocols.isNotEmpty() else candidate.variants.isNotEmpty() && candidate.defaultSelection != null
        )
        require(entries.containsKey("install.sh"))
        candidate.variants.forEach { variant ->
            require(
                entries[variant.coreProducer.file] == variant.coreProducerSha256 &&
                    entries[variant.capabilities.file] == variant.capabilitiesSha256
            )
            variant.serverProducer?.let { require(entries[it.file] == it.sha256) }
            variant.modes.values.forEach { require(entries[it.file] == it.sha256) }
        }
        candidate.compactPlatforms.forEach { platform ->
            val metadata = listOf(platform.engineCatalog, platform.packageUniverse) + platform.clients.flatMap {
                listOf(it.producer, it.capabilities, it.slotManifest)
            } + listOfNotNull(platform.server?.producer, platform.freshInstallAccounting, platform.stockFactoryInventory)
            metadata.forEach { require(entries[it.file] == it.sha256) }
            if (platform.stockFactoryInventory != null) require("stock-factory-verify.uc" in entries)
            if (platform.freshInstallAccounting != null) {
                require(
                    listOf(
                        "fresh-install-accounting.uc",
                        "fresh-install-guard.uc"
                    ).all {
                        it in entries
                    }
                )
            }
            require(entries[platform.basePackage.file] == platform.basePackage.sha256)
            platform.clients.forEach { require(entries[it.packageFile] == it.entry.compactHash("packageSha256")) }
            platform.server?.modes?.values?.forEach { require(entries[it.file] == it.sha256) }
        }
        loadedCatalog = candidate
    }

    override suspend fun verifyCompatibility(system: RouterSystemInspection) = routerReleasePhase {
        withContext(io) {
            val current = catalog ?: throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
            if (current.schema == 2) {
                val platform = compactPlatformForSystem(current, system)
                val universe = routerCompactDocument(readVerified(platform.packageUniverse.file, 2097152), 2097152)
                universe.compactExact(
                    "schema", "kind", "architecture", "supportedTargets", "supportedOpenWrt", "verification", "packages",
                    "packageAuthentications", "repositoryIndexes", "trustKeys", "filesSha256", "requires", "server", "baseRuntimeMemoryBytes",
                    "flashReserveBytes", "ramReserveBytes", "memoryEvidence"
                )
                require(
                    universe.compactLong("schema") == 2L && universe.compactText("kind") == "compact-package-universe-v1"
                )
                require(universe.compactText("architecture") == platform.architecture)
                require(universe.compactStrings("supportedTargets", 1..1) == platform.supportedTargets.toList())
                require(universe.compactStrings("supportedOpenWrt", 1..32) == platform.supportedOpenWrt.toList())
                val verification = universe.compactObject("verification")
                require(
                    verification.compactBoolean("signatures") && verification.compactText("resolver") == "apk add --simulate --no-network"
                )
                val kernel = universe.compactObjects("packages", 1..512).singleOrNull { it.compactText("name") == "kernel" }
                    ?: throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
                require(system.kernelVersion != null && kernel.compactText("version") == system.kernelVersion)
            } else {
                val variants = matchingInstallVariants(current, system)
                require(variants.isNotEmpty() && system.kernelVersion != null)
                for (variant in variants) {
                    val server = variant.serverProducer?.let { asset ->
                        verifyRouterServerProducer(
                            routerInstallDocument(readVerified(asset.file, 131072), 131072),
                            variant
                        )
                    }
                    for ((mode, asset) in variant.modes) {
                        val budget = routerInstallDocument(readVerified(asset.file, 1048576), 1048576)
                        verifyRouterModeBudget(budget, mode, variant, system, entries, server)
                    }
                }
            }
        }
    }

    private fun compactPlatformForSystem(current: RouterInstallCatalog, system: RouterSystemInspection): RouterCompactPlatform =
        current.compactPlatforms.singleOrNull {
            it.architecture == system.platform.architecture &&
                system.platform.target in it.supportedTargets && system.openWrtVersion in it.supportedOpenWrt
        }
            ?: throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)

    private fun matchingInstallVariants(current: RouterInstallCatalog, system: RouterSystemInspection): List<RouterInstallVariant> =
        current.variants.filter {
            it.architecture == system.platform.architecture &&
                system.platform.target in it.supportedTargets && system.openWrtVersion in it.supportedOpenWrt
        }

    override suspend fun payload(system: RouterSystemInspection, selection: RouterInstallProtocolSelection): RouterSetupPayload =
        payload(system, selection) {}

    override suspend fun payload(
        system: RouterSystemInspection,
        selection: RouterInstallProtocolSelection,
        onProgress: (RouterInstallProgress) -> Unit
    ): RouterSetupPayload =
        routerReleasePhase {
            withContext(io) {
                onProgress(RouterInstallProgress(RouterInstallProgressStage.DOWNLOAD))
                val actual = requireNotNull(catalog)
                require(selection.catalogSha256 == actual.sha256)
                require(actual.accepts(selection.protocols, selection.includeServer))
                if (actual.schema != 2 && system.platform.target == "mediatek/filogic") {
                    throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
                }
                if (actual.schema == 2) {
                    val platform = actual.compactPlatforms.singleOrNull { it.supportsFreshInstall(system) }
                        ?: throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
                    if (platform.freshInstallBoard == RouterSupportedBoard.WR3000) {
                        val planName = "ram-root-plan-cudy-wr3000-v1.json"
                        if (planName !in entries) throw RouterSetupFailure(RouterWizardError.UNAVAILABLE)
                        val plan = routerCompactDocument(readVerified(planName, 65536, onProgress), 65536)
                        throw RouterSetupFailure(routerRamPreparationStatus(plan, platform, system, selection))
                    }
                    val compact = routerCompactPayload(platform, system, selection, entries) { asset, maximum ->
                        require(entries[asset.file] == asset.sha256)
                        readVerified(asset.file, maximum, onProgress)
                    }
                    val backup = requireNotNull(system.compactBackupBytes)
                    val script =
                        RouterVerifiedInstallScript(
                            readVerified("install.sh", 1048576, onProgress),
                            requireNotNull(entries["install.sh"])
                        )
                    return@withContext RouterSetupPayload(
                        null,
                        compact.modes.mapValues { it.value.resources(backup) },
                        script,
                        baseUrl,
                        compact.modes.mapValues { it.value.packages },
                        compact
                    )
                }

                val variant = actual.variants.singleOrNull {
                    it.architecture == system.platform.architecture &&
                        system.platform.target in it.supportedTargets && system.openWrtVersion in it.supportedOpenWrt && it.protocols == selection.protocols
                } ?: throw RouterSetupFailure(RouterWizardError.UNSUPPORTED)
                val producer = routerInstallDocument(
                    readVerified(variant.coreProducer.file, 131072, onProgress),
                    131072
                )
                val capabilities = routerInstallDocument(
                    readVerified(variant.capabilities.file, 131072, onProgress),
                    131072
                )
                verifyRouterCoreProducer(producer, capabilities, variant)
                val serverProducer = variant.serverProducer?.let { asset ->
                    verifyRouterServerProducer(
                        routerInstallDocument(readVerified(asset.file, 131072, onProgress), 131072),
                        variant
                    )
                }
                val budgets = mutableMapOf<RouterStorageMode, RouterInstallBudget>()
                val packages = mutableMapOf<RouterStorageMode, List<RouterPackageIdentity>>()
                for ((mode, asset) in variant.modes) {
                    val budget = routerInstallDocument(readVerified(asset.file, 1048576, onProgress), 1048576)
                    val proof = verifyRouterModeBudget(budget, mode, variant, system, entries, serverProducer)
                    budgets[mode] = proof.first
                    packages[mode] = proof.second
                }
                val script =
                    RouterVerifiedInstallScript(
                        readVerified("install.sh", 1048576, onProgress),
                        requireNotNull(entries["install.sh"])
                    )
                RouterSetupPayload(variant, budgets.toMap(), script, baseUrl, packages.toMap())
            }
        }

    override fun requiresInstalledPackageSnapshot(system: RouterSystemInspection): Boolean = catalog?.compactPlatforms?.any {
        it.architecture == system.platform.architecture && system.platform.target in it.supportedTargets &&
            system.openWrtVersion in it.supportedOpenWrt && it.freshInstallAccounting != null
    } == true

    override suspend fun bundlePlan(payload: RouterSetupPayload, proposal: RouterInstallProposal): RouterInstallBundlePlan = withContext(
        io
    ) {
        val actual = requireNotNull(catalog)
        require(
            actual.manifestSha256 == proposal.manifestSha256 && actual.matches(proposal.binding, proposal.openWrtVersion, proposal.manifestSha256)
        )
        val document = payload.compact?.modes?.get(proposal.storageMode)?.document ?: run {
            val asset = requireNotNull(requireNotNull(payload.variant).modes[proposal.storageMode])
            routerInstallDocument(readVerified(asset.file, 1048576), 1048576)
        }
        val sums = assets.read("SHA256SUMS", 1048576)
        require(verifyRouterReleaseManifest(sums, manifestSha256) == entries)
        buildRouterInstallBundlePlan(actual, payload, proposal, document, entries) { name, maximum ->
            if (name == "SHA256SUMS") sums else readVerified(name, maximum)
        }
    }

    private suspend fun readVerified(name: String, maximum: Int, onProgress: ((RouterInstallProgress) -> Unit)? = null): ByteArray {
        require(name.matches(ROUTER_RELEASE_FILE))
        val digest = requireNotNull(entries[name])
        val report: (Long, Long?) -> Unit = { completed, total ->
            onProgress?.invoke(RouterInstallProgress(RouterInstallProgressStage.DOWNLOAD, completed, total))
        }
        val bytes = if (maximum > 1048576) {
            assets.readLargeMetadata(name, maximum, report)
        } else {
            assets.read(name, maximum, report)
        }
        require(bytes.size in 1..maximum && routerReleaseSha256(bytes) == digest)
        return bytes
    }
}

internal fun verifyRouterReleaseManifest(bytes: ByteArray, expected: String): Map<String, String> {
    require(bytes.size in 1..1048576)
    require(expected.matches(ROUTER_RELEASE_HASH))
    require(routerReleaseSha256(bytes) == expected)
    val lines = bytes.toString(Charsets.UTF_8).lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.size in 1..4096)
    val result = linkedMapOf<String, String>()
    for (line in lines) {
        require(line.length in 67..256)
        require(line.substring(0, 64).matches(ROUTER_RELEASE_HASH))
        require(line.substring(64, 66) == "  ")
        val name = line.substring(66)
        require(name.matches(ROUTER_RELEASE_FILE) && result.put(name, line.substring(0, 64)) == null)
    }
    return result.toMap()
}

internal data class RouterServerProducer(val binarySha256: String, val binaryBytes: Long)

internal fun verifyRouterCoreProducer(producer: JsonObject, capabilities: JsonObject, variant: RouterInstallVariant) {
    val target = if (variant.architecture == "x86_64") "x86_64-unknown-linux-musl" else "aarch64-unknown-linux-musl"
    require(producer.installNumber("schema") == 1)
    require(producer.installNumber("exitCode") == 0)
    require(producer.installText("target") == target)
    require(producer.installText("binarySha256") == variant.coreBinarySha256)
    require(producer.installText("sourceSha256") == variant.coreSourceSha256)
    require(producer.installStrings("protocols").toSet() == variant.protocols.map { it.canonical }.toSet())
    require(capabilities.installNumber("schema_version") == 1)
    require(capabilities.installNumber("router_contract_version") == 1)
    require(capabilities.installText("platform") == "linux")
    require(capabilities.installText("core_version") == producer.installText("coreVersion"))
    require(capabilities.installStrings("protocols").toSet() == producer.installStrings("protocols").toSet())
}

internal fun verifyRouterServerProducer(value: JsonObject, variant: RouterInstallVariant): RouterServerProducer {
    val target = if (variant.architecture == "x86_64") "linux-amd64" else "linux-arm64"
    require(variant.serverProducer != null)
    require(value.installNumber("schema") == 1)
    require(value.installNumber("exitCode") == 0)
    require(value.installText("name") == "hysteria")
    require(value.installText("version") == "2.12.2")
    require(value.installText("target") == target)
    require(value.installText("sourceSha256").matches(ROUTER_RELEASE_HASH))
    require(value.installText("sourceCommit").matches(Regex("[a-f0-9]{40}")))
    require(value.installText("toolchain").length in 1..256)
    require(value.installStrings("features").toSet() == setOf("incoming-hysteria2", "legacy-outgoing-hysteria2"))
    return RouterServerProducer(
        value.installText("binarySha256").also { require(it.matches(ROUTER_RELEASE_HASH)) },
        value.budgetBytes("binaryBytes", positive = true)
    )
}

internal fun routerReleaseSha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it.toInt() and 255) }
internal val ROUTER_RELEASE_HASH = Regex("[a-f0-9]{64}")
internal val ROUTER_RELEASE_FILE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,159}")

internal suspend fun <T> routerReleasePhase(block: suspend () -> T): T = try {
    withTimeout(120_000L) { block() }
} catch (_: TimeoutCancellationException) {
    currentCoroutineContext().ensureActive()
    throw IOException("router_release_phase_timeout")
}
