package com.foxhole.guard.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterPackageReviewTest {
    @Test fun releaseDescriptionBelongsToTheExactOfficialTagAndIgnoresDrafts() {
        val tag = "v1.0.10"
        val url = "https://github.com/foxhole-team/foxhole-openwrt-client/releases/tag/$tag"
        val body = """{"draft":false,"tag_name":"$tag","html_url":"$url","body":"- Public change"}"""
        fun parse(json: String) = RouterPackageReleaseNotes.parse(json.encodeToByteArray(), tag)
        assertEquals("- Public change", parse(body))
        assertNull(parse(body.replace("false", "true")))
        assertNull(parse(body.replace("foxhole-team/", "other/")))
        assertNull(parse(body.replace("v1.0.10", "v1.0.9")))
    }

    @Test fun phoneBaseRelaySelectsRamWhenReleaseContainsBothRevisions() {
        val tag = "v1.0.10"
        val root = "https://github.com/foxhole-team/foxhole-openwrt-client/releases/download/$tag/"
        fun asset(name: String) = """{"name":"$name","size":2048,"browser_download_url":"$root$name"}"""
        val assets = listOf(
            "SHA256SUMS",
            "foxhole-openwrt-client-1.0.10-r2.apk",
            "foxhole-openwrt-client-1.0.10-r1.apk"
        )
            .joinToString { asset(it) }
        val metadata = """[{"draft":false,"prerelease":true,"tag_name":"$tag","assets":[$assets]}]"""
        assertEquals("1.0.10-r2", parseRouterDeviceReleaseMetadata(metadata.encodeToByteArray(), "1.0.9-r2")?.version)
        assertNull(parseRouterDeviceReleaseMetadata(metadata.encodeToByteArray(), "1.0.10-r2"))
    }

    @Test fun cannotAddRouterOnMobileOrDuringConnection() {
        val idle = RouterControlState(stage = RouterControlStage.CONNECTED)
        assertFalse(RouterControlState().canAddRouter)
        assertTrue(idle.canAddRouter)
        assertFalse(idle.copy(entryAccess = RouterManagementAccess.MOBILE).canAddRouter)
        assertFalse(idle.copy(stage = RouterControlStage.CONNECTING).canAddRouter)
    }
}
