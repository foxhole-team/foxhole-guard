package com.foxhole.guard.router

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class RouterFreshInstallBudgetTest {
    @Test fun retainedExtractionDeltaPreservesFullAuthenticatedMetadataAndPolicyValues() {
        val fixture = RouterCompactBootstrapFixtures()
        val authentications = fixture.universe.compactObjects("packageAuthentications", 1..512).map { row ->
            row.compactChanged(
                "packageIdentity",
                JsonPrimitive(routerReleaseSha256(row.compactFile("file").toByteArray()))
            )
        }
        val universe = fixture.universe.compactChanged("packageAuthentications", JsonArray(authentications))
        val original = fixture.catalog.compactPlatforms.single()
        val base = authentications.single { it.compactText("name") == "foxhole-openwrt-client" }
        val platform = original.copy(
            basePackage = original.basePackage.copy(packageIdentity = base.compactHash("packageIdentity")),
            freshInstallAccounting = RouterInstallAsset("fresh-install-accounting.json", "a".repeat(64))
        )
        val kernel = authentications.single { it.compactText("name") == "kernel" }
        val cid = kernel.compactHash("packageIdentity").take(40).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val raw = "C:Q1${Base64.getEncoder().encodeToString(
            cid
        )}\nP:kernel\nV:${RouterCompactBootstrapFixtures.KERNEL}\nA:x86_64\nf:S\n\n"
        val system = fixture.system.copy(installedPackages = RouterInstalledPackageSnapshot.parse(raw.toByteArray()))
        val selection = fixture.selection(RouterInstallProtocol.HYSTERIA2)
        val modules = platform.clients.filter { it.protocol in selection.protocols && it.storage == RouterStorageMode.FLASH }
        val ordinary = composeRouterCompactBudget(
            platform.copy(freshInstallAccounting = null),
            system,
            selection,
            RouterStorageMode.FLASH,
            modules,
            null,
            universe,
            fixture.manifest
        ).document
        val dynamic = composeRouterCompactBudget(
            platform, system, selection, RouterStorageMode.FLASH, modules, null,
            universe, fixture.manifest, RouterFreshInstallProfile(6291456)
        ).document
        val accounting = dynamic.compactObject("installAccounting")
        val retained = accounting.compactLong("retainedInstalledBytes")
        assertEquals(3L, dynamic.compactLong("schema"))
        assertEquals(
            universe.compactObjects(
                "packages",
                1..512
            ).single { it.compactText("name") == "kernel" }.compactLong("installedBytes"),
            retained
        )
        for (key in listOf(
            "packages", "packageAuthentications", "repositoryIndexes", "trustKeys", "filesSha256",
            "compressedBytes", "installedFlashBytes", "runtimeMemoryBytes", "flashReserveBytes", "ramReserveBytes"
        )) {
            assertEquals(key, ordinary[key], dynamic[key])
        }
        assertEquals(ordinary.compactLong("requiredFlashBytes") - retained, dynamic.compactLong("requiredFlashBytes"))
        assertEquals(ordinary.compactLong("stagingBytes") - retained + 6291456, dynamic.compactLong("stagingBytes"))
        assertEquals(
            ordinary.compactLong("requiredRamBytes") - retained + 6291456,
            dynamic.compactLong("requiredRamBytes")
        )
        assertThrows(IllegalArgumentException::class.java) {
            composeRouterCompactBudget(
                platform, fixture.system, selection, RouterStorageMode.FLASH, modules, null,
                universe, fixture.manifest, RouterFreshInstallProfile(6291456)
            )
        }
    }
}
