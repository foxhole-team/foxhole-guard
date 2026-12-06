package com.foxhole.guard.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.ProtocolHint
import com.foxhole.core.model.TrafficMode
import com.foxhole.guard.R
import com.foxhole.guard.runtime.RuntimeDnsNotice
import com.foxhole.guard.runtime.RuntimeDnsNoticeBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun HomeViewModel.observeDnsNoticesInternal() {
    viewModelScope.launch {
        RuntimeDnsNoticeBus.notices.collect { notice ->
            when (notice) {
                is RuntimeDnsNotice.SystemDnsChanged ->
                    emitError(
                        getApplication<Application>().getString(
                            R.string.dns_change_notification_body,
                            notice.previous.joinToString(", "),
                            notice.current.joinToString(", "),
                        ),
                    )

                is RuntimeDnsNotice.ProviderDnsFallback -> {
                    val resources = getApplication<Application>().resources
                    val message = notice.server?.let { resources.getString(R.string.dns_provider_fallback_banner, it) }
                        ?: resources.getString(R.string.dns_provider_missing_banner)
                    emitInfo(message)
                }
            }
        }
    }
    viewModelScope.launch {
        var previousState: ConnectionState? = null
        container.connectionController.snapshot.collect { snapshot ->
            val enteredConnected =
                snapshot.state == ConnectionState.CONNECTED && previousState != ConnectionState.CONNECTED
            previousState = snapshot.state
            if (!enteredConnected) {
                return@collect
            }
            maybeEmitProviderDnsFallbackNotice(snapshot)
        }
    }
}

@Suppress("ReturnCount")
private suspend fun HomeViewModel.maybeEmitProviderDnsFallbackNotice(snapshot: ConnectionSnapshot) {
    val settings = container.settingsRepository.settings.value
    val profileId = snapshot.profileId ?: return
    if (!settings.dns.useVpnProviderDns || !snapshot.expectsProviderDnsFallback(profileId)) return
    val controller = container.connectionController
    val session = controller.activeDnsSession
    val ownsProfile = session != null && session.profileId == profileId && session.protocolOptionId == snapshot.protocolOptionId
    val host = if (ownsProfile) withContext(Dispatchers.Default) { session?.effectiveDnsUpstreamHost() } else null
    val latest = controller.snapshot.value
    if (latest.state != ConnectionState.CONNECTED || controller.activeDnsSession !== session) return
    if (latest.profileId != profileId || latest.protocolOptionId != snapshot.protocolOptionId) return
    val key = "$profileId|${snapshot.protocolOptionId}|${host.orEmpty()}"
    if (lastProviderDnsFallbackNoticeKey != key) {
        lastProviderDnsFallbackNoticeKey = key
        val label = host?.let { dnsResolverPresetFor(it)?.label ?: it }
        RuntimeDnsNoticeBus.tryEmit(RuntimeDnsNotice.ProviderDnsFallback(label))
    }
}

private fun ConnectionSnapshot.expectsProviderDnsFallback(profileId: Long): Boolean =
    trafficMode == TrafficMode.TUNNEL && profileId > 0L && protocolHint in PROVIDER_DNS_INCAPABLE_PROTOCOLS

internal val PROVIDER_DNS_INCAPABLE_PROTOCOLS =
    setOf(
        ProtocolHint.VLESS,
        ProtocolHint.TROJAN,
        ProtocolHint.SHADOWSOCKS,
        ProtocolHint.HYSTERIA2,
        ProtocolHint.VMESS,
        ProtocolHint.OUTLINE,
    )
