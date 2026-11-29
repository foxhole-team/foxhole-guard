package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicReference

internal class RouterRoutingControls(
    private val operations: RouterConnectedOperations,
    private val preferenceStore: RouterControlPreferenceStore,
    private val generation: () -> Long,
) {
    private val countryConfirmation = AtomicReference<RouterCountryDirectConfirmation?>()

    fun clearConfirmation() {
        countryConfirmation.set(null)
    }

    suspend fun setCountry(code: String, direct: Boolean) = operations.owned {
        if (code !in ISO_COUNTRY_CODES) unsupportedRouterAction()
        val preferences = requireNotNull(state.value.preferences)
        val selected = preferences.copy(countryCode = code, countrySitesDirect = direct, countryAuto = false)
        if (direct) {
            applyCountrySelection(selected)
        } else {
            preferenceStore.save(selected)
            checkOwner()
            publish(state.value.copy(preferences = selected))
        }
    }

    fun requestCountryDirectChange(direct: Boolean, manualCode: String? = null): RouterCountryDirectConfirmation? {
        val current = operations.state.value
        val preferences = current.preferences
        val snapshot = current.snapshot
        val routerId = current.selectedRouterId
        if (preferences == null || snapshot == null || routerId == null) return null
        if (current.busy || !current.controlsAvailable || !preferences.enabled) return null
        return requestedCountryConfirmation(current, preferences, snapshot, routerId, direct, manualCode)
            ?.also(countryConfirmation::set)
    }

    private fun requestedCountryConfirmation(
        current: RouterControlState,
        preferences: RouterControlPreferences,
        snapshot: RouterControlSnapshot,
        routerId: String,
        direct: Boolean,
        manualCode: String?,
    ): RouterCountryDirectConfirmation? {
        val control = routerCountryDirectControl(preferences, current.routerCountryCode, snapshot)
        val code = manualCode ?: (if (direct) control.enableCode else control.disableCode) ?: return null
        val unchanged = direct == control.checked && (manualCode == null || code == preferences.countryCode)
        if (code !in ISO_COUNTRY_CODES || unchanged) return null
        return RouterCountryDirectConfirmation(
            generation(), routerId, snapshot.revision, preferences,
            current.routerCountryCode, control.checked, code, manualCode != null, direct
        )
    }

    fun cancelCountryDirectChange(confirmation: RouterCountryDirectConfirmation) {
        countryConfirmation.compareAndSet(confirmation, null)
    }

    suspend fun confirmCountryDirectChange(confirmation: RouterCountryDirectConfirmation) = operations.owned {
        val current = state.value
        val preferences = current.preferences ?: conflictingRouterState()
        if (!countryConfirmation.compareAndSet(confirmation, null) || !confirmation.hasSameRouter(current, generation())) {
            conflictingRouterState()
        }
        if (!confirmation.hasSameRoute(current, preferences)) conflictingRouterState()
        val selected = preferences.copy(
            countryCode = confirmation.countryCode,
            countrySitesDirect = confirmation.turnOn,
            countryAuto = if (confirmation.manualCountry) false else preferences.countryAuto
        )
        if (confirmation.manualCountry && !confirmation.turnOn) {
            preferenceStore.save(selected)
            checkOwner()
            publish(state.value.copy(preferences = selected))
        } else {
            applyCountrySelection(selected)
        }
    }

    suspend fun setCountryDirect(direct: Boolean) = operations.owned {
        val preferences = requireNotNull(state.value.preferences)
        val current = state.value
        val control = routerCountryDirectControl(preferences, current.routerCountryCode, current.snapshot)
        val code = (if (direct) control.enableCode else control.disableCode)
            ?: unsupportedRouterAction()
        applyCountrySelection(preferences.copy(countryCode = code, countrySitesDirect = direct))
    }

    suspend fun setGamesDirect(routerId: String, revision: Long, enabled: Boolean) = operations.owned {
        val current = state.value
        val snapshot = current.snapshot
        if (current.selectedRouterId != routerId || snapshot == null || snapshot.revision != revision) {
            conflictingRouterState()
        }
        if (snapshot.gamesDirect == null || !routerCountryDirectControl(current.preferences, current.routerCountryCode, snapshot).checked) {
            unsupportedRouterAction()
        }
        val verified = updateRoutingSnapshot(snapshot) { api, session ->
            provisioner.setGamesDirect(api, session, snapshot, enabled)
        }
        publish(state.value.copy(snapshot = verified))
    }

    suspend fun setCountryAuto(enabled: Boolean) = operations.owned {
        val preferences = requireNotNull(state.value.preferences)
        val connection = requireConnection()
        val country = provisioner.routerCountry(connection.first, connection.second)
        checkOwner()
        publish(state.value.copy(routerCountryCode = country))
        val active = routerCountryDirectControl(
            preferences,
            state.value.routerCountryCode,
            state.value.snapshot
        ).checked
        val updated = preferences.copy(
            countryAuto = enabled,
            countrySitesDirect = active,
            countryCode = if (enabled) country ?: preferences.countryCode else preferences.countryCode
        )
        if (active && enabled && country != null) {
            applyCountrySelection(updated)
        } else {
            preferenceStore.save(updated)
            checkOwner()
            publish(state.value.copy(preferences = updated))
        }
    }

    private suspend fun RouterConnectedOperations.applyCountrySelection(preferences: RouterControlPreferences) {
        val current = requireNotNull(state.value.snapshot)
        val verified = updateRoutingSnapshot(current) { api, session ->
            provisioner.setCountryRule(api, session, current, preferences.countryCode, preferences.countrySitesDirect)
        }
        preferenceStore.save(preferences)
        checkOwner()
        publish(state.value.copy(snapshot = verified, preferences = preferences))
    }

    private suspend fun RouterConnectedOperations.updateRoutingSnapshot(
        current: RouterControlSnapshot,
        apply: suspend (RouterPanelApi, RouterPanelSession) -> RouterControlSnapshot,
    ): RouterControlSnapshot {
        val (api, session) = requireConnection()
        val verified = try {
            apply(api, session)
        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
            recoverRoutingSnapshot(api, session, current)
            throw failure
        }
        checkOwner()
        return verified
    }

    private suspend fun RouterConnectedOperations.recoverRoutingSnapshot(api: RouterPanelApi, session: RouterPanelSession, current: RouterControlSnapshot) {
        try {
            val observed = provisioner.snapshot(api, session)
            checkOwner()
            if (observed.revision >= current.revision) publish(state.value.copy(snapshot = observed))
        } catch (
            cancelled: CancellationException
        ) { throw cancelled } catch (_: Exception) { currentCoroutineContext().ensureActive() }
    }
}
