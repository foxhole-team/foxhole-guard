package com.foxhole.guard.ui.cli.settings

import com.foxhole.guard.runtime.RemoteDownloadProgress
import com.foxhole.guard.ui.FoxholeUpdatePhase

internal fun geoIpDownloadPercent(phase: FoxholeUpdatePhase, bytes: RemoteDownloadProgress?): Int? {
    if (phase != FoxholeUpdatePhase.DOWNLOADING || bytes == null || bytes.totalBytes <= 0L) return null
    if (bytes.downloadedBytes >= bytes.totalBytes) return 100
    return (bytes.downloadedBytes.toDouble() / bytes.totalBytes * 100).toInt().coerceIn(0, 99)
}
