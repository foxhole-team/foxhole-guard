package com.foxhole.guard.router

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException

internal class RouterSavedCatalog(
    private val pairingStore: RouterPairingStore,
    private val preferenceStore: RouterControlPreferenceStore,
    private val transport: RouterWizardTransport,
    private val beforeRouterSelection: (suspend () -> Unit)?,
    private val currentPairing: () -> RouterPairing?,
    private val checkOwner: suspend () -> Unit,
    private val versionChanged: (String) -> Unit,
) {
    private val mutableAvailableRouterUpdateIds = MutableStateFlow<Set<String>>(emptySet())
    val availableRouterUpdateIds: StateFlow<Set<String>> = mutableAvailableRouterUpdateIds.asStateFlow()
    private var savedInventory = RouterSavedInventory(emptyList(), null)
    private var savedStatuses: Map<String, RouterSavedStatus> = emptyMap()
    private var savedModels: Map<String, String> = emptyMap()
    private var savedVersions: Map<String, String> = emptyMap()

    val selectedId: String? get() = savedInventory.selectedId

    fun clearStatuses() { savedStatuses = emptyMap() }
    fun removeUpdateBadge(id: String) { mutableAvailableRouterUpdateIds.update { it - id } }

    fun summaries(): List<RouterSavedSummary> =
        savedInventory.routers.map {
            it.copy(
                status = savedStatuses[it.id] ?: RouterSavedStatus.UNKNOWN,
                model = savedModels[it.id],
                packageVersion = savedVersions[it.id]
            )
        }

    suspend fun identify(identifyConnected: Boolean): RouterSavedIdentityMatch {
        val all = pairingStore.readAll()
        val match = try {
            discoverSavedRouterIdentity(
                transport,
                all,
                savedInventory.selectedId,
                checkOwner
            )
        } finally { all.forEach(RouterPairing::clear) }
        savedStatuses = match.statuses
        if (identifyConnected && match.pairingId != null && match.pairingId != savedInventory.selectedId) {
            beforeRouterSelection?.invoke()
            checkOwner()
            pairingStore.selectSaved(match.pairingId)
            checkOwner()
            refresh()
        }
        return match
    }

    suspend fun cachedVersion(saved: RouterPairing): String? = try {
        preferenceStore.readAuthenticatedVersion(saved.id, saved.identity.certificateSha256)
    } catch (_: IOException) { null }

    fun rememberPackageUpdateAvailability(availability: RouterUpdateAvailability) {
        val id = currentPairing()?.id ?: return
        mutableAvailableRouterUpdateIds.update { ids ->
            when (availability) {
                RouterUpdateAvailability.AVAILABLE -> ids + id
                RouterUpdateAvailability.CURRENT, RouterUpdateAvailability.UNSUPPORTED -> ids - id
                RouterUpdateAvailability.NOT_CHECKED, RouterUpdateAvailability.CHECK_FAILED -> ids
            }
        }
    }

    suspend fun rememberAuthenticatedVersion(version: String?) {
        val value = routerDiscoveryPackageVersion(version) ?: return
        val saved = currentPairing() ?: return
        checkOwner()
        try {
            preferenceStore.saveAuthenticatedVersion(
                saved.id,
                saved.identity.certificateSha256,
                value
            )
        } catch (_: IOException) { /* Public display metadata must not interrupt authenticated management. */ }
        checkOwner()
        savedVersions = savedVersions + (saved.id to value)
        versionChanged(value)
    }

    suspend fun rememberModel(saved: RouterPairing, model: String) {
        checkOwner()
        preferenceStore.saveAuthenticatedModel(saved.id, saved.identity.certificateSha256, model)
        checkOwner()
        savedModels = savedModels + (saved.id to model)
    }

    suspend fun refresh() {
        savedInventory = pairingStore.listSaved()
        checkOwner()
        val saved = pairingStore.readAll()
        try {
            savedModels = buildMap {
                saved.forEach { row ->
                    preferenceStore.readAuthenticatedModel(row.id, row.identity.certificateSha256)?.let { put(row.id, it) }
                }
            }
            savedVersions = buildMap {
                saved.forEach { row -> cachedVersion(row)?.let { put(row.id, it) } }
            }
            checkOwner()
        } finally { saved.forEach(RouterPairing::clear) }
    }
}
