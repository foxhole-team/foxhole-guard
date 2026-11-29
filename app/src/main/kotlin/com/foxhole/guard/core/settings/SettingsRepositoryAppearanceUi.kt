package com.foxhole.guard.core.settings

import com.foxhole.core.model.AccentColor
import com.foxhole.core.model.HomeAdditionalInfoCategory
import com.foxhole.core.model.InterfaceMode
import com.foxhole.core.model.UiSettings

internal suspend fun SettingsRepository.updateInterfaceMode(value: InterfaceMode) =
    update { it.copy(ui = it.ui.copy(interfaceMode = value)) }

suspend fun SettingsRepository.updateAccentColor(value: AccentColor) =
    update { it.copy(ui = it.ui.copy(accentColor = value)) }

internal suspend fun SettingsRepository.updateActivityDockVisible(value: Boolean) =
    update { it.copy(ui = it.ui.copy(activityDockOverride = value)) }

internal suspend fun SettingsRepository.updateHideHints(value: Boolean) =
    update { it.copy(ui = it.ui.copy(hideHints = value)) }

suspend fun SettingsRepository.updatePixelArtEnabled(value: Boolean) =
    update { it.copy(ui = it.ui.copy(pixelArtEnabled = value)) }

suspend fun SettingsRepository.updateShowHomeAdditionalInfo(value: Boolean) =
    update { it.copy(ui = it.ui.copy(showHomeAdditionalInfo = value)) }

suspend fun SettingsRepository.updateHomeAdditionalInfoCategory(value: HomeAdditionalInfoCategory) =
    update { it.copy(ui = it.ui.copy(homeAdditionalInfoCategory = value)) }

suspend fun SettingsRepository.updateMonochromeEnabled(value: Boolean) =
    update { it.copy(ui = it.ui.copy(monochromeEnabled = value)) }

internal fun UiSettings.withUpdateNoticeChoices(
    monochromeEnabled: Boolean,
    contentId: String,
    revision: Long,
): UiSettings {
    val acknowledged = normalizedUpdateNoticeAcknowledgement()
    return acknowledged.copy(
        monochromeEnabled = monochromeEnabled,
        updateNoticeAcknowledgedContentId =
        if (acknowledged.updateNoticeAcknowledgedRevision > revision) acknowledged.updateNoticeAcknowledgedContentId else contentId,
        updateNoticeAcknowledgedRevision = maxOf(acknowledged.updateNoticeAcknowledgedRevision, revision),
    )
}

internal suspend fun SettingsRepository.applyUpdateNoticeChoice(
    monochromeEnabled: Boolean,
    contentId: String,
    revision: Long,
) = update { it.copy(ui = it.ui.withUpdateNoticeChoices(monochromeEnabled, contentId, revision)) }

suspend fun SettingsRepository.updateSuppressProfileSwipeReconnectConfirm(value: Boolean) =
    update { it.copy(ui = it.ui.copy(suppressProfileSwipeReconnectConfirm = value)) }

suspend fun SettingsRepository.updateSuppressTrafficClearConfirm(value: Boolean) =
    update { it.copy(ui = it.ui.copy(suppressTrafficClearConfirm = value)) }

suspend fun SettingsRepository.updateSuppressFirewallEnableWarning(value: Boolean) =
    update { it.copy(ui = it.ui.copy(suppressFirewallEnableWarning = value)) }

suspend fun SettingsRepository.updateBlurEffectsEnabled(value: Boolean) =
    update { it.copy(ui = it.ui.copy(blurEffectsEnabled = value)) }

suspend fun SettingsRepository.updateMonochromeTorTheme(value: Boolean) =
    update { it.copy(ui = it.ui.copy(monochromeTorTheme = value)) }

suspend fun SettingsRepository.updateMapWidgetMapOnRight(value: Boolean) =
    update { it.copy(ui = it.ui.copy(mapWidgetMapOnRight = value)) }

suspend fun SettingsRepository.updateInterfaceSettingsExpanded(value: Boolean) =
    update { it.copy(ui = it.ui.copy(interfaceSettingsExpanded = value)) }

suspend fun SettingsRepository.updateLayoutEditingEnabled(value: Boolean) =
    update { it.copy(ui = it.ui.copy(layoutEditingEnabled = value)) }

suspend fun SettingsRepository.updateAlphaNoticeShownVersionCode(value: Int) =
    update { it.copy(ui = it.ui.copy(alphaNoticeShownVersionCode = value)) }
