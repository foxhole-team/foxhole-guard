package com.foxhole.guard.router.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterControlState

@Composable
internal fun RouterOfflineFilter(state: RouterControlState, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val hidden = state.preferences?.hideOfflineDevices != false
    com.foxhole.guard.ui.cli.settings.CliHintsSwitch(
        checked = hidden,
        enabled = enabled && !state.busy && state.preferences != null,
        compact = true,
        label = stringResource(R.string.guard_router_router_control_hide_offline),
        onChange = onChange,
    )
}
