package com.foxhole.guard.router

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterCompactBootstrapServiceTest {
    private class Client : RouterSshClient {
        var backup = "4096\n"
        var memoryKiB = 1_000_000L
        var flashKiB = 1_000_000L
        var installCount = 0
        var backupReads = 0
        var command = ""
        var packageReceipt = byteArrayOf()
        var closed = false
        override fun connect(password: CharArray?) = Unit
        override fun read(command: RouterReadCommand): ByteArray = when (command) {
            RouterReadCommand.BOARD -> """{"release":{"distribution":"OpenWrt","version":"25.12.5","target":"x86/64"}}""".toByteArray()
            RouterReadCommand.ARCHITECTURE -> "x86_64\n".toByteArray()
            RouterReadCommand.FLASH -> "Filesystem 1024-blocks Used Available Capacity Mounted on\n/dev/root 2000000 0 $flashKiB 0% /overlay\n".toByteArray()
            RouterReadCommand.MEMORY -> "MemAvailable: $memoryKiB kB\n".toByteArray()
            RouterReadCommand.CONFIGURATION -> byteArrayOf()
            RouterReadCommand.KERNEL_PACKAGE -> """[{"name":"kernel","version":"${RouterCompactBootstrapFixtures.KERNEL}"}]""".toByteArray()
            RouterReadCommand.PACKAGE_MANIFEST -> packageReceipt
            RouterReadCommand.MOBILE_CERTIFICATE -> requireNotNull(
                javaClass.getResourceAsStream("/router/router-fixture.crt")
            ).use { it.readBytes() }
            else -> error("unexpected read")
        }
        override fun readCompactBackupBytes(): ByteArray {
            backupReads++
            return backup.toByteArray()
        }
        override fun install(script: RouterVerifiedInstallScript, command: RouterInstallCommand) {
            installCount++
            this.command = command.command
        }
        override fun bootstrapEnrollment() = """{"schema":1,"status":"already_configured","bootstrapPin":null,"expiresInSeconds":0}""".toByteArray()
        override fun close() { closed = true }
    }

    @Test fun secondInspectionCannotSilentlySwitchAConfirmedStorageModeOrOmitTheNewBackup() = runBlocking {
        val fixture = RouterCompactBootstrapFixtures()
        fixture.release.initialize()
        val client = Client()
        val service = WifiRouterSetupService(fixture.release, { _, _ -> client }, {}, Dispatchers.IO)
        val password = "synthetic".toCharArray()
        val proposal = service.inspect(
            "192.168.1.1",
            byteArrayOf(1),
            password,
            fixture.selection(RouterInstallProtocol.VLESS)
        )
        assertEquals(RouterStorageMode.FLASH, proposal.storageMode)
        assertArrayEquals(CharArray(password.size), password)
        // Original budget fits, but a larger backup no longer fits the current memory facts.
        client.memoryKiB = 70_000
        client.backup = "67108864\n"
        val failure = runCatching { service.install(proposal, licenseAccepted = true) }.exceptionOrNull()
        assertTrue(failure is RouterSetupFailure && failure.kind == RouterWizardError.STORAGE)
        assertEquals(0, client.installCount)
        assertEquals(2, client.backupReads)
        assertTrue(client.closed)
    }

    @Test fun unknownBackupRefusesInspectionClosesTheSessionAndWipesThePassword() = runBlocking {
        val fixture = RouterCompactBootstrapFixtures()
        fixture.release.initialize()
        val client = Client().apply { backup = "not available" }
        val service = WifiRouterSetupService(fixture.release, { _, _ -> client }, {}, Dispatchers.IO)
        val password = "synthetic".toCharArray()
        val failure = runCatching {
            service.inspect(
                "192.168.1.1",
                byteArrayOf(1),
                password,
                fixture.selection(RouterInstallProtocol.VLESS)
            )
        }.exceptionOrNull()
        assertTrue(failure is RouterSetupFailure)
        assertEquals(0, client.installCount)
        assertTrue(client.closed)
        assertArrayEquals(CharArray(password.size), password)
    }

    @Test fun successfulClientOnlyInstallUsesExactConfirmedSlotsAndNoServerFlag() = runBlocking {
        val fixture = RouterCompactBootstrapFixtures()
        fixture.release.initialize()
        val client = Client()
        val service = WifiRouterSetupService(fixture.release, { _, _ -> client }, {}, Dispatchers.IO)
        val selection = fixture.selection(RouterInstallProtocol.VLESS, RouterInstallProtocol.WIREGUARD)
        val proposal = service.inspect("192.168.1.1", byteArrayOf(1), "synthetic".toCharArray(), selection)
        val plan = requireNotNull(
            fixture.release.payload(fixture.system, selection).compact
        ).modes.getValue(proposal.storageMode)
        client.packageReceipt = fixture.readback(proposal.binding, plan.packages)
        service.install(proposal, licenseAccepted = true)
        assertEquals(1, client.installCount)
        assertTrue("'--flash'" in client.command && "'--vless'" in client.command && "'--wg'" in client.command)
        assertFalse("'--server'" in client.command || "'--auto'" in client.command || "'--hy2'" in client.command)
        assertTrue(client.closed)
    }
}
