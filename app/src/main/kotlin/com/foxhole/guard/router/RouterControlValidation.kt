package com.foxhole.guard.router

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

internal val ISO_COUNTRY_CODES: Set<String> = Locale.getISOCountries().toSet()

internal fun RouterPhoneTransferRequest.matches(selection: RouterProfileSelection): Boolean =
    profileId == selection.phoneProfileId && (optionId == null || optionId == selection.selectedOptionId)

internal fun RouterCountryDirectConfirmation.hasSameRouter(current: RouterControlState, currentGeneration: Long): Boolean =
    generation == currentGeneration && current.selectedRouterId == routerId && current.snapshot?.revision == revision

internal fun RouterCountryDirectConfirmation.hasSameRoute(current: RouterControlState, saved: RouterControlPreferences): Boolean =
    saved == preferences && current.routerCountryCode == detectedCountry &&
        routerCountryDirectControl(saved, current.routerCountryCode, current.snapshot).checked == wasEnabled

internal fun RouterControlState.alreadyRequested(before: RouterControlSnapshot, target: String?, enabled: Boolean): Boolean {
    val pending = vpnChange
    return when {
        pending != null -> pending.target == target
        enabled -> before.desiredServerId == target
        else -> before.desiredServerId == null && !before.connected
    }
}

internal fun RouterSavedInventory.hasUnselectedRouter(id: String): Boolean =
    selectedId != id && routers.any { it.id == id }

internal fun JsonObject.routerControlText(field: String): String? = (this[field] as? JsonPrimitive)?.takeIf {
    it.isString
}?.contentOrNull
