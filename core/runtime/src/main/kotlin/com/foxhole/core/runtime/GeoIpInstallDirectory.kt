package com.foxhole.core.runtime

import java.io.File
import java.io.IOException

/** The public paths and metadata format stay the same; the three files become visible together. */
internal class GeoIpInstallDirectory(
    parent: File,
    private val rename: (File, File) -> Boolean = File::renameTo,
) {
    private val active = File(parent, TorGeoIpCountryResolver.OVERRIDE_DIR_NAME)
    private val previous = File(parent, ".geoip-install-previous")
    private val staging = File(parent, ".geoip-install-staging")

    fun published(): File = if (!active.exists() && previous.isDirectory) previous else active

    fun publish(checkCancelled: () -> Unit, stage: (File) -> Unit) = synchronized(lock) {
        // A stopped process can leave the old directory between the two renames.
        if (!active.exists() && previous.exists() && !rename(previous, active)) {
            throw IOException(
                "GeoIP recovery failed"
            )
        }
        if (previous.exists() && !previous.deleteRecursively()) throw IOException("GeoIP backup cleanup failed")
        if (staging.exists() && !staging.deleteRecursively()) throw IOException("GeoIP staging cleanup failed")
        if (!staging.mkdir()) throw IOException("GeoIP staging unavailable")
        try {
            stage(staging)
            checkCancelled()
            if (active.exists() && !rename(active, previous)) throw IOException("GeoIP backup failed")
            if (!rename(staging, active)) {
                if (previous.exists()) rename(previous, active)
                throw IOException("GeoIP publication failed")
            }
            previous.deleteRecursively()
        } finally { staging.deleteRecursively() }
        Unit
    }

    fun clear(): Boolean = synchronized(lock) {
        // Delete a retired generation first, so clearing an installed database cannot restore it.
        previous.deleteRecursively() && staging.deleteRecursively() && active.deleteRecursively()
    }

    private companion object { val lock = Any() }
}
