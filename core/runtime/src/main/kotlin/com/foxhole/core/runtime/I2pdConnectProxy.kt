package com.foxhole.core.runtime

import java.util.Base64

internal class I2pdConnectProxy(
    val port: Int,
    private val username: String,
    private val password: String,
) {
    init {
        require(port in 1..65535 && SAFE_CREDENTIAL.matches(username) && SAFE_CREDENTIAL.matches(password)) {
            "Invalid I2P transport proxy"
        }
    }

    private val basicToken = Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.US_ASCII))

    fun configLine(): String = "proxy = http://$username:$password@127.0.0.1:$port"

    fun allowsDiagnostic(line: String): Boolean =
        !line.contains(password) && !line.contains(basicToken) && !line.contains("proxy-authorization", ignoreCase = true)

    private companion object {
        val SAFE_CREDENTIAL = Regex("[a-zA-Z0-9_-]{1,64}")
    }
}
