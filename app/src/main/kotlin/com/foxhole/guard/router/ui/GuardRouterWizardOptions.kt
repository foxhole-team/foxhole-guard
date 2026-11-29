package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.GuardRouterProfileSummary
import com.foxhole.guard.router.RouterUpdateFailureReason
import com.foxhole.guard.router.RouterWizardOptions
import com.foxhole.guard.ui.cli.components.CliBottomSheet
import com.foxhole.guard.ui.cli.components.CliButton
import java.util.Locale

@Composable
internal fun RouterOptionsContent(
    options: RouterWizardOptions,
    profiles: List<GuardRouterProfileSummary>,
    enabled: Boolean,
    supportsHome: Boolean,
    supportsRemote: Boolean,
    setupCompleted: Boolean,
    serverInstalled: Boolean,
    autoUpdateUnconfirmed: Boolean,
    autoUpdateFailure: RouterUpdateFailureReason?,
    onChange: (RouterWizardOptions) -> Unit,
) {
    RouterCompletedOptions(options, enabled, setupCompleted, autoUpdateUnconfirmed, autoUpdateFailure, onChange)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        GuardRouterTableRow(Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.lin_profiles), null, Modifier.size(20.dp))
            Text(
                stringResource(R.string.guard_router_vpn_router_profile_title),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            GuardRouterHelpButton(
                R.string.guard_router_vpn_router_profile_title,
                R.string.guard_router_router_help_profile
            )
        }
        GuardRouterProfileDropdown(profiles, options.profileId, enabled) { onChange(options.copy(profileId = it)) }
        HorizontalDivider()
        GuardRouterTableRow(Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.lin_globe), null, Modifier.size(20.dp))
            Text(
                stringResource(R.string.guard_router_router_review_local_traffic),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            GuardRouterCountryFlag(
                options.countryCode,
                enabled,
                onSelect = { onChange(options.copy(countryCode = it, countryAuto = false)) },
                autoSelected = options.countryAuto,
                onAuto = { onChange(options.copy(countryAuto = true)) }
            )
            GuardRouterHelpButton(
                R.string.guard_router_router_review_local_traffic,
                R.string.guard_router_router_help_country_source
            )
            GuardRouterSwitch(
                options.countrySitesDirect,
                onCheckedChange = {
                    onChange(options.copy(countrySitesDirect = it))
                },
                enabled = enabled
            )
        }
        HorizontalDivider()
        RouterHomeOptions(options, enabled, supportsHome, supportsRemote, setupCompleted, serverInstalled, onChange)
    }
}

@Composable
internal fun RouterSetupLicenseChoice(
    accepted: Boolean,
    enabled: Boolean,
    licenseGeneration: Long,
    hideAcceptedChoice: Boolean = false,
    onChange: (Boolean) -> Unit
) {
    var expanded by remember(licenseGeneration) { mutableStateOf(false) }
    if (!hideAcceptedChoice || !accepted) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CliButton(
                label = stringResource(R.string.guard_router_setup_license_title),
                onClick = { expanded = true },
                modifier = Modifier,
                enabled = enabled,
                filled = false,
            )
        }
    }
    if (expanded) {
        CliBottomSheet(
            onDismiss = { expanded = false },
            title = stringResource(R.string.guard_router_setup_license_title),
            icon = R.drawable.lin_info,
            footerContent = { RouterLicenseAcceptedRow(accepted, enabled, onChange) }
        ) {
            Text(stringResource(R.string.guard_router_setup_license_body), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun RouterLicenseAcceptedRow(accepted: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    GuardRouterTableRow(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.toggleable(
            value = accepted,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = onChange
        )
    ) {
        Icon(painterResource(R.drawable.lin_info), null, Modifier.size(20.dp))
        Text(
            stringResource(R.string.guard_router_setup_license_accept),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
        Checkbox(checked = accepted, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun RouterLocalRoutingChoice(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    GuardRouterTableRow(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = onChange
        )
    ) {
        Icon(painterResource(R.drawable.lin_power), null, Modifier.size(20.dp))
        Text(
            stringResource(R.string.guard_router_router_setup_all_lan_vpn),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
        GuardRouterHelpButton(
            R.string.guard_router_router_setup_all_lan_vpn,
            R.string.guard_router_router_setup_all_lan_vpn_help
        )
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun RouterAutoUpdateChoice(options: RouterWizardOptions, enabled: Boolean, onChange: (Boolean) -> Unit) {
    GuardRouterTableRow(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.toggleable(
            value = options.autoUpdateEnabled,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = onChange
        )
    ) {
        Icon(painterResource(R.drawable.lin_update), null, Modifier.size(20.dp))
        Text(
            stringResource(R.string.guard_router_vpn_router_setup_auto_updates),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
        Checkbox(checked = options.autoUpdateEnabled, onCheckedChange = null, enabled = enabled)
    }
    Text(stringResource(R.string.guard_router_router_updates_scope), style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.guard_router_router_updates_auto_help), style = MaterialTheme.typography.bodySmall)
}

internal fun knownRouterHomeCountry(code: String?): String? = code?.uppercase(Locale.ROOT)?.takeIf {
    it in Locale.getISOCountries()
}

@Composable
private fun RouterHelpLabel(title: Int, help: Int) {
    GuardRouterTableRow(Modifier.fillMaxWidth()) {
        Icon(painterResource(R.drawable.lin_globe), null, Modifier.size(20.dp))
        Text(
            stringResource(title),
            Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium
        )
        GuardRouterHelpButton(title, help)
    }
}

@Composable
internal fun RouterCheckRow(
    label: Int,
    help: Int,
    checked: Boolean,
    enabled: Boolean,
    showHelp: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    GuardRouterTableRow(Modifier.fillMaxWidth()) {
        val icon = when (label) {
            R.string.guard_router_vpn_router_auto_home, R.string.router_home_server, R.string.router_smart_title,
            R.string.guard_router_router_control_home_vpn -> R.drawable.lin_router
            R.string.guard_router_router_review_direct_ip -> R.drawable.lin_globe
            R.string.guard_router_router_review_phone_profile -> R.drawable.lin_profiles
            else -> R.drawable.lin_power
        }
        Icon(painterResource(icon), null, Modifier.size(20.dp))
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (showHelp) GuardRouterHelpButton(label, help)
        GuardRouterSwitch(checked, onCheckedChange = onChange, enabled = enabled)
    }
}

private fun wizardAutoUpdateFailureLabel(reason: RouterUpdateFailureReason): Int = when (reason) {
    RouterUpdateFailureReason.UNSUPPORTED_TARGET -> R.string.guard_router_router_updates_unsupported
    RouterUpdateFailureReason.NOT_CHECKED -> R.string.guard_router_router_updates_not_checked
    RouterUpdateFailureReason.RELEASE_UNAVAILABLE -> R.string.guard_router_router_updates_release_unavailable
    RouterUpdateFailureReason.AUTHENTICATION_FAILED -> R.string.guard_router_router_updates_auth_failed
    RouterUpdateFailureReason.STALE_PLAN, RouterUpdateFailureReason.STALE_SESSION -> R.string.guard_router_router_updates_stale
    RouterUpdateFailureReason.BUSY -> R.string.guard_router_router_engines_busy
    RouterUpdateFailureReason.NO_SPACE -> R.string.guard_router_router_updates_no_space
    RouterUpdateFailureReason.DOWNLOAD_FAILED -> R.string.guard_router_router_updates_download_failed
    RouterUpdateFailureReason.PACKAGE_VERIFICATION_FAILED, RouterUpdateFailureReason.DOWNGRADE_REJECTED,
    RouterUpdateFailureReason.VERSION_IDENTITY_CONFLICT -> R.string.guard_router_router_updates_verification_failed
    RouterUpdateFailureReason.ROLLBACK_UNAVAILABLE -> R.string.guard_router_router_updates_rollback_unavailable
    RouterUpdateFailureReason.RAM_STAGE_UNAVAILABLE -> R.string.guard_router_router_updates_ram_unavailable
    RouterUpdateFailureReason.ROUTER_UNAVAILABLE -> R.string.guard_router_router_updates_unreachable
    RouterUpdateFailureReason.RECOVERY_REQUIRED -> R.string.guard_router_router_engines_recovery
    RouterUpdateFailureReason.LEGACY_CONNECTION_ACTIVE -> R.string.guard_router_router_updates_disconnect_before_update
    RouterUpdateFailureReason.INVALID_REQUEST -> R.string.guard_router_router_updates_invalid_response
}

@Composable
private fun RouterCompletedOptions(
    options: RouterWizardOptions,
    enabled: Boolean,
    setupCompleted: Boolean,
    autoUpdateUnconfirmed: Boolean,
    autoUpdateFailure: RouterUpdateFailureReason?,
    onChange: (RouterWizardOptions) -> Unit,
) {
    if (setupCompleted) {
        RouterAutoUpdateChoice(
            options,
            enabled && !autoUpdateUnconfirmed
        ) { onChange(options.copy(autoUpdateEnabled = it)) }
        autoUpdateFailure?.let {
            Text(stringResource(wizardAutoUpdateFailureLabel(it)), color = MaterialTheme.colorScheme.error)
        }
        if (autoUpdateUnconfirmed) {
            Text(
                stringResource(R.string.guard_router_vpn_router_setup_auto_unknown),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun RouterHomeOptions(
    options: RouterWizardOptions,
    enabled: Boolean,
    supportsHome: Boolean,
    supportsRemote: Boolean,
    setupCompleted: Boolean,
    serverInstalled: Boolean,
    onChange: (RouterWizardOptions) -> Unit,
) {
    val showServerOptions = !setupCompleted || serverInstalled
    if (supportsHome && showServerOptions) {
        RouterHomeDetectionOption(options, enabled, setupCompleted, onChange)
    }
    if (supportsRemote && showServerOptions) {
        if (setupCompleted) {
            RouterCheckRow(
                R.string.guard_router_router_control_home_vpn,
                R.string.guard_router_router_control_home_vpn_help,
                options.publicIp && options.createRemoteProfile,
                enabled
            ) { checked ->
                onChange(
                    options.copy(
                        publicIp = checked,
                        createRemoteProfile = checked,
                        homeAutodetection = if (checked) options.homeAutodetection else false
                    )
                )
            }
            if (options.publicIp && options.createRemoteProfile) {
                Text(
                    stringResource(R.string.router_server_public_ip),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        } else {
            RouterCheckRow(
                R.string.guard_router_router_review_direct_ip,
                R.string.guard_router_router_help_public_ip,
                options.publicIp,
                enabled
            ) {
                onChange(options.copy(publicIp = it, createRemoteProfile = it && options.createRemoteProfile))
            }
            if (options.publicIp) {
                RouterHelpLabel(
                    R.string.guard_router_router_review_remote_settings,
                    R.string.guard_router_router_review_remote_help
                )
                RouterCheckRow(
                    R.string.guard_router_router_review_phone_profile,
                    R.string.guard_router_router_review_remote_help,
                    options.createRemoteProfile,
                    enabled,
                    showHelp = false
                ) { onChange(options.copy(createRemoteProfile = it)) }
            }
        }
    }
}

@Composable
private fun RouterHomeDetectionOption(
    options: RouterWizardOptions,
    enabled: Boolean,
    setupCompleted: Boolean,
    onChange: (RouterWizardOptions) -> Unit,
) {
    RouterCheckRow(
        R.string.router_smart_title,
        R.string.guard_router_router_control_home_help,
        options.homeAutodetection,
        enabled && (!setupCompleted || options.publicIp && options.createRemoteProfile)
    ) {
        onChange(options.copy(homeAutodetection = it))
    }
}
