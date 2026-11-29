package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

internal class RouterWizardWebReturn(
    private val state: StateFlow<RouterWizardState>,
    private val selectedIdentity: () -> RouterTlsIdentity?,
    private val selectedClient: () -> RouterPanelApi?,
    private val generation: () -> Long,
    private val runOwned: suspend (suspend () -> Unit) -> Unit,
    private val ensureOwner: suspend () -> Unit,
    private val publish: (RouterWizardState) -> Unit,
    private val fail: (RouterWizardError) -> Nothing,
) {
    private class WebSetupReturn(
        val generation: Long,
        val identity: RouterTlsIdentity,
        val discoveryId: String,
        val client: RouterPanelApi
    ) {
        @Volatile var awaitingForeground = false
    }

    @Volatile private var webSetupReturn: WebSetupReturn? = null
    private val webSetupRefresh = AtomicReference<Job?>()
    private fun WebSetupReturn.hasCurrentClient(): Boolean =
        selectedIdentity() == identity && selectedClient() === client

    fun prepare(): Boolean {
        val current = state.value
        val selected = selectedIdentity() ?: return false
        val discovered = current.discovery ?: return false
        val client = currentWebClient(current, selected, discovered) ?: return false
        client.requireTransportCurrent()
        webSetupRefresh.getAndSet(null)?.cancel()
        webSetupReturn = WebSetupReturn(generation(), selected, discovered.discoveryId, client)
        return true
    }

    private fun currentWebClient(
        current: RouterWizardState,
        selected: RouterTlsIdentity,
        discovered: RouterDiscoveryResult,
    ): RouterPanelApi? {
        val client = selectedClient() ?: return null
        val sameRouter = selected.endpoint.address == current.address && client.identity == selected
        if (current.busy || !current.awaitingWebPin || discovered.kind != RouterDiscoveryKind.INSTALLED) return null
        return client.takeIf { sameRouter }
    }

    fun backgrounded() {
        webSetupReturn?.awaitingForeground = true
        webSetupRefresh.getAndSet(null)?.cancel()
    }

    suspend fun refresh() {
        val requested = webSetupReturn?.takeIf { it.awaitingForeground } ?: return
        runOwned operation@{
            if (webSetupReturn !== requested || !requested.awaitingForeground ||
                requested.generation != generation()
            ) {
                return@operation
            }
            val current = state.value
            val sameDiscovery = current.address == requested.identity.endpoint.address &&
                current.discovery?.discoveryId == requested.discoveryId
            if (!current.awaitingWebPin || !sameDiscovery || !requested.hasCurrentClient()) {
                fail(RouterWizardError.IDENTITY)
            }
            requested.awaitingForeground = false
            val job = currentCoroutineContext()[Job]
            webSetupRefresh.set(job)
            try {
                val status = verifiedStatus(requested)
                val ready = status.pinConfigured && status.licenseRequired == false
                publish(
                    state.value.copy(
                        discovery = requireNotNull(state.value.discovery).copy(
                            pinConfigured = status.pinConfigured,
                            resetSupported = status.resetSupported,
                            packageVersion = status.packageVersion,
                            licenseRequired = status.licenseRequired
                        ),
                        stage = if (ready) RouterWizardStage.LOGIN else RouterWizardStage.PIN_SETUP_REQUIRED,
                        error = if (status.licenseRequired == null) RouterWizardError.UNAVAILABLE else null,
                    )
                )
                if (ready) webSetupReturn = null
            } finally { webSetupRefresh.compareAndSet(job, null) }
        }
    }

    private suspend fun verifiedStatus(requested: WebSetupReturn): RouterPackageStatus {
        val status = withTimeoutOrNull(5000) {
            requested.client.requireTransportCurrent()
            requested.client.packageStatus().also { requested.client.requireTransportCurrent() }
        } ?: fail(RouterWizardError.NETWORK)
        ensureOwner()
        if (webSetupReturn !== requested || !requested.hasCurrentClient() ||
            state.value.discovery?.discoveryId != requested.discoveryId
        ) {
            throw CancellationException("router_web_setup_changed")
        }
        return status
    }

    fun clear() {
        webSetupReturn = null
        webSetupRefresh.getAndSet(null)?.cancel()
    }
}
