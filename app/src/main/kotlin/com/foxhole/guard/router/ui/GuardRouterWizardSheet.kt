package com.foxhole.guard.router.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.foxhole.guard.R
import com.foxhole.guard.router.GuardRouterProfileSummary
import com.foxhole.guard.router.ROUTER_PIN_DIGITS
import com.foxhole.guard.router.RouterInstallCatalog
import com.foxhole.guard.router.RouterInstallProgress
import com.foxhole.guard.router.RouterInstallProgressStage
import com.foxhole.guard.router.RouterInstallProtocol
import com.foxhole.guard.router.RouterStorageMode
import com.foxhole.guard.router.RouterWizardError
import com.foxhole.guard.router.RouterWizardPath
import com.foxhole.guard.router.RouterWizardStage
import com.foxhole.guard.router.RouterWizardState
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.components.CliButton
import com.foxhole.guard.ui.cli.components.LocalCliBottomSheetDismissRequest
import kotlinx.coroutines.launch

@Composable
internal fun GuardRouterWizardSheet(
    state: RouterWizardState,
    profiles: List<GuardRouterProfileSummary>,
    supportsHomeAutodetection: Boolean,
    supportsRemoteProfile: Boolean,
    installationCatalog: RouterInstallCatalog?,
    actions: RouterWizardActions,
    onClose: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    RouterWizardLifecycle(actions)
    val pins = remember(state.options.licenseGeneration, state.address) { RouterWizardPins() }
    DisposableEffect(pins) { onDispose { pins.clear() } }
    val pinCooldownSeconds by rememberRouterPinCooldown(state.pinCooldownUntilMs)
    val addressBinding = rememberSaveable(
        state.options.licenseGeneration,
        state.address
    ) { mutableStateOf(state.address) }
    var address by addressBinding
    val keyboard = LocalSoftwareKeyboardController.current
    val manualAddressBinding = rememberSaveable { mutableStateOf<String?>(null) }
    var manualAddress by manualAddressBinding
    val canCheckAddress = com.foxhole.guard.router.routerLanAddress(address) != null
    fun inspectAddress(candidate: String, inspect: (String) -> Unit) {
        inspectManualRouterAddress(candidate, keyboard, { manualAddress = it }, inspect)
    }
    val choice = remember(installationCatalog?.sha256, state.installSelection) {
        RouterWizardChoice(
            state.installSelection?.protocols ?: installationCatalog?.defaultSelection?.protocols.orEmpty(),
            state.installSelection?.includeServer ?: false,
        )
    }
    var showServerInstallConfirmation by remember(installationCatalog?.sha256, state.stage) { mutableStateOf(false) }
    val discoveredPackageVersion = state.installedVersionAtAddress()
    AnimatedContent(
        targetState = state.stage,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            GuardRouterSheetMotion.pageTransition(animateSize = false)
        },
        label = "router-wizard"
    ) { stage ->
        val enabled = stage == state.stage && !state.busy
        val manualSearchPage = manualAddress != null && stage in setOf(RouterWizardStage.ADDRESS, RouterWizardStage.IDENTITY)
        val failed = stage == RouterWizardStage.ADDRESS && state.error?.isInlineRouterSearchError() == true
        if (GuardWizardAddressOrSearch(state, actions, onClose, onBack, addressBinding, manualAddressBinding, ::inspectAddress, manualSearchPage, failed)) return@AnimatedContent
        when (stage) {
            RouterWizardStage.LOGIN -> RouterWizardLogin(
                state,
                actions,
                discoveredPackageVersion,
                stage == state.stage,
                !enabled,
                onClose,
                onBack
            )
            else -> RouterWizardContent(
                if (stage == RouterWizardStage.ADDRESS) R.string.router_manual_address_title else R.string.guard_router_vpn_router,
                if (stage == RouterWizardStage.ADDRESS) R.drawable.lin_globe else R.drawable.lin_router,
                packageVersion = discoveredPackageVersion,
                busy = state.busy,
                addressEntry = stage == RouterWizardStage.ADDRESS,
                footer = {
                    RouterWizardFooter(stage, state, enabled, actions, installationCatalog, choice, pins, pinCooldownSeconds, canCheckAddress, onBack, onClose) {
                        inspectAddress(address, actions.inspect)
                    }
                },
            ) {
                RouterWizardStepContent(
                    stage,
                    state,
                    enabled,
                    installationCatalog,
                    actions,
                    addressEntry = {
                        RouterWizardAddressEntry(
                            state,
                            actions,
                            addressBinding,
                            canCheckAddress,
                            ::inspectAddress,
                            enabled
                        )
                    },
                    protocolChoices = {
                        RouterWizardProtocolChoices(state, enabled, installationCatalog, actions, choice) {
                            showServerInstallConfirmation = true
                        }
                    },
                    setupOptions = {
                        RouterWizardOptionsAndPin(state, enabled, actions, profiles, supportsHomeAutodetection, supportsRemoteProfile, pins, pinCooldownSeconds, choice)
                    },
                )
                state.installProgress?.let { RouterInstallationProgress(it) }
            }
        }
    }
    if (showServerInstallConfirmation) {
        RouterWizardConfirmServer(state, installationCatalog, choice) { showServerInstallConfirmation = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouterInitialPinFields(pin: TextFieldState, repeat: TextFieldState, enabled: Boolean) {
    Text(stringResource(R.string.guard_router_vpn_router_change_pin_note), style = MaterialTheme.typography.bodySmall)
    for ((field, label) in listOf(
        pin to R.string.guard_router_router_setup_pin,
        repeat to R.string.guard_router_router_setup_pin_repeat
    )) {
        OutlinedSecureTextField(
            state = field,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            inputTransformation = InputTransformation.maxLength(ROUTER_PIN_DIGITS),
            textObfuscationMode = TextObfuscationMode.Hidden,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center),
            labelPosition = androidx.compose.material3.TextFieldLabelPosition.Attached(
                minimizedAlignment = Alignment.CenterHorizontally,
                expandedAlignment = Alignment.CenterHorizontally,
            ),
            label = { Text(stringResource(label)) },
        )
    }
}

@Composable
private fun RouterFullButton(label: Int, enabled: Boolean, onClick: () -> Unit) {
    CliButton(
        label = stringResource(label),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(
            min = if (label == R.string.router_manual_check_connection) com.foxhole.guard.ui.cli.home.CliPrimaryHomeButtonHeight else 48.dp
        ),
        enabled = enabled,
        color = routerConnectColor(),
        filled = true,
    )
}

internal fun routerWizardErrorLabel(error: RouterWizardError): Int = when (error) {
    RouterWizardError.WIFI -> R.string.guard_router_vpn_router_error_wifi
    RouterWizardError.VPN_ACTIVE -> R.string.guard_router_vpn_router_error_active_vpn
    RouterWizardError.HOME_VPN -> R.string.guard_router_vpn_router_error_home_vpn
    RouterWizardError.LOCAL_NETWORK_PERMISSION -> R.string.guard_router_vpn_router_error_local_network_permission
    RouterWizardError.SSH_UNAVAILABLE -> R.string.guard_router_vpn_router_error_ssh
    RouterWizardError.ADDRESS -> R.string.guard_router_vpn_router_error_address
    RouterWizardError.IDENTITY -> R.string.guard_router_vpn_router_error_identity
    RouterWizardError.PASSWORD -> R.string.guard_router_vpn_router_error_password
    RouterWizardError.PIN -> R.string.guard_router_vpn_router_error_pin
    RouterWizardError.LOCKED -> R.string.guard_router_vpn_router_error_locked
    RouterWizardError.UNSUPPORTED -> R.string.guard_router_vpn_router_error_unsupported
    RouterWizardError.STORAGE -> R.string.guard_router_vpn_router_error_storage
    RouterWizardError.INSTALL -> R.string.guard_router_vpn_router_error_install
    RouterWizardError.NETWORK -> R.string.guard_router_vpn_router_error_network
    RouterWizardError.SAVE -> R.string.guard_router_vpn_router_error_save
    RouterWizardError.PROFILE -> R.string.guard_router_vpn_router_error_profile
    RouterWizardError.PROFILE_EXPORT -> R.string.guard_router_vpn_error_export_profile
    RouterWizardError.UNAVAILABLE -> R.string.guard_router_vpn_router_error_unavailable
    RouterWizardError.LICENSE -> R.string.guard_router_setup_license_required
    RouterWizardError.LIMIT -> R.string.guard_router_vpn_router_error_limit
}

@Composable
private fun RouterInstallationProgress(progress: RouterInstallProgress) {
    val percent = progress.percent
    if (percent == null) {
        RouterPixelLoader(Modifier.fillMaxWidth())
    } else {
        key(progress.stage, progress.totalBytes) {
            val displayed by animateFloatAsState(
                percent / 100f,
                GuardRouterSheetMotion.fastEffectsSpec(),
                label = "router-install-progress"
            )
            LinearProgressIndicator(progress = { displayed }, modifier = Modifier.fillMaxWidth())
            Text(
                stringResource(R.string.guard_router_router_review_progress_percent, percent),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
    Text(
        stringResource(
            when (progress.stage) {
                RouterInstallProgressStage.DOWNLOAD -> if (progress.viaDevice) R.string.guard_router_router_updates_device_download else R.string.guard_router_router_review_progress_download
                RouterInstallProgressStage.UPLOAD -> R.string.guard_router_router_review_progress_upload
                RouterInstallProgressStage.INSTALL -> R.string.guard_router_router_review_progress_install
                RouterInstallProgressStage.CHECK -> R.string.guard_router_router_review_progress_check
            }
        ).uppercase(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]),
        style = MaterialTheme.typography.bodyMedium
    )
}

@Composable
private fun GuardRouterInstallSummary(state: RouterWizardState, catalog: RouterInstallCatalog?) {
    val showServer = catalog?.schema == 2
    val showUpdates = state.path == RouterWizardPath.SETUP
    val protocols = RouterInstallProtocol.entries.filter { it in state.installSelection?.protocols.orEmpty() }
    Text(
        stringResource(R.string.guard_router_router_review_install_summary),
        style = MaterialTheme.typography.titleMedium
    )
    GuardRouterReviewTable(
        rows = listOfNotNull(
            "OpenWrt" to state.openWrtVersion,
            stringResource(R.string.guard_router_router_review_architecture) to state.architecture,
            stringResource(R.string.guard_router_router_review_protocols) to protocols.joinToString(" · ") { it.label },
            if (showServer) {
                stringResource(R.string.router_home_server) to stringResource(
                    if (state.installSelection?.includeServer == true) R.string.guard_router_vpn_router_install_server_yes else R.string.guard_router_vpn_router_install_server_no
                )
            } else {
                null
            },
            stringResource(R.string.guard_router_router_review_storage) to stringResource(
                if (state.storageMode == RouterStorageMode.RAM) R.string.guard_router_vpn_router_ram else R.string.guard_router_vpn_router_flash
            ),
            if (showUpdates) {
                stringResource(R.string.guard_router_vpn_router_setup_auto_updates) to stringResource(
                    if (state.options.autoUpdateEnabled) R.string.guard_router_vpn_router_setup_auto_on else R.string.guard_router_vpn_router_setup_auto_off
                )
            } else {
                null
            },
        ),
        icons = listOfNotNull(
            R.drawable.lin_settings,
            R.drawable.lin_settings,
            R.drawable.lin_power,
            if (showServer) R.drawable.lin_profiles else null,
            R.drawable.lin_update,
            if (showUpdates) R.drawable.lin_update else null,
        ),
    )
}

@Composable
private fun RouterWizardContent(
    title: Int,
    icon: Int,
    packageVersion: String?,
    busy: Boolean,
    actions: @Composable RowScope.() -> Unit = {},
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    addressEntry: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(
        Modifier.fillMaxSize().imePadding().padding(
            start = CliSpacing.md,
            end = CliSpacing.md,
            top = CliSpacing.xs,
            bottom = if (footer == null) CliSpacing.xs else LocalGuardRouterFooterGap.current
        )
    ) {
        val compact = maxHeight < 420.dp
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (addressEntry) {
                com.foxhole.guard.ui.cli.components.CliScreenHeader(label = stringResource(title), icon = icon)
            } else {
                Row(
                    Modifier.fillMaxWidth().offset(x = com.foxhole.guard.ui.cli.components.CliTrailingIconInset),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    if (busy) {
                        val working = stringResource(R.string.guard_router_vpn_working)
                        RouterPixelLoader(Modifier.size(20.dp), label = working)
                    }

                    actions()
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().then(LocalGuardRouterSheetBodyGestures.current)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp)
            ) {
                if (!addressEntry) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Image(
                            com.foxhole.guard.ui.launcher.foxCoatPainter(),
                            null,
                            Modifier.size(if (compact) 48.dp else 68.dp),
                            contentScale = ContentScale.Fit
                        )
                        Text(
                            stringResource(R.string.guard_router_router_login_brand),
                            Modifier.fillMaxWidth(),
                            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                        if (packageVersion != null) {
                            Text(
                                stringResource(R.string.guard_router_router_login_version, packageVersion),
                                Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(
                                top = 8.dp
                            ).semantics(mergeDescendants = true) { heading() },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                        ) {
                            Icon(painterResource(icon), null, Modifier.size(20.dp))
                            Text(
                                stringResource(title),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                content()
            }
            if (footer != null) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp).then(LocalGuardRouterSheetBodyGestures.current),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = footer
                )
            }
        }
    }
}

@Composable
@Suppress("UNUSED_PARAMETER")
internal fun GuardRouterWizardNavigationFooter(backEnabled: Boolean, onBack: (() -> Unit)?, onClose: (() -> Unit)?) {
    if (onClose != null) {
        CliButton(
            label = stringResource(R.string.guard_router_vpn_cancel),
            onClick = onClose,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = true,
            color = com.foxhole.guard.ui.cli.LocalCliColors.current.err,
            filled = false,
        )
    }
}

@Composable
private fun RouterWizardLifecycle(actions: RouterWizardActions) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentActions = rememberUpdatedState(actions)
    val lifecycleScope = rememberCoroutineScope()
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> lifecycleScope.launch { currentActions.value.foreground?.invoke() }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> currentActions.value.background?.invoke()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            currentActions.value.background?.invoke()
        }
    }
}

private class RouterWizardPins {
    val initialPin = TextFieldState()
    val repeatedPin = TextFieldState()

    fun ready(): Boolean =
        initialPin.text.length == ROUTER_PIN_DIGITS && initialPin.text.all { it in '0'..'9' } &&
            repeatedPin.text.length == ROUTER_PIN_DIGITS && initialPin.text.indices.all {
                initialPin.text[it] == repeatedPin.text[it]
            }

    fun clear() {
        initialPin.edit { replace(0, length, "") }
        repeatedPin.edit { replace(0, length, "") }
    }

    fun consume(required: Boolean): CharArray? {
        val secret = if (required) CharArray(initialPin.text.length) { initialPin.text[it] } else null
        clear()
        return secret
    }
}

private class RouterWizardChoice(initialProtocols: Set<RouterInstallProtocol>, initialServer: Boolean) {
    val protocols = mutableStateOf(initialProtocols)
    val includeServer = mutableStateOf(initialServer)
}

@Composable
private fun ColumnScope.RouterWizardFooter(
    stage: RouterWizardStage,
    state: RouterWizardState,
    enabled: Boolean,
    actions: RouterWizardActions,
    installationCatalog: RouterInstallCatalog?,
    choice: RouterWizardChoice,
    pins: RouterWizardPins,
    pinCooldownSeconds: Int,
    canCheckAddress: Boolean,
    onBack: (() -> Unit)?,
    onClose: (() -> Unit)?,
    inspectAddress: () -> Unit,
) {
    when (stage) {
        RouterWizardStage.ADDRESS -> RouterFullButton(
            R.string.router_manual_check_connection,
            enabled && canCheckAddress
        ) {
            inspectAddress()
        }
        RouterWizardStage.IDENTITY -> Unit
        RouterWizardStage.PIN_SETUP_REQUIRED -> actions.openRouterSetup?.let { open ->
            RouterFullButton(R.string.guard_router_router_review_open_router_setup, enabled, open)
        }
        RouterWizardStage.COMPATIBILITY -> RouterCompatibilityActions(actions, enabled, onBack, onClose)
        RouterWizardStage.PROTOCOLS -> RouterProtocolConfirmationButton(enabled, actions, installationCatalog, choice)
        RouterWizardStage.INSTALL -> RouterFullButton(
            R.string.guard_router_vpn_router_install,
            enabled && state.installationAllowed(),
            actions.install
        )
        RouterWizardStage.OPTIONS, RouterWizardStage.NEW_PIN -> RouterFullButton(
            if (state.autoUpdateUnconfirmed) R.string.guard_router_router_updates_status else R.string.guard_router_vpn_router_done,
            enabled && state.canFinishWizard(pins, pinCooldownSeconds),
        ) {
            actions.finish(pins.consume(state.initialPinRequired))
        }
        else -> Unit
    }
    GuardRouterWizardNavigationFooter(enabled, onBack, onClose)
}

@Composable
private fun ColumnScope.RouterWizardProtocolChoices(
    state: RouterWizardState,
    enabled: Boolean,
    installationCatalog: RouterInstallCatalog?,
    actions: RouterWizardActions,
    choice: RouterWizardChoice,
    requestServerConfirmation: () -> Unit,
) {
    var protocols by choice.protocols
    var includeServer by choice.includeServer
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        GuardRouterTableRow(Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.lin_power), null, Modifier.size(20.dp))
            Text(
                stringResource(R.string.guard_router_vpn_router_install_protocols),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            GuardRouterHelpButton(
                R.string.guard_router_vpn_router_install_protocols,
                R.string.guard_router_router_help_protocols
            )
        }
        GuardRouterProtocolDropdown(installationCatalog, protocols, enabled) { protocols = it }
    }
    if (installationCatalog?.schema == 2) {
        RouterCheckRow(
            R.string.router_home_server,
            R.string.guard_router_router_help_install_server,
            includeServer,
            enabled
        ) { checked ->
            if (checked) requestServerConfirmation() else includeServer = false
        }
    }
    if (state.path == RouterWizardPath.SETUP) {
        RouterAutoUpdateChoice(state.options, enabled) {
            actions.options(state.options.copy(autoUpdateEnabled = it))
        }
    }
    if (protocols.isNotEmpty() && installationCatalog?.accepts(protocols, includeServer) != true) {
        Text(
            stringResource(R.string.guard_router_vpn_router_protocol_combination_unavailable),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun ColumnScope.RouterWizardCompatibilityDetails(
    state: RouterWizardState,
    installationCatalog: RouterInstallCatalog?,
) {
    Text(
        stringResource(R.string.router_setup_compatibility_title),
        style = MaterialTheme.typography.titleMedium
    )
    val versions = (
        installationCatalog?.variants.orEmpty().flatMap { it.supportedOpenWrt } +
            installationCatalog?.compactPlatforms.orEmpty().flatMap { it.supportedOpenWrt }
        ).distinct().sorted()
    GuardRouterReviewTable(
        listOf(
            "OpenWrt" to state.openWrtVersion,
            stringResource(R.string.guard_router_router_review_architecture) to state.architecture,
            stringResource(R.string.router_setup_supported_versions) to versions.joinToString(" · "),
        ),
        icons = listOf(R.drawable.lin_settings, R.drawable.lin_settings, R.drawable.lin_settings)
    )
}

@Composable
private fun ColumnScope.RouterWizardInspectionDetails(
    state: RouterWizardState,
) {
    GuardRouterReviewTable(
        listOf(

            "OpenWrt" to state.openWrtVersion,
            stringResource(R.string.guard_router_router_review_architecture) to state.architecture,
        ),
        icons = listOf(R.drawable.lin_settings, R.drawable.lin_settings)
    )
    Text(
        stringResource(R.string.guard_router_setup_readonly_complete),
        style = MaterialTheme.typography.bodyMedium
    )
}

@Composable
private fun ColumnScope.RouterWizardInstallReview(
    state: RouterWizardState,
    enabled: Boolean,
    installationCatalog: RouterInstallCatalog?,
    actions: RouterWizardActions,
) {
    if (!state.busy || state.installProgress == null) {
        GuardRouterInstallSummary(state, installationCatalog)
        if (state.path == RouterWizardPath.SETUP) {
            RouterSetupLicenseChoice(
                state.options.licenseAccepted,
                enabled,
                state.options.licenseGeneration
            ) {
                actions.options(state.options.copy(licenseAccepted = it))
            }
        }
        if (state.storageMode == RouterStorageMode.RAM) {
            Text(
                stringResource(R.string.guard_router_vpn_router_ram_note),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun ColumnScope.RouterWizardOptionsAndPin(
    state: RouterWizardState,
    enabled: Boolean,
    actions: RouterWizardActions,
    profiles: List<GuardRouterProfileSummary>,
    supportsHomeAutodetection: Boolean,
    supportsRemoteProfile: Boolean,
    pins: RouterWizardPins,
    pinCooldownSeconds: Int,
    choice: RouterWizardChoice,
) {
    var includeServer by choice.includeServer
    if (state.installedInThisWizard && state.options.localRules != null) {
        RouterLocalRoutingChoice(
            state.options.localRules,
            enabled
        ) { actions.options(state.options.copy(localRules = it)) }
    }
    RouterOptionsContent(
        state.options,
        profiles,
        enabled && !state.autoUpdateUnconfirmed,
        supportsHomeAutodetection,
        supportsRemoteProfile,
        state.installedInThisWizard,
        state.installSelection?.includeServer == true,
        state.autoUpdateUnconfirmed,
        state.autoUpdateFailure,
        actions.options,
    )
    if (state.initialPinRequired && state.installedInThisWizard) {
        RouterInitialPinFields(pins.initialPin, pins.repeatedPin, enabled && pinCooldownSeconds == 0)
        if (pinCooldownSeconds > 0) {
            Text(
                stringResource(R.string.guard_router_router_pin_cooldown, pinCooldownSeconds),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (state.licenseRequired && !state.options.licenseAccepted) {
            RouterSetupLicenseChoice(
                state.options.licenseAccepted,
                enabled,
                state.options.licenseGeneration
            ) {
                actions.options(state.options.copy(licenseAccepted = it))
            }
        }
    }
}

@Composable
private fun ColumnScope.RouterWizardCompleted(
    state: RouterWizardState,
) {
    Text(
        stringResource(R.string.guard_router_vpn_router_connected),
        style = MaterialTheme.typography.titleMedium
    )
    if (state.remoteProfileCreated) {
        Text(
            stringResource(
                if (state.remoteReady) R.string.guard_router_vpn_router_remote_ready else R.string.guard_router_vpn_router_remote_check,
            )
        )
    }
}

@Composable
private fun RouterWizardSearch(
    state: RouterWizardState,
    failed: Boolean,
    onBack: (() -> Unit)?,
    onClose: (() -> Unit)?,
    retry: () -> Unit,
    editAddress: () -> Unit,
) {
    val searchMessage = state.error?.takeIf { it == RouterWizardError.ADDRESS || it == RouterWizardError.SSH_UNAVAILABLE }
        ?.let(::routerWizardErrorLabel) ?: R.string.router_search_no_devices
    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RouterConnectionSearchMessage(state.busy, searchMessage, Modifier.weight(1f))
        if (failed) {
            CliButton(
                label = stringResource(R.string.guard_router_router_review_retry_search),
                onClick = { retry() },
                icon = R.drawable.lin_restart,
                modifier = Modifier.fillMaxWidth()
            )
            CliButton(
                label = stringResource(R.string.guard_router_router_review_enter_manually),
                onClick = {
                    editAddress()
                },
                icon = R.drawable.lin_edit,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            CliButton(
                label = stringResource(R.string.router_discovery_cancel),
                onClick = onBack ?: onClose ?: LocalCliBottomSheetDismissRequest.current,
                icon = R.drawable.lin_cross,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun RouterWizardLogin(
    state: RouterWizardState,
    actions: RouterWizardActions,
    discoveredPackageVersion: String?,
    active: Boolean,
    busy: Boolean,
    onClose: (() -> Unit)?,
    onBack: (() -> Unit)?,
) {
    GuardRouterLoginSheet(
        installed = state.path == RouterWizardPath.PAIR,
        packageVersion = discoveredPackageVersion,
        active = active,
        pinCooldownUntilMs = state.pinCooldownUntilMs,
        pinError = state.error,
        gateway = state.address,
        busy = busy,
        onSubmit = { _, credential -> actions.login(credential) },
        onFailure = actions.failure,
        onKeySubmit = actions.loginKey?.let { login -> { _, key, passphrase -> login(key, passphrase) } },
        addressEditable = false,
        onClose = onClose,
        onBack = onBack,
        layout = { working, headerActions, footer, content ->
            RouterWizardContent(
                R.string.guard_router_vpn_router,
                R.drawable.lin_router,
                discoveredPackageVersion,
                working,
                actions = headerActions,
                footer = footer,
                content = content,
            )
        },
    )
}

@Composable
private fun RouterWizardConfirmServer(
    state: RouterWizardState,
    installationCatalog: RouterInstallCatalog?,
    choice: RouterWizardChoice,
    dismiss: () -> Unit,
) {
    val protocols by choice.protocols
    var includeServer by choice.includeServer
    RouterConfirmationModal(
        title = R.string.router_server_enable_title,
        confirmLabel = R.string.guard_router_vpn_continue,
        enabled = state.stage == RouterWizardStage.PROTOCOLS && !state.busy &&
            installationCatalog?.accepts(protocols, includeServer = true) == true,
        busy = state.busy,
        onDismiss = { if (!state.busy) dismiss() },
        onConfirm = {
            if (state.stage == RouterWizardStage.PROTOCOLS && !state.busy &&
                installationCatalog?.accepts(protocols, includeServer = true) == true
            ) {
                includeServer = true
                dismiss()
            }
        },
        icon = R.drawable.lin_info,
        destructive = false,
    ) {
        Text(
            stringResource(R.string.guard_router_router_help_install_server),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun ColumnScope.RouterWizardStepContent(
    stage: RouterWizardStage,
    state: RouterWizardState,
    enabled: Boolean,
    installationCatalog: RouterInstallCatalog?,
    actions: RouterWizardActions,
    addressEntry: @Composable ColumnScope.() -> Unit,
    protocolChoices: @Composable ColumnScope.() -> Unit,
    setupOptions: @Composable ColumnScope.() -> Unit,
) {
    when (stage) {
        RouterWizardStage.ADDRESS -> addressEntry()
        RouterWizardStage.IDENTITY -> Text(stringResource(R.string.guard_router_vpn_router_checking))
        RouterWizardStage.PIN_SETUP_REQUIRED -> Text(
            stringResource(R.string.guard_router_router_review_owner_setup_required),
            style = MaterialTheme.typography.bodyMedium
        )
        RouterWizardStage.CHECKING -> if (state.installProgress == null) {
            Text(
                stringResource(R.string.guard_router_router_ssh_checking_openwrt)
            )
        }
        RouterWizardStage.PROTOCOLS -> protocolChoices()
        RouterWizardStage.COMPATIBILITY -> RouterWizardCompatibilityDetails(state, installationCatalog)
        RouterWizardStage.INSPECTED -> RouterWizardInspectionDetails(state)
        RouterWizardStage.INSTALL -> RouterWizardInstallReview(state, enabled, installationCatalog, actions)
        RouterWizardStage.OPTIONS, RouterWizardStage.NEW_PIN -> setupOptions()
        RouterWizardStage.FINISHING -> Text(stringResource(R.string.guard_router_vpn_router_finishing))
        RouterWizardStage.COMPLETE -> RouterWizardCompleted(state)
        else -> Unit
    }
}

private fun RouterWizardChoice.submit(installationCatalog: RouterInstallCatalog?, actions: RouterWizardActions) {
    val protocols by this.protocols
    val includeServer by this.includeServer
    if (installationCatalog?.schema == 2) {
        actions.installCompactSelection?.invoke(protocols, includeServer)
    } else {
        actions.installProtocols(protocols)
    }
    actions.confirmInstallProtocols()
}

@Composable
private fun ColumnScope.RouterWizardAddressEntry(
    state: RouterWizardState,
    actions: RouterWizardActions,
    addressBinding: MutableState<String>,
    canCheckAddress: Boolean,
    inspectAddress: (String, (String) -> Unit) -> Unit,
    enabled: Boolean,
) {
    var address by addressBinding
    RouterIpv4AddressField(address, { address = it }, enabled) {
        if (enabled && canCheckAddress) inspectAddress(address, actions.inspect)
    }
    if (state.path == RouterWizardPath.PAIR) {
        actions.setupAddress?.let { setup ->
            CliButton(
                label = stringResource(R.string.guard_router_router_ssh_manual_setup),
                onClick = { inspectAddress(address, setup) },
                enabled = enabled && canCheckAddress,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                filled = false
            )
        }
    }
}

@Composable
private fun RouterCompatibilityActions(
    actions: RouterWizardActions,
    enabled: Boolean,
    onBack: (() -> Unit)?,
    onClose: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(CliSpacing.sm)
    ) {
        CliButton(
            label = stringResource(R.string.router_discovery_cancel),
            onClick = onBack ?: onClose ?: LocalCliBottomSheetDismissRequest.current,
            modifier = Modifier.weight(1f),
            filled = false
        )
        CliButton(
            label = stringResource(R.string.router_discovery_continue),
            onClick = { actions.confirmCompatibility?.invoke() },
            enabled = enabled && actions.confirmCompatibility != null,
            modifier = Modifier.weight(1f),
            filled = false
        )
    }
}

private fun RouterWizardState.canFinishWizard(pins: RouterWizardPins, pinCooldownSeconds: Int): Boolean =
    options.valid && (options.countryAuto || knownRouterHomeCountry(options.countryCode) != null) &&
        (
            !initialPinRequired || pins.ready() && pinCooldownSeconds == 0 &&
                (!(licenseRequired || installedInThisWizard) || options.licenseAccepted)
            )

@Composable
private fun RouterProtocolConfirmationButton(
    enabled: Boolean,
    actions: RouterWizardActions,
    installationCatalog: RouterInstallCatalog?,
    choice: RouterWizardChoice,
) {
    val protocols by choice.protocols
    val includeServer by choice.includeServer
    RouterFullButton(
        R.string.guard_router_vpn_continue,
        enabled && installationCatalog?.accepts(protocols, includeServer) == true &&
            (installationCatalog?.schema != 2 || actions.installCompactSelection != null),
    ) {
        choice.submit(installationCatalog, actions)
    }
}

@Composable
private fun GuardWizardAddressOrSearch(
    state: RouterWizardState,
    actions: RouterWizardActions,
    onClose: (() -> Unit)?,
    onBack: (() -> Unit)?,
    addressBinding: MutableState<String>,
    manualAddressBinding: MutableState<String?>,
    inspectAddress: (String, (String) -> Unit) -> Unit,
    manualSearchPage: Boolean,
    failed: Boolean,
): Boolean {
    var address by addressBinding
    var manualAddress by manualAddressBinding
    if (manualSearchPage && (state.busy || failed)) {
        RouterWizardSearch(state, failed, onBack, onClose, retry = {
            manualAddress?.let { inspectAddress(it, actions.inspect) }
        }, editAddress = {
            manualAddress?.let { address = it }
            manualAddress = null
        })
        return true
    }
    return false
}

private fun RouterWizardState.installedVersionAtAddress(): String? =
    discovery?.takeIf {
        it.address == address &&
            it.kind == com.foxhole.guard.router.RouterDiscoveryKind.INSTALLED
    }?.packageVersion

private fun RouterWizardState.installationAllowed(): Boolean = path != RouterWizardPath.SETUP || options.licenseAccepted

private fun inspectManualRouterAddress(
    candidate: String,
    keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
    rememberAddress: (String) -> Unit,
    inspect: (String) -> Unit,
) {
    if (com.foxhole.guard.router.routerLanAddress(candidate) == null) return
    keyboard?.hide()
    rememberAddress(candidate)
    inspect(candidate)
}
