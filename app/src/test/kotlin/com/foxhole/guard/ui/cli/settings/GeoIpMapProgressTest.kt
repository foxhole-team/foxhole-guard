package com.foxhole.guard.ui.cli.settings

import com.foxhole.guard.runtime.RemoteDownloadProgress
import com.foxhole.guard.ui.FoxholeUpdatePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeoIpMapProgressTest {
    @Test fun onlySignedDownloadBytesHaveDeterminateProgress() {
        val count = RemoteDownloadProgress(17, 68)
        assertEquals(25, geoIpDownloadPercent(FoxholeUpdatePhase.DOWNLOADING, count))
        assertNull(geoIpDownloadPercent(FoxholeUpdatePhase.CHECKING, count))
        assertNull(geoIpDownloadPercent(FoxholeUpdatePhase.VERIFYING, count))
        assertNull(geoIpDownloadPercent(FoxholeUpdatePhase.DOWNLOADING, null))
        assertNull(geoIpDownloadPercent(FoxholeUpdatePhase.DOWNLOADING, RemoteDownloadProgress(17, 0)))
    }

    @Test fun almostCompleteIsNot100PercentUntilTheLastByte() {
        assertEquals(
            99,
            geoIpDownloadPercent(FoxholeUpdatePhase.DOWNLOADING, RemoteDownloadProgress(32_485_312, 32_485_313))
        )
        assertEquals(
            100,
            geoIpDownloadPercent(FoxholeUpdatePhase.DOWNLOADING, RemoteDownloadProgress(32_485_313, 32_485_313))
        )
    }
}
