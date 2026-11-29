package com.foxhole.guard.router

import com.foxhole.guard.router.profile.InsecureTlsConsentRequired
import com.foxhole.guard.router.profile.VpnProfileImporter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class RouterPinnedClientImportTest {
    private val pin = "a1".repeat(32)
    private val base = "hysteria2://client-000000000001%3Atest@1.1.1.1:443/"
    private val source = base + "?sni=home.invalid&insecure=1&pinSHA256=" + pin + "&obfs=salamander&obfs-password=a%26b#Old"

    @Test fun pairedImportKeepsThePinnedLeafAndDoesNotGrantInsecureTlsConsent() {
        val prepared = routerClientProfileForImport(routerPinnedClientImportUri(source), "Home VPN")
        val profile = VpnProfileImporter().import(prepared, allowInsecureTls = false).profiles.single()
        val normalized = Json.parseToJsonElement(profile.normalizedConfigJson).jsonObject
        val tls = normalized["outbounds"]!!.jsonArray.first().jsonObject["tls"]!!.jsonObject
        assertEquals(
            Base64.getEncoder().encodeToString(
                ByteArray(32) {
                    0xa1.toByte()
                }
            ),
            tls["certificate_sha256"]!!.jsonArray.single().jsonPrimitive.content
        )
        assertNotEquals(true, tls["insecure"]?.jsonPrimitive?.booleanOrNull)
        assertFalse(profile.insecureTlsConsent)
        assertEquals(source.replace("&insecure=1", "").substringBefore('#') + "#Home%20VPN", prepared)
        val pair = "pair-" + "b".repeat(32)
        val marker =
            RouterProfileMarker(1, "foxhole-openwrt-client", pair, "client-000000000001", routerProfileDigest(source))
        assertTrue(marker.matches(source, pair))
        assertFalse(marker.matches(prepared, pair))
    }

    @Test fun ordinaryClipboardStillRequiresAnExplicitChoice() {
        assertThrows(InsecureTlsConsentRequired::class.java) { VpnProfileImporter().import(source) }
    }

    @Test fun missingMalformedOrAmbiguousPinCannotAuthorizeInsecureImports() {
        for (query in listOf(
            "insecure=1",
            "insecure=1&pinSHA256=zz",
            "insecure=1&pinSHA256=" + pin + "&pinSHA256=" + pin
        )) {
            val failure = assertThrows(RouterApiFailure::class.java) { routerPinnedClientImportUri(base + "?" + query) }
            assertEquals(RouterApiError.INSECURE_TLS, failure.kind)
        }
        val secure = base + "?pinSHA256=" + pin
        assertEquals(secure, routerPinnedClientImportUri(secure))
    }
}
