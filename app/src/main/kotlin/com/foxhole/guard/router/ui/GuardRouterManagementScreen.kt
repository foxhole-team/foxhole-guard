package com.foxhole.guard.router.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.guard.R
import com.foxhole.guard.router.GuardRouterPage
import com.foxhole.guard.router.GuardRouterProfileSummary
import com.foxhole.guard.router.GuardRouterViewModel
import com.foxhole.guard.router.ROUTER_LOCAL_NETWORK_PERMISSION
import com.foxhole.guard.router.RouterBetaNoticePreferences
import com.foxhole.guard.router.RouterProfileProbeState
import com.foxhole.guard.router.RouterWizardError
import com.foxhole.guard.router.RouterWizardPath
import com.foxhole.guard.router.RouterWizardStage
import com.foxhole.guard.router.RouterWizardState
import com.foxhole.guard.router.routerLocalNetworkAccessGranted
import com.foxhole.guard.ui.FoxholeBannerEvent
import com.foxhole.guard.ui.FoxholeBannerTone
import com.foxhole.guard.ui.cli.CliSpacing
import com.foxhole.guard.ui.cli.LocalCliBottomChromeClearance
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliNoticeSink
import com.foxhole.guard.ui.cli.components.LocalCliDefaultSheetClose
import com.foxhole.guard.ui.cli.components.cliDockAlignedActionClearance

@Composable
internal fun GuardRouterManagementScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val betaNoticePreferences = remember(context.applicationContext) { RouterBetaNoticePreferences(context) }
    var betaNoticeVisible by rememberSaveable { mutableStateOf(!betaNoticePreferences.isSuppressed()) }
    val model = rememberGuardRouterViewModel()
    val pageBinding = model.page.collectAsStateWithLifecycle()
    val page by pageBinding
    val initialising by model.initialising.collectAsStateWithLifecycle()
    val stateBinding = model.wizard.state.collectAsStateWithLifecycle()
    val state by stateBinding
    val profileProbeBinding = model.profileProbe.state.collectAsStateWithLifecycle()
    val profileProbe by profileProbeBinding
    val profilesBinding = model.profiles.collectAsStateWithLifecycle()
    val profiles by profilesBinding
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val topNoticeSink = LocalCliNoticeSink.current
    val notices = remember(scope, snackbar, topNoticeSink) {
        GuardRouterNotices(
            scope,
            snackbar,
            topNoticeSink?.let { sink ->
                {
                        message, error ->
                    sink(FoxholeBannerEvent(message, if (error) FoxholeBannerTone.ERROR else FoxholeBannerTone.INFO))
                }
            }
        )
    }
    val permissionError = stringResource(R.string.guard_router_vpn_router_error_local_network_permission)
    val unavailableError = stringResource(R.string.guard_router_vpn_router_error_unavailable)
    val networkError = stringResource(R.string.guard_router_vpn_router_error_network)
    val wizardError = state.error?.let { stringResource(routerWizardErrorLabel(it)) }
    val noticeResourcesBinding = rememberUpdatedState(LocalResources.current)
    val noticeResources by noticeResourcesBinding
    val networkAccess = rememberRouterPermission(
        ROUTER_LOCAL_NETWORK_PERMISSION,
        available = { routerLocalNetworkAccessGranted(context) },
        canPrompt = { true },
        denied = { notices.show(permissionError, error = true) },
    )
    val smartAccess = rememberRouterPermission(
        android.Manifest.permission.POST_NOTIFICATIONS,
        available = { com.foxhole.guard.router.routerSmartNotificationsAvailable(context) },
        canPrompt = {
            android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        },
        denied = { notices.show(noticeResources.getString(R.string.router_smart_permission), error = true) },
    )
    fun requestSmart(action: () -> Unit) = networkAccess.request { smartAccess.request(action) }
    fun close() {
        smartAccess.clear()
        networkAccess.clear()
        model.closeScreen()
        onBack()
    }
    LaunchedEffect(model) { model.open() }
    DisposableEffect(model) {
        onDispose {
            smartAccess.clear()
            networkAccess.clear()
            model.closeScreen()
        }
    }
    LaunchedEffect(
        model,
        context
    ) { model.notices.collect { notices.show(noticeResources.getString(it), error = true) } }
    ResolveGuardRouterEntry(pageBinding, stateBinding, notices, wizardError, noticeResourcesBinding)
    LaunchedEffect(state.stage) { if (state.stage == RouterWizardStage.COMPLETE) model.completed() }
    val routerControl by model.control.state.collectAsStateWithLifecycle()
    val unpairedMobile = rememberRouterMobileNetwork(
        routerControl.allowsMobileNotice(initialising, page)
    )
    BackHandler(enabled = !betaNoticeVisible || unpairedMobile) {
        if (page == GuardRouterPage.WIZARD) model.entry() else close()
    }
    val imeVisible = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val dockVisible = LocalCliBottomChromeClearance.current > 0.dp && !imeVisible
    GuardRouterWorkspace(modifier, notices, snackbar, dockVisible, imeVisible) {
        GuardRouterWorkspaceContent(unpairedMobile, betaNoticeVisible, betaNoticePreferences, {
            betaNoticeVisible = false
        }, initialising) {
            GuardRouterActivePage(page, context, model, stateBinding, profileProbeBinding, profilesBinding, notices, noticeResourcesBinding, unavailableError, networkError, networkAccess.request, ::requestSmart)
        }
    }
}

@Composable
internal fun rememberGuardRouterViewModel(key: String = "guard-router-management"): GuardRouterViewModel {
    val context = LocalContext.current
    val activity = remember(context) { requireNotNull(routerActivity(context)) }
    return remember(activity, key) { ViewModelProvider(activity)[key, GuardRouterViewModel::class.java] }
}

private tailrec fun routerActivity(context: Context): ComponentActivity? = when (context) {
    is ComponentActivity -> context
    is ContextWrapper -> if (context.baseContext !== context) routerActivity(context.baseContext) else null
    else -> null
}

@Composable
private fun GuardRouterDiscoveryPage(
    model: GuardRouterViewModel,
    stateBinding: State<RouterWizardState>,
    notices: GuardRouterNotices,
    noticeResourcesBinding: State<Resources>,
    requestAccess: (() -> Unit) -> Unit,
) {
    val state by stateBinding
    val noticeResources by noticeResourcesBinding
    GuardRouterEntrySheet(
        setupEnabled = model.wizard.setupAvailable, canInstallRouter = model.wizard.canInstallRouter, canInspectRouter = model.wizard.canInspectRouter, installationCatalog = model.wizard.installationCatalog,
        discovery = state.discovery, finding = state.busy,
        onFind = {
            if (!model.wizard.hasPhysicalWifi()) {
                notices.show(
                    noticeResources.getString(
                        R.string.guard_router_vpn_router_error_wifi
                    ),
                    error = true
                )
            } else {
                requestAccess(model::find)
            }
        },
        onSetup = { requestAccess { model.discovered(null) } },
        onPair = { model.manualPair() }, onConnect = { reset ->
            requestAccess {
                model.discovered(
                    reset
                )
            }
        },
        onCancelDiscovery = { model.entry(adding = model.wizard.isAddingRouter) },
    )
}

@Composable
private fun GuardPairedRouterPage(
    model: GuardRouterViewModel,
    profileProbeBinding: State<RouterProfileProbeState>,
    profilesBinding: State<List<GuardRouterProfileSummary>>,
    notices: GuardRouterNotices,
    noticeResourcesBinding: State<Resources>,
    requestAccess: (() -> Unit) -> Unit,
    requestSmart: (() -> Unit) -> Unit,
) {
    val profileProbe by profileProbeBinding
    val profiles by profilesBinding
    val noticeResources by noticeResourcesBinding
    GuardRouterControlSheet(
        model.control,
        phoneProfileRequests = remember(profiles) {
            profiles.flatMap {
                com.foxhole.guard.router.routerPhoneTransferRequests(
                    it.id,
                    it.protocolOptions.map { option -> option.id }
                )
            }
        },
        exportPhoneProfile = model::exportPhoneProfile,
        canInstallRouter = model.wizard.canInstallRouter, canInspectRouter = model.wizard.canInspectRouter,
        profileProbe = profileProbe,
        onRetryPairing = {
            if (!model.wizard.hasPhysicalWifi()) {
                notices.show(
                    noticeResources.getString(
                        R.string.guard_router_router_profile_pair_wifi
                    ),
                    error = true
                )
            } else {
                requestAccess { model.retryPairing() }
            }
        },
        onPair = { model.entry() }, onAddRouter = { model.entry(adding = true) },
        onUnpaired = { if (model.control.state.value.selectedRouterId == null) model.entry() },
        requestAccess = requestAccess,
        requestHomeEnable = requestSmart,
    )
}

@Composable
private fun GuardRouterSetupPage(
    context: Context,
    model: GuardRouterViewModel,
    stateBinding: State<RouterWizardState>,
    profilesBinding: State<List<GuardRouterProfileSummary>>,
    notices: GuardRouterNotices,
    unavailableError: String,
    networkError: String,
    requestAccess: (() -> Unit) -> Unit,
) {
    val state by stateBinding
    val profiles by profilesBinding
    GuardRouterWizardSheet(
        state,
        profiles,
        model.wizard.supportsHomeAutodetection,
        model.wizard.supportsRemoteProfile,
        model.wizard.installationCatalog,
        RouterWizardActions(
            inspect = { address ->
                requestAccess {
                    model.action {
                        model.inspect(
                            address
                        )
                    }
                }
            },
            setupAddress = { address ->
                requestAccess {
                    model.wizard.begin(
                        com.foxhole.guard.router.RouterWizardPath.SETUP,
                        null,
                        addingNew = model.wizard.isAddingRouter
                    )
                    model.action { model.inspect(address, setupAddress = true) }
                }
            },
            trust = { model.action { model.wizard.acceptIdentity() } },
            installProtocols = { model.wizard.installation.installProtocols(it) },
            installCompactSelection = { protocols, server ->
                model.wizard.installation.installProtocols(
                    protocols,
                    server
                )
            },
            confirmInstallProtocols = { model.action { model.wizard.installation.confirmInstallProtocols() } },
            confirmCompatibility = { model.action { model.wizard.installation.confirmCompatibility() } },
            login = { credential ->
                val owned = credential.copyOf()
                model.action(owned) { model.wizard.login(owned) }
            },
            loginKey = { key, passphrase ->
                val ownedKey = key.copyOf()
                val ownedPassphrase = passphrase.copyOf()
                model.action(
                    ownedPassphrase,
                    ownedKey
                ) { model.wizard.loginWithKey(ownedKey, ownedPassphrase) }
            },
            newPin = { credential ->
                model.action(
                    credential
                ) { model.wizard.changePin(credential) }
            },
            install = { model.action { model.wizard.install() } }, options = model.wizard::options,
            finish = { pin -> model.action(pin) { model.wizard.finish(pin) } },
            failure = { notices.show(networkError, error = true) },
            foreground = model.wizard.webReturn::refresh,
            background = model.wizard.webReturn::backgrounded,
            openRouterSetup = {
                com.foxhole.guard.router.routerLanAddress(
                    state.address
                )?.let { address ->
                    try {
                        check(model.wizard.webReturn.prepare()) {
                            "router_web_setup_unavailable"
                        }
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(
                                    "http://$address/cgi-bin/luci/admin/services/foxhole/pin"
                                )
                            )
                        )
                    } catch (_: Exception) {
                        notices.show(
                            unavailableError,
                            error = true
                        )
                    }
                }
            },
        ),
        onBack = { model.entry() },
    )
}

@Composable
private fun ResolveGuardRouterEntry(
    pageBinding: State<GuardRouterPage>,
    stateBinding: State<RouterWizardState>,
    notices: GuardRouterNotices,
    wizardError: String?,
    noticeResourcesBinding: State<Resources>,
) {
    val page by pageBinding
    val state by stateBinding
    val noticeResources by noticeResourcesBinding
    LaunchedEffect(state.error) {
        val inlinePin = state.path == RouterWizardPath.PAIR && state.stage == RouterWizardStage.LOGIN &&
            state.error in setOf(RouterWizardError.PIN, RouterWizardError.LOCKED)
        val inlineSearch = page == GuardRouterPage.WIZARD && state.stage == RouterWizardStage.ADDRESS &&
            state.error?.isInlineRouterSearchError() == true
        if (!inlinePin && !inlineSearch) {
            wizardError?.let { message ->
                val vpnBlocked = state.error == RouterWizardError.VPN_ACTIVE
                notices.show(
                    if (vpnBlocked) noticeResources.getString(R.string.router_management_disconnect_vpn) else message,
                    error = !vpnBlocked
                )
            }
        }
    }
}

private class RouterPermissionRequest(val request: (() -> Unit) -> Unit, val clear: () -> Unit)

private class PendingRouterPermission {
    private var action by mutableStateOf<(() -> Unit)?>(null)

    fun clear() { action = null }

    fun complete(granted: Boolean, available: () -> Boolean, denied: () -> Unit) {
        val pending = action
        clear()
        if (granted && available()) pending?.invoke() else if (pending != null) denied()
    }

    fun request(next: () -> Unit, available: () -> Boolean, canPrompt: () -> Boolean, prompt: () -> Unit, denied: () -> Unit) {
        if (action != null) return
        if (available()) {
            next()
        } else if (canPrompt()) {
            action = next
            try { prompt() } catch (_: IllegalStateException) {
                clear()
                denied()
            }
        } else {
            denied()
        }
    }
}

@Composable
private fun rememberRouterPermission(
    permission: String,
    available: () -> Boolean,
    canPrompt: () -> Boolean,
    denied: () -> Unit
): RouterPermissionRequest {
    val pending = remember { PendingRouterPermission() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending.complete(granted, available, denied)
    }
    return RouterPermissionRequest(
        request = { action -> pending.request(action, available, canPrompt, { launcher.launch(permission) }, denied) },
        clear = pending::clear,
    )
}

@Composable
private fun GuardRouterWorkspace(
    modifier: Modifier,
    notices: GuardRouterNotices,
    snackbar: SnackbarHostState,
    dockVisible: Boolean,
    imeVisible: Boolean,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    CompositionLocalProvider(
        LocalGuardRouterNotices provides notices,
        LocalCliDefaultSheetClose provides false,
        LocalGuardRouterFooterGap provides if (dockVisible) CliSpacing.md else CliSpacing.xs,
    ) {
        GuardRouterTypography {
            Scaffold(
                modifier = modifier.fillMaxSize().padding(
                    bottom = if (imeVisible) 0.dp else cliDockAlignedActionClearance()
                ),
                contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                ),
                containerColor = LocalCliColors.current.bg
            ) { insets ->
                Box(Modifier.fillMaxSize().padding(insets)) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            content()
                        }
                    }
                    snackbar.currentSnackbarData?.let { notice ->
                        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()) { GuardRouterNoticeContent(notice) }
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.GuardRouterWorkspaceContent(
    unpairedMobile: Boolean,
    betaNoticeVisible: Boolean,
    betaNoticePreferences: RouterBetaNoticePreferences,
    dismissBetaNotice: () -> Unit,
    initialising: Boolean,
    activePage: @Composable () -> Unit,
) {
    if (unpairedMobile) {
        RouterUnpairedMobileContent()
    } else if (betaNoticeVisible) {
        GuardRouterBetaNoticeSheet(
            betaNoticePreferences,
            onDismiss = dismissBetaNotice
        )
    } else if (initialising) {
        Box(Modifier.align(Alignment.Center)) { RouterDataProgress() }
    } else {
        activePage()
    }
}

@Composable
private fun GuardRouterActivePage(
    page: GuardRouterPage,
    context: Context,
    model: GuardRouterViewModel,
    stateBinding: State<RouterWizardState>,
    profileProbeBinding: State<RouterProfileProbeState>,
    profilesBinding: State<List<GuardRouterProfileSummary>>,
    notices: GuardRouterNotices,
    noticeResourcesBinding: State<Resources>,
    unavailableError: String,
    networkError: String,
    requestAccess: (() -> Unit) -> Unit,
    requestSmart: (() -> Unit) -> Unit,
) {
    when (page) {
        GuardRouterPage.ENTRY -> GuardRouterDiscoveryPage(
            model,
            stateBinding,
            notices,
            noticeResourcesBinding,
            requestAccess
        )
        GuardRouterPage.CONTROL -> GuardPairedRouterPage(
            model,
            profileProbeBinding,
            profilesBinding,
            notices,
            noticeResourcesBinding,
            requestAccess,
            requestSmart
        )
        GuardRouterPage.WIZARD -> GuardRouterSetupPage(
            context,
            model,
            stateBinding,
            profilesBinding,
            notices,
            unavailableError,
            networkError,
            requestAccess
        )
    }
}

private fun com.foxhole.guard.router.RouterControlState.allowsMobileNotice(initialising: Boolean, page: GuardRouterPage): Boolean =
    !initialising && page != GuardRouterPage.CONTROL && selectedRouterId == null && savedRouters.isEmpty()
