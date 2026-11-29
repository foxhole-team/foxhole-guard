package com.foxhole.guard.core.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class SettingsNavigationPreferences(private val storage: SettingsRepositoryStorage) {
    private val routerHomeShortcutVisibleMutable = MutableStateFlow(storage.readRouterHomeShortcutVisible())
    private val routerDockShortcutVisibleMutable = MutableStateFlow(storage.readRouterDockShortcutVisible())
    private val dockOptionalOrderMutable = MutableStateFlow(storage.readDockOptionalOrder())

    internal val dockOptionalOrder: StateFlow<List<String>>
        get() = dockOptionalOrderMutable

    internal fun updateDockOptionalOrder(value: List<String>) {
        val normalized = value.filter { it in setOf("WEBAPPS", "STATS", "ROUTER", "MAP") }.distinct()
        if (dockOptionalOrderMutable.value == normalized) return
        storage.writeDockOptionalOrder(normalized)
        dockOptionalOrderMutable.value = normalized
    }

    internal val routerHomeShortcutVisible: StateFlow<Boolean>
        get() = routerHomeShortcutVisibleMutable

    internal fun updateRouterHomeShortcutVisible(value: Boolean) {
        storage.writeRouterHomeShortcutVisible(value)
        routerHomeShortcutVisibleMutable.value = value
    }

    internal val routerDockShortcutVisible: StateFlow<Boolean>
        get() = routerDockShortcutVisibleMutable

    internal fun updateRouterDockShortcutVisible(value: Boolean) {
        storage.writeRouterDockShortcutVisible(value)
        routerDockShortcutVisibleMutable.value = value
    }
}
