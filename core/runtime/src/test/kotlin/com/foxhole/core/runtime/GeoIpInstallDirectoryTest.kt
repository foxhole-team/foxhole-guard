package com.foxhole.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class GeoIpInstallDirectoryTest {
    @get:Rule val temp = TemporaryFolder()
    private val files = listOf("geoip", "geoip6", "geoip-meta.json")
    private fun write(dir: File, value: String) { files.forEach { File(dir, it).writeText(value) } }
    private fun read(dir: File) = files.map { File(dir, it).readText() }
    private fun old(root: File) = File(root, "geoip").also {
        it.mkdir()
        write(it, "old")
    }

    @Test fun cancellationAndDiskFailureKeepTheOldPairAndMetadata() {
        val root = temp.newFolder()
        val active = old(root)
        val store = GeoIpInstallDirectory(root)
        assertTrue(
            runCatching {
                store.publish({ throw CancellationException() }) { write(it, "new") }
            }.exceptionOrNull() is CancellationException
        )
        assertEquals(List(3) { "old" }, read(active))
        assertTrue(
            runCatching {
                store.publish({
                }) {
                    File(it, "geoip").writeText("partial")
                    throw IOException("full")
                }
            }.exceptionOrNull() is IOException
        )
        assertEquals(List(3) { "old" }, read(store.published()))
    }

    @Test fun failedPublicationRestoresTheCompletePreviousDirectory() {
        val root = temp.newFolder()
        old(root)
        val store = GeoIpInstallDirectory(
            root
        ) { from, to -> from.name != ".geoip-install-staging" && from.renameTo(to) }
        assertTrue(runCatching { store.publish({}) { write(it, "new") } }.exceptionOrNull() is IOException)
        assertEquals(List(3) { "old" }, read(store.published()))
    }

    @Test fun interruptedRenameRemainsReadableAndNextInstallRecovers() {
        val root = temp.newFolder()
        assertTrue(old(root).renameTo(File(root, ".geoip-install-previous")))
        val stage = File(root, ".geoip-install-staging").also { it.mkdir() }
        File(stage, "geoip").writeText("partial")
        val store = GeoIpInstallDirectory(root)
        assertEquals(List(3) { "old" }, read(store.published()))
        store.publish({}) { write(it, "new") }
        assertEquals(List(3) { "new" }, read(File(root, "geoip")))
        assertFalse(File(root, ".geoip-install-previous").exists())
        assertTrue(store.clear())
        assertFalse(store.published().exists())
    }

    @Test fun theSecondPublicationCannotMixItsPayloadWithTheFirst() {
        val root = temp.newFolder()
        old(root)
        val workers = Executors.newFixedThreadPool(2)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val first = workers.submit {
                GeoIpInstallDirectory(root).publish({}) {
                    write(it, "one")
                    entered.countDown()
                    check(release.await(3, TimeUnit.SECONDS))
                }
            }
            check(entered.await(3, TimeUnit.SECONDS))
            val next = workers.submit { GeoIpInstallDirectory(root).publish({}) { write(it, "two") } }
            release.countDown()
            first.get(5, TimeUnit.SECONDS)
            next.get(5, TimeUnit.SECONDS)
            assertEquals(List(3) { "two" }, read(File(root, "geoip")))
        } finally {
            release.countDown()
            workers.shutdownNow()
        }
    }
}
