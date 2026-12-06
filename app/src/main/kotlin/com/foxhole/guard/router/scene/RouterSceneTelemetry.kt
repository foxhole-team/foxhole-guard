package com.foxhole.guard.router.scene

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal data class RouterSceneTelemetry private constructor(internal val snapshot: String) {
    companion object {
        fun parse(value: JSONObject): RouterSceneTelemetry {
            val hardware = value.optJSONObject("hardware")?.takeIf { it.opt("schema") == 1 }
            val metrics = sceneMetrics(value.optJSONObject("sample"), hardware)
            val ports = hardware?.optJSONArray("ports").boundedObjects(32, ::scenePort)
            val radios = hardware?.optJSONArray("radios").boundedObjects(16, ::sceneRadio)
            return RouterSceneTelemetry(
                JSONObject().put("sample", metrics).put("supported", hardware != null)
                    .put("ports", ports).put("radios", radios).toString()
            )
        }
    }
}

private fun sceneMetrics(sample: JSONObject?, hardware: JSONObject?): JSONObject = JSONObject().apply {
    val wan = sample?.optJSONObject("wan")
    for (key in listOf("time", "uptime", "vpnUptimeSeconds", "cpu", "ram")) putNumber(key, sample)
    putNumber("pingWan", sample?.optJSONObject("latency"), "wan")
    putNumber("pingVpn", sample?.optJSONObject("latency"), "vpn")
    for (key in listOf("rx", "tx")) putNumber(key, wan)
    putText("device", wan)
    putText("country", wan)
    putNumber("dhcpClients", hardware)
    putNumber("flashUsedPercent", hardware)
    (hardware?.opt("temperatureC") as? Number)?.toDouble()?.takeIf { it in -60.0..170.0 }
        ?.let { put("temperatureC", it) }
}

private fun scenePort(source: JSONObject): JSONObject? {
    if (source.optString("role") !in setOf("wan", "lan")) return null
    return JSONObject().apply {
        for (key in listOf("id", "name", "role", "firewallZone", "protocol", "address", "country")) putText(key, source)
        for (key in listOf("speedMbps", "uptimeSeconds", "dhcpClients")) putNumber(key, source)
        (source.opt("connected") as? Boolean)?.let { put("connected", it) }
    }
}

private fun sceneRadio(source: JSONObject) = JSONObject().apply {
    for (key in listOf("id", "name", "ssid", "encryption", "band")) putText(key, source)
    listOf("frequencyMHz", "freq", "frequency").firstNotNullOfOrNull { key ->
        (source.opt(key) as? Number)?.toDouble()?.takeIf { it in 2400.0..7125.0 }
    }?.let { put("frequencyMHz", it.toInt()) }
    putNumber("clients", source)
    (source.opt("signalDbm") as? Number)?.toInt()?.takeIf { it in -160..0 }?.let { put("signalDbm", it) }
    (source.opt("active") as? Boolean)?.let { put("active", it) }
}

private fun JSONObject.putText(key: String, source: JSONObject?) {
    (source?.opt(key) as? String)?.take(128)?.takeIf { it.isNotBlank() }?.let { put(key, it) }
}

private fun JSONObject.putNumber(key: String, source: JSONObject?, field: String = key) {
    (source?.opt(field) as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 }?.let { put(key, it) }
}

private inline fun JSONArray?.boundedObjects(max: Int, transform: (JSONObject) -> JSONObject?): JSONArray {
    val result = JSONArray()
    if (this != null) for (i in 0 until minOf(length(), max)) optJSONObject(i)?.let(transform)?.let(result::put)
    return result
}

internal data class LastRouterIndicators(val vpn: Boolean?, val bypass: Boolean?, val gameMode: Boolean?, val country: String?)

internal class RouterSceneReadings {
    var indicators by androidx.compose.runtime.mutableStateOf<LastRouterIndicators?>(null)

    var sample by androidx.compose.runtime.mutableStateOf<RouterSceneTelemetry?>(null)
        private set
    var attempted by androidx.compose.runtime.mutableStateOf(false)
        private set
    private val lock = kotlinx.coroutines.sync.Mutex()

    fun disconnected() {
        sample = null
        attempted = false
        indicators = null
    }

    suspend fun refresh(read: suspend () -> RouterSceneTelemetry?): Boolean = lock.withLock {
        val next = read()
        if (next != null) sample = next
        attempted = true
        next != null
    }
}
