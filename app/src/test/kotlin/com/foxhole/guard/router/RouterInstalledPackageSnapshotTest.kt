package com.foxhole.guard.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class RouterInstalledPackageSnapshotTest {
    private val identity = "01".repeat(32)
    private fun record(
        name: String = "libc",
        id: String = identity,
        version: String = "1-r1",
        arch: String = "aarch64_cortex-a53",
        flags: String = "S"
    ): String = "C:Q1${Base64.getEncoder().encodeToString(id.take(40).chunked(2).map { it.toInt(16).toByte() }.toByteArray())}\n" +
        "P:$name\nV:$version\nA:$arch\nI:999999999\nf:$flags\n\n"
    private fun parse(text: String = record()) = RouterInstalledPackageSnapshot.parse(text.toByteArray())
    private fun selected(
        id: String = identity,
        version: String = "1-r1",
        arch: String = "aarch64_cortex-a53",
        bytes: Long = 123
    ) =
        listOf(RouterExtractionCandidate("libc", version, arch, id, bytes))

    @Test fun exactCidVersionArchitectureCreditsSignedSizeAndPreservesRawHash() {
        val raw = record()
        val result = routerFreshFlashAccounting(parse(raw), selected(), RouterStorageMode.FLASH)
        assertEquals(routerReleaseSha256(raw.toByteArray()), result.snapshotSha256)
        assertEquals(123L, result.fullInstalledBytes)
        assertEquals(123L, result.retainedInstalledBytes)
        assertEquals(0L, result.additionalInstalledBytes)
    }

    @Test fun changedOrMissingPackageReceivesFullCostAndUnrelatedPackagesReceiveNoCredit() {
        for (items in listOf(selected("02".repeat(32)), selected(version = "2-r1"), selected(arch = "x86_64"))) {
            assertEquals(
                123L,
                routerFreshFlashAccounting(parse(), items, RouterStorageMode.FLASH).additionalInstalledBytes
            )
        }
        val missing = parse(record("unrelated", "02".repeat(32)))
        assertEquals(
            123L,
            routerFreshFlashAccounting(missing, selected(), RouterStorageMode.FLASH).additionalInstalledBytes
        )
    }

    @Test fun malformedUnknownDuplicateAndDirtySnapshotsRefuse() {
        for (raw in listOf(
            record() + record(),
            record().replace("P:libc", "P:libc\nP:duplicate"),
            record().replace("f:S", "f:Z"),
            record().replace("Q1", "Q2"),
            record().dropLast(1),
            record().replace("f:S", "?:unknown"),
            record().replace("P:libc", "P:../libc"),
            record() + "\u0000"
        )) {
            assertThrows(IllegalArgumentException::class.java) { parse(raw) }
        }
        for (flags in listOf("", "Sf", "Ss", "Sx")) {
            assertThrows(IllegalArgumentException::class.java) {
                routerFreshFlashAccounting(parse(record(flags = flags)), selected(), RouterStorageMode.FLASH)
            }
        }
    }

    @Test fun truncatedCidCollisionAndRamCannotEnableCredit() {
        assertThrows(IllegalArgumentException::class.java) {
            routerFreshFlashAccounting(parse(record("unrelated")), selected(), RouterStorageMode.FLASH)
        }
        val collision = identity.take(40) + "02".repeat(12)
        val two = selected() + RouterExtractionCandidate("libgcc", "1-r1", "aarch64_cortex-a53", collision, 200)
        assertThrows(
            IllegalArgumentException::class.java
        ) { routerFreshFlashAccounting(parse(), two, RouterStorageMode.FLASH) }
        assertThrows(IllegalArgumentException::class.java) {
            routerFreshFlashAccounting(parse(), selected(), RouterStorageMode.RAM)
        }
        assertThrows(IllegalArgumentException::class.java) {
            routerFreshFlashAccounting(parse(), selected(bytes = -1), RouterStorageMode.FLASH)
        }
    }
}
