package com.foxhole.guard.runtime

import com.foxhole.core.model.I2pSettings
import com.foxhole.core.model.ProtocolHint
import com.foxhole.core.model.Settings
import com.foxhole.core.model.VpnSession
import com.foxhole.core.runtime.FoxCoreConfigTranslator
import com.foxhole.core.runtime.I2pdSocksProxy
import com.foxhole.core.runtime.I2pdSocksProxyEndpoint
import com.foxhole.core.runtime.RuntimeConfigAssembler
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HysteriaI2pProxySessionTest {
    @Test fun androidProxyScenarioKeepsHysteriaAndAddsAuthenticatedI2p() {
        val base = com.foxhole.guard.router.profile.VpnProfileImporter()
            .import("hysteria2://sample@1.1.1.1:443?sni=example.org#Sample")
            .profiles.single().normalizedConfigJson
        val defaults = Settings()
        val surfaces = defaults.expert.localSurfaces
        val settings = defaults.copy(
            expert = defaults.expert.copy(localSurfaces = surfaces.copy(http = surfaces.http.copy(enabled = true)))
        )
        val assembler = RuntimeConfigAssembler(Json)
        val translator = FoxCoreConfigTranslator()
        val previousEndpoint = I2pdSocksProxy.endpoint
        fun session(i2p: Boolean): VpnSession {
            val config = assembler.assemble(
                base,
                settings.copy(i2p = I2pSettings(enabled = true, engaged = i2p)),
                null,
                vpnProtocolHint = ProtocolHint.HYSTERIA2,
                i2pSocksPort = if (i2p) 4447 else null
            )
            val raw = VpnSession(
                profileId = 1,
                profileName = "VPN",
                configJson = config,
                protocolHint = ProtocolHint.HYSTERIA2,
                correlationId = "hysteria-i2p",
                i2pEndpointGeneration = if (i2p) 1L else null
            )
            return raw.copy(foxCoreConfig = translator.translate(raw))
        }
        try {
            I2pdSocksProxy.endpoint = I2pdSocksProxyEndpoint(4447, "test", "test-password")
            val before = session(false)
            val after = session(true)
            val runtime = Json.parseToJsonElement(after.foxCoreConfig!!.engineConfigJson).jsonObject
            assertTrue(after.foxCoreConfig!!.engineConfigJson.contains("\"type\":\"hysteria2\""))
            assertEquals(before.foxCoreConfig!!.tunPlan, after.foxCoreConfig!!.tunPlan)
            assertTrue(after.foxCoreConfig!!.policyConfigJson.contains("\"i2p\""))
            assertFalse(before.foxCoreConfig!!.policyConfigJson.contains("\"type\":\"i2p\""))
            assertTrue(runtime.getValue("runtime").jsonObject.containsKey("control_proxy"))
        } finally {
            I2pdSocksProxy.endpoint = previousEndpoint
        }
    }
}
