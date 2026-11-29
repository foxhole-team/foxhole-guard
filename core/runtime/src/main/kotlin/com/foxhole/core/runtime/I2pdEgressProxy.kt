package com.foxhole.core.runtime

import com.foxhole.core.model.LocalProxyPhase
import com.foxhole.core.model.LocalProxyUpstream

/** The protected Core egress only. The child never receives an Android network or raw dialer. */
class I2pdEgressLease internal constructor(
    internal val proxy: I2pdConnectProxy,
    private val runtimeCurrent: () -> Boolean,
) {
    @Volatile private var revoked = false

    fun isCurrent(): Boolean = !revoked && runtimeCurrent()

    internal fun revoke() {
        revoked = true
    }
}

internal class I2pdEgressProxyController(native: FoxCoreNativeApi) {
    private val listener = LocalProxyController(native, "i2pd-transport")
    private var currentOwner: Any? = null
    private var currentUpstream: LocalProxyUpstream? = null
    private var currentLease: I2pdEgressLease? = null

    @Synchronized
    fun acquire(
        handle: Long,
        owner: Any,
        upstream: LocalProxyUpstream,
        runtimeCurrent: () -> Boolean,
    ): I2pdEgressLease? {
        require(upstream == LocalProxyUpstream.PROFILE || upstream == LocalProxyUpstream.TOR)
        if (!runtimeCurrent()) return null
        if (currentOwner === owner && currentUpstream == upstream) {
            currentLease?.takeIf(I2pdEgressLease::isCurrent)?.let { return it }
        }
        reset(if (currentOwner === owner) handle else null)
        val (username, password) = newRuntimeProxyCredentials()
        val request = LocalProxyRequest(0, username, password, upstream, maxSessions = 64)
        val status = listener.sync(handle, request)
        val port = status.address?.toStrictLoopbackAddress()?.second
        val listenerUnavailable = status.phase != LocalProxyPhase.SERVING || status.upstream != upstream
        if (listenerUnavailable || port == null || !runtimeCurrent()) {
            reset(handle)
            return null
        }
        currentOwner = owner
        currentUpstream = upstream
        return I2pdEgressLease(I2pdConnectProxy(port, username, password), runtimeCurrent).also {
            currentLease = it
        }
    }

    @Synchronized
    fun release(handle: Long?, expected: I2pdEgressLease) {
        if (currentLease === expected) reset(handle)
    }

    @Synchronized
    fun reset(handle: Long? = null) {
        currentLease?.revoke()
        currentLease = null
        currentOwner = null
        currentUpstream = null
        listener.sync(handle, null)
    }
}
