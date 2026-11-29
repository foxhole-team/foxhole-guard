package com.foxhole.guard.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.Instant

class GeoIpSignedDocumentTest {
    private val origin = GeoIpUpdateClient.FOXHOLE_GEOIP_MANIFEST_URL.toHttpUrl()
    private fun resource(
        name: String
    ) = requireNotNull(javaClass.getResourceAsStream("/geoip/$name")).use { it.readBytes() }
    private fun document() = GeoIpSignedDocument(
        origin,
        resource("geoip-manifest.json"),
        resource("geoip-manifest.json.sig")
    )
    private fun corrupt(doc: GeoIpSignedDocument) = GeoIpSignedDocument(doc.url, doc.bytes + 32.toByte(), doc.signature)

    @Test fun publishedGeoSignatureVerifiesWithoutRevalidation() = runBlocking {
        val actual = document()
        assertSame(
            actual,
            readVerifiedGeoIpPair { fresh ->
                assertFalse(fresh)
                actual
            }
        )
        assertEquals(71, actual.signature.size)
    }

    @Test fun mixedPublicationRetriesOneWholePairAndStillRequiresPinnedSignature() = runBlocking {
        val actual = document()
        val attempts = mutableListOf<Boolean>()
        assertSame(
            actual,
            readVerifiedGeoIpPair { fresh ->
                attempts += fresh
                if (fresh) actual else corrupt(actual)
            }
        )
        assertEquals(listOf(false, true), attempts)
        attempts.clear()
        val failure = runCatching {
            readVerifiedGeoIpPair { fresh ->
                attempts += fresh
                corrupt(actual)
            }
        }.exceptionOrNull()
        assertEquals(GeoIpFailure.SIGNATURE, (failure as GeoIpFailureException).kind)
        assertEquals(listOf(false, true), attempts)
    }

    @Test fun aCancelledReadIsNeitherRetriedNorReportedAsABadSignature() = runBlocking {
        var count = 0
        val cancelled = CancellationException("cancelled")
        val failure = runCatching {
            readVerifiedGeoIpPair {
                count++
                throw cancelled
            }
        }.exceptionOrNull()
        assertSame(cancelled, failure)
        assertEquals(1, count)
    }

    @Test fun clearingOrTruncatingFilesDoesNotMakeTheSameSignedFeedAlreadyInstalled() {
        val stamp = Instant.parse("2026-11-20T13:18:17Z")
        assertEquals(GeoIpInstallDecision.INSTALL, geoIpInstallDecision(stamp, "3.0.202611020050", stamp, null))
        assertEquals(GeoIpInstallDecision.ROLLBACK, geoIpInstallDecision(stamp.minusSeconds(1), "older", stamp, null))
        assertEquals(GeoIpInstallDecision.UP_TO_DATE, geoIpInstallDecision(stamp, "release", stamp, "release"))
    }
}
