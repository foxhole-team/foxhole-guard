package com.foxhole.guard.ui

import androidx.lifecycle.viewModelScope
import com.foxhole.core.model.AccentColor
import com.foxhole.core.model.HomeAdditionalInfoCategory
import com.foxhole.core.model.InterfaceMode
import com.foxhole.guard.core.settings.updateAccentColor
import com.foxhole.guard.core.settings.updateActivityDockVisible
import com.foxhole.guard.core.settings.updateHideHints
import com.foxhole.guard.core.settings.updateHomeAdditionalInfoCategory
import com.foxhole.guard.core.settings.updateInterfaceMode
import com.foxhole.guard.core.settings.updateMonochromeEnabled
import com.foxhole.guard.core.settings.updatePixelArtEnabled
import com.foxhole.guard.core.settings.updateShowHomeAdditionalInfo
import kotlinx.coroutines.launch

internal fun HomeViewModel.onInterfaceModeSelected(value: InterfaceMode) {
    viewModelScope.launch { container.settingsRepository.updateInterfaceMode(value) }
}

internal fun HomeViewModel.onAccentColorSelected(value: AccentColor) {
    viewModelScope.launch {
        container.settingsRepository.updateAccentColor(value)
    }
}

internal fun HomeViewModel.onActivityDockVisibleChanged(value: Boolean) {
    viewModelScope.launch { container.settingsRepository.updateActivityDockVisible(value) }
}

internal fun HomeViewModel.onHideHintsChanged(value: Boolean) {
    viewModelScope.launch { container.settingsRepository.updateHideHints(value) }
}

internal fun HomeViewModel.onPixelArtEnabledChanged(value: Boolean) {
    viewModelScope.launch {
        container.settingsRepository.updatePixelArtEnabled(value)
    }
}

internal fun HomeViewModel.onShowHomeAdditionalInfoChanged(value: Boolean) {
    viewModelScope.launch {
        container.settingsRepository.updateShowHomeAdditionalInfo(value)
    }
}

internal fun HomeViewModel.onHomeAdditionalInfoCategorySelected(value: HomeAdditionalInfoCategory) {
    viewModelScope.launch {
        container.settingsRepository.updateHomeAdditionalInfoCategory(value)
    }
}

internal fun HomeViewModel.onMonochromeEnabledChanged(value: Boolean) {
    viewModelScope.launch { container.settingsRepository.updateMonochromeEnabled(value) }
}
