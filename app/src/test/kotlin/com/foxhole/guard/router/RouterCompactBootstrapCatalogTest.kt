package com.foxhole.guard.router

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** Synthetic metadata relationships only; none of these digests identify a released package. */
class RouterCompactBootstrapCatalogTest {
    @Test fun defaultIsOneReleasedHysteriaClientWithoutARequiredServer() {
        val catalog = parse(catalog(client("hysteria2")))
        assertEquals(setOf(RouterInstallProtocol.HYSTERIA2), catalog.defaultSelection?.protocols)
        assertEquals(setOf(RouterInstallProtocol.HYSTERIA2), catalog.availableProtocols.toSet())
        assertEquals(setOf(RouterInstallProtocol.HYSTERIA2), catalog.allSelection?.protocols)
    }

    @Test fun vlessOnlyPlatformDoesNotInsertAnUnreleasedHysteriaClient() {
        val catalog = parse(catalog(client("vless")))
        assertEquals(setOf(RouterInstallProtocol.VLESS), catalog.availableProtocols.toSet())
        assertNotNull(catalog.selection(setOf(RouterInstallProtocol.VLESS)))
        assertNull(catalog.defaultSelection)
        assertFalse(catalog.accepts(setOf(RouterInstallProtocol.HYSTERIA2)))
        assertFalse(catalog.accepts(setOf(RouterInstallProtocol.TUIC)))
    }

    @Test fun selectedModulesComposeOnlyWhenTheyHaveACommonStorageMode() {
        val actual = parse(catalog(client("hysteria2"), client("vless"), client("wireguard")))
        val wanted = setOf(RouterInstallProtocol.VLESS, RouterInstallProtocol.WIREGUARD)
        assertEquals(wanted, actual.selection(wanted)?.protocols)
        assertTrue(actual.accepts(wanted))
        assertFalse(actual.accepts(wanted + RouterInstallProtocol.TUIC))
        val disjoint = parse(catalog(client("hysteria2"), client("vless", "ram")))
        assertFalse(disjoint.accepts(setOf(RouterInstallProtocol.HYSTERIA2, RouterInstallProtocol.VLESS)))
    }

    @Test fun allSelectsOnlyReleasedCompactModulesWithACommonStorageMode() {
        val three = setOf(RouterInstallProtocol.HYSTERIA2, RouterInstallProtocol.VLESS, RouterInstallProtocol.WIREGUARD)
        val catalog = parse(catalog(client("hysteria2"), client("vless"), client("wireguard")))
        assertEquals(three, catalog.allSelection?.protocols)
        assertFalse(catalog.accepts(three + RouterInstallProtocol.TUIC))
        val disjoint = parse(catalog(client("hysteria2"), client("vless", "ram")))
        assertNull(disjoint.allSelection)
    }

    @Test fun legacyV1StillRequiresItsExactMonolithicProtocolSet() {
        val legacy = RouterInstallCatalogTest.catalog(
            setOf(RouterInstallProtocol.HYSTERIA2),
            setOf(RouterInstallProtocol.VLESS)
        )
        assertNotNull(legacy.selection(setOf(RouterInstallProtocol.VLESS)))
        assertFalse(legacy.accepts(setOf(RouterInstallProtocol.HYSTERIA2, RouterInstallProtocol.VLESS)))
        assertNull(legacy.allSelection)
    }

    @Test fun duplicateModuleAndCrossModuleArtifactIdentitiesAreRejected() {
        val valid = client("vless")
        reject(catalog(valid, valid))
        reject(catalog(valid.with("slotManifest", asset("vless-slot.json", "f".repeat(64)))))
        reject(catalog(valid.with("producer", asset("vless-producer.json", "f".repeat(64)))))
        reject(catalog(valid.with("capabilities", asset("vless-capabilities.json", "f".repeat(64)))))
    }

    @Test fun unsupportedPlatformProtocolAndNonBooleanDevelopmentAreRejected() {
        val valid = catalog(client("hysteria2"))
        reject(valid.with("development", JsonPrimitive("false")))
        reject(
            valid.with(
                "platforms",
                JsonArray(listOf(platform(client("hysteria2")).with("supportedTargets", strings("armsr/armv8"))))
            )
        )
        reject(catalog(client("not-released-protocol")))
        reject(catalog(client("hysteria2").with("storage", JsonPrimitive("auto"))))
    }

    @Test fun unsafeAssetPathsAndMixedCatalogShapesCannotFallBackToLegacy() {
        val valid = client("hysteria2")
        for (name in listOf("../producer.json", "nested/producer.json", "https://example.test/producer.json")) {
            reject(catalog(valid.with("producer", asset(name))))
        }
        reject(catalog(valid).with("variants", JsonArray(emptyList())))
        reject(catalog(valid).with("kind", JsonPrimitive("legacy-client")))
    }

    @Test fun receivedCatalogBytesMustMatchTheirAuthenticatedDigest() {
        val body = catalog(client("hysteria2")).toString().toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            RouterInstallCatalog.parseVerified(body, "f".repeat(64), MANIFEST)
        }
    }

    @Test fun freshSetupUsesTheObservedCudyBoardAndItsSingleStorageMode() {
        for (board in RouterSupportedBoard.entries) {
            val base = platform()
            val fields = buildJsonObject {
                put("id", "filogic-" + board.firmware)
                put("architecture", "aarch64_cortex-a53")
                put("supportedTargets", strings("mediatek/filogic"))
                put("supportedOpenWrt", strings(board.firmware))
                put("stockFactoryInventory", asset(board.inventoryFile))
                put(
                    "freshInstallBoard",
                    buildJsonObject {
                        put("boardName", board.boardName)
                        put("storageMode", board.storage.name.lowercase())
                    }
                )
            }
            val entry = JsonObject(base + fields)
            fun parseEntry(value: JsonObject) = parse(
                JsonObject(catalog() + ("platforms" to JsonArray(listOf(value))))
            ).compactPlatforms.single()
            val bound = parseEntry(entry)
            val system = RouterSystemInspection(
                board.firmware,
                RouterPlatform("25.12", "mediatek/filogic", "aarch64_cortex-a53"),
                RouterResourceFacts(0, 0),
                boardName = board.boardName
            )
            assertTrue(bound.supportsFreshInstall(system))
            if (board == RouterSupportedBoard.WR3000) {
                val selection = RouterInstallProtocolSelection(MANIFEST, setOf(RouterInstallProtocol.HYSTERIA2))
                val prep = buildJsonObject {
                    put("schema", 1)
                    put("kind", "ram-root-install-plan-v1")
                    put("deployment", "isolated-apk-root")
                    put("boardName", board.boardName)
                    put("firmware", board.firmware)
                    put("storageMode", "ram")
                    put("target", system.platform.target)
                    put("architecture", bound.architecture)
                    put("packageCatalogSha256", selection.catalogSha256)
                    put("packageUniverseSha256", bound.packageUniverse.sha256)
                    put("basePackageSha256", bound.basePackage.sha256)
                    put("protocols", strings("hysteria2"))
                    put("hostApkWorldMutation", false)
                    put("hostPackageFlashBytes", 0)
                    put("activationQualified", false)
                    put("coldBootRecovery", false)
                    put("requiredMemAvailableBytes", 210000000)
                    put("requiredTmpfsAvailableBytes", 95000000)
                }
                assertEquals(RouterWizardError.STORAGE, routerRamPreparationStatus(prep, bound, system, selection))
                val roomy = system.copy(resources = RouterResourceFacts(1000000, 220000000))
                assertEquals(RouterWizardError.UNAVAILABLE, routerRamPreparationStatus(prep, bound, roomy, selection))
                assertThrows(RuntimeException::class.java) {
                    routerRamPreparationStatus(
                        JsonObject(prep + ("activationQualified" to JsonPrimitive(true))),
                        bound,
                        roomy,
                        selection
                    )
                }
            }
            val bothModes = parse(
                catalog(client("hysteria2", "ram"), client("hysteria2", "flash"))
            ).compactPlatforms.single().clients
            assertEquals(
                setOf(board.storage),
                bound.copy(clients = bothModes).modes(setOf(RouterInstallProtocol.HYSTERIA2), false)
            )
            assertFalse(system.sameSystem(system.copy(boardName = null)))
            assertFalse(bound.supportsFreshInstall(system.copy(boardName = null)))
            assertFalse(
                bound.supportsFreshInstall(
                    system.copy(
                        boardName = RouterSupportedBoard.entries.first {
                            it != board
                        }.boardName
                    )
                )
            )
            assertFalse(bound.supportsFreshInstall(system.copy(openWrtVersion = "25.12.7")))
            assertFalse(parseEntry(JsonObject(entry - "stockFactoryInventory")).supportsFreshInstall(system))
            assertFalse(
                parseEntry(
                    JsonObject(entry - "stockFactoryInventory" - "freshInstallBoard")
                ).supportsFreshInstall(system)
            )
            val wrongMode = buildJsonObject {
                put("boardName", board.boardName)
                put("storageMode", if (board.storage == RouterStorageMode.RAM) "flash" else "ram")
            }
            assertThrows(
                RuntimeException::class.java
            ) { parseEntry(JsonObject(entry + ("freshInstallBoard" to wrongMode))) }
        }
    }

    private fun parse(value: JsonObject): RouterInstallCatalog {
        val bytes = value.toString().toByteArray()
        return RouterInstallCatalog.parseVerified(bytes, sha(bytes), MANIFEST)
    }

    private fun reject(value: JsonObject) {
        assertThrows(RuntimeException::class.java) { parse(value) }
    }

    private fun catalog(vararg modules: JsonObject) = buildJsonObject {
        put("schema", 2)
        put("kind", "compact-client-engines-v1")
        put("development", false)
        put("defaultProtocols", strings("hysteria2"))
        put("allProtocols", strings(*RouterInstallProtocol.entries.map { it.canonical }.sorted().toTypedArray()))
        put("platforms", JsonArray(listOf(platform(*modules))))
    }

    private fun platform(vararg modules: JsonObject) = buildJsonObject {
        put("id", "x86-25.12.5")
        put("architecture", "x86_64")
        put("supportedTargets", strings("x86/64"))
        put("supportedOpenWrt", strings("25.12.5"))
        put(
            "basePackage",
            buildJsonObject {
                put("name", "foxhole-openwrt-client")
                put("file", "panel.apk")
                put("sha256", HASH)
                put("packageIdentity", HASH)
            }
        )
        put("engineCatalog", asset("engines-catalog.json"))
        put("packageUniverse", asset("universe.json"))
        put("clients", JsonArray(modules.toList()))
        put("server", JsonNull)
    }

    private fun client(id: String, storage: String = "flash"): JsonObject {
        val slot = sha("synthetic-$id-$storage-slot".toByteArray())
        val name = "foxcore-engine-$id-$storage-$slot"
        return buildJsonObject {
            put("id", id)
            put("storage", storage)
            put(
                "entry",
                buildJsonObject {
                    put("id", id)
                    put("storage", storage.uppercase())
                    put("version", "1.0.0")
                    put("architecture", "x86_64")
                    for (field in listOf(
                        "binarySha256",
                        "executableSha256",
                        "producerSha256",
                        "capabilitiesSha256",
                        "legalProvenanceSha256",
                        "packageSha256",
                        "indexSha256"
                    )) put(field, HASH)
                    put("manifestSha256", slot)
                    put("sourceCommit", "e".repeat(40))
                    put("binaryBytes", 8192)
                    put("archiveBytes", 1024)
                    put("indexBytes", 512)
                    put("installedBytes", 12288)
                    put("runtimeMemoryBytes", 33554432)
                    put("reserveBytes", 16777216)
                    put("packageName", name)
                    put("packageVersion", "1.0.0-r1")
                    put("packageUrl", "$BASE/$name-1.0.0-r1.apk")
                    put("indexUrl", "$BASE/engines.adb")
                }
            )
            put("producer", asset("$id-$storage-producer.json"))
            put("capabilities", asset("$id-$storage-capabilities.json"))
            put("slotManifest", asset("$id-$storage-slot.json", slot))
        }
    }

    private fun asset(file: String, hash: String = HASH) = buildJsonObject {
        put("file", file)
        put("sha256", hash)
    }
    private fun strings(vararg value: String) = JsonArray(value.map(::JsonPrimitive))
    private fun JsonObject.with(key: String, value: JsonElement) = JsonObject(toMutableMap().apply { put(key, value) })
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        "%02x".format(it.toInt() and 255)
    }

    private companion object {
        const val BASE = "https://github.com/foxhole-team/foxhole-openwrt-client/releases/download/v1.0.0"
        val HASH = "a".repeat(64)
        val MANIFEST = "b".repeat(64)
    }

    @Test fun publishedCore104CatalogLoadsForFreshOpenWrt106Setup() {
        val result = ReleasedRouterBootstrapFixtures.actual("openwrt-1.0.6-catalog.json")
        assertEquals(setOf(RouterInstallProtocol.HYSTERIA2), result.defaultSelection?.protocols)
        assertEquals(12, result.compactPlatforms.sumOf { it.clients.size })
    }

    @Test fun historicalOpenWrt105TagIsIndependentOfItsCore102Version() {
        val result = ReleasedRouterBootstrapFixtures.actual("openwrt-1.0.5-catalog.json")
        assertTrue(result.compactPlatforms.flatMap { it.clients }.all { it.entry.compactText("version") == "1.0.2" })
    }

    @Test fun coreBootstrapRejectsForeignTagVersionAndIndexRoles() {
        val f = ReleasedRouterBootstrapFixtures
        val value = f.current()
        val variants = listOf(
            f.entry(value) { f.origin(it, "foreign-core", "1.0.4") },
            f.entry(value) { f.origin(it, "foxhole-core", "1.0.5") },
            f.entry(value) { JsonObject(it + ("version" to JsonPrimitive("1.0.5"))) },
            f.entry(value) { JsonObject(it + ("packageVersion" to JsonPrimitive("1.0.5-r1"))) },
            f.entry(value) {
                JsonObject(
                    it + ("indexUrl" to JsonPrimitive(it.compactText("indexUrl").replace("engines.adb", "base.adb")))
                )
            },
            f.entry(value) {
                JsonObject(
                    it + ("packageUrl" to JsonPrimitive(it.compactText("packageUrl").replace("/v1.0.4/", "/v1.0.5/")))
                )
            }
        )
        variants.forEach { assertThrows(RuntimeException::class.java) { f.parse(it) } }
    }

    @Test fun bootstrapCatalogCannotMixModuleOriginsOrVersions() {
        val f = ReleasedRouterBootstrapFixtures
        assertThrows(RuntimeException::class.java) {
            f.parse(f.entry(f.current()) { f.origin(it, "foxhole-openwrt-client", "1.0.4") })
        }
        val changed = f.entry(f.current()) {
            val entry = JsonObject(
                it + mapOf(
                    "version" to JsonPrimitive("1.0.5"), "packageVersion" to JsonPrimitive("1.0.5-r1"),
                    "packageUrl" to JsonPrimitive(it.compactText("packageUrl").replace("1.0.4-r1", "1.0.5-r1").replace("1.0.4-r2", "1.0.5-r1"))
                )
            )
            f.origin(entry, "foxhole-core", "1.0.5")
        }
        assertThrows(RuntimeException::class.java) { f.parse(changed) }
    }
}
