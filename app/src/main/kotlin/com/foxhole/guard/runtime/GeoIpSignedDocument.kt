package com.foxhole.guard.runtime

import okhttp3.HttpUrl
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SignatureException

enum class GeoIpFailure { NETWORK, SIGNATURE, MANIFEST, INTEGRITY, INSTALL }

internal class GeoIpFailureException(val kind: GeoIpFailure, message: String, cause: Throwable? = null) :
    IOException(message, cause)

internal class GeoIpSignedDocument(val url: HttpUrl, val bytes: ByteArray, val signature: ByteArray)

// A Pages deployment can change between the two GETs. Retry the full pair once and verify the exact new bytes.
internal suspend fun readVerifiedGeoIpPair(
    fetch: suspend (revalidate: Boolean) -> GeoIpSignedDocument
): GeoIpSignedDocument {
    for (revalidate in listOf(false, true)) {
        val document = fetch(revalidate)
        val failure = signatureMismatch(document)
        if (failure == null) return document
        if (revalidate) throw failure
    }
    error("unreachable")
}

private fun signatureMismatch(document: GeoIpSignedDocument): GeoIpFailureException? = try {
    requireFoxholeDbManifestSignature(document.bytes, document.signature)
    null
} catch (failure: IllegalStateException) {
    GeoIpFailureException(GeoIpFailure.SIGNATURE, "GeoIP manifest signature rejected", failure)
} catch (failure: SignatureException) {
    GeoIpFailureException(GeoIpFailure.SIGNATURE, "Invalid GeoIP signature encoding", failure)
} catch (failure: GeneralSecurityException) {
    throw GeoIpFailureException(GeoIpFailure.SIGNATURE, "GeoIP verifier unavailable", failure)
}
