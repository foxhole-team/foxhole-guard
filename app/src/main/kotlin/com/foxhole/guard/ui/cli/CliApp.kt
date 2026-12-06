package com.foxhole.guard.ui.cli

import android.content.res.Resources
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawn
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foxhole.core.model.AutoConnectReasonCode
import com.foxhole.core.model.InterfaceMode
import com.foxhole.core.model.Settings
import com.foxhole.guard.R
import com.foxhole.guard.core.security.LockState
import com.foxhole.guard.router.scene.LocalRouterSceneExit
import com.foxhole.guard.router.scene.RouterSceneExit
import com.foxhole.guard.ui.FoxholeBannerAction
import com.foxhole.guard.ui.FoxholeBannerEvent
import com.foxhole.guard.ui.FoxholeBannerTone
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.attachWebAppFrame
import com.foxhole.guard.ui.biometricDecryptCipher
import com.foxhole.guard.ui.biometricUnlockAvailable
import com.foxhole.guard.ui.builtInPinPadEnabled
import com.foxhole.guard.ui.cli.components.CliButton
import com.foxhole.guard.ui.cli.components.CliHintBar
import com.foxhole.guard.ui.cli.components.LocalCliGlassBlurEnabled
import com.foxhole.guard.ui.cli.home.CliHomeScreen
import com.foxhole.guard.ui.cli.home.CliHomeStartup
import com.foxhole.guard.ui.cli.home.CliLineTone
import com.foxhole.guard.ui.cli.home.CliTerminalState
import com.foxhole.guard.ui.cli.home.CliTerminalStrings
import com.foxhole.guard.ui.cli.map.CliMapScreen
import com.foxhole.guard.ui.cli.onboarding.CliBetaNoticeSheet
import com.foxhole.guard.ui.cli.onboarding.CliOnboardingWizard
import com.foxhole.guard.ui.cli.onboarding.CliQuickStartSheet
import com.foxhole.guard.ui.cli.onboarding.CliUpdateNoticeSheet
import com.foxhole.guard.ui.cli.palette.LocalGuardPalette
import com.foxhole.guard.ui.cli.profiles.CliProfilesScreen
import com.foxhole.guard.ui.cli.security.CliCredentialActions
import com.foxhole.guard.ui.cli.security.CliSystemUnlockActions
import com.foxhole.guard.ui.cli.security.CliUnlockOptions
import com.foxhole.guard.ui.cli.security.CliUnlockScreen
import com.foxhole.guard.ui.cli.settings.CliRoutingScreen
import com.foxhole.guard.ui.cli.settings.CliSettingsScreen
import com.foxhole.guard.ui.cli.stats.CliStatsScreen
import com.foxhole.guard.ui.cli.webapps.CliWebAppFrame
import com.foxhole.guard.ui.cli.webapps.CliWebAppsScreen
import com.foxhole.guard.ui.closeWebApp
import com.foxhole.guard.ui.factoryResetLocalData
import com.foxhole.guard.ui.initialUnlockBackoffSeconds
import com.foxhole.guard.ui.legacyPasswordCredential
import com.foxhole.guard.ui.notifyWebAppExternalBlocked
import com.foxhole.guard.ui.onDashboardUiVisibilityChanged
import com.foxhole.guard.ui.onNetworkRuleProfileSwitchAccepted
import com.foxhole.guard.ui.onNetworkRuleProfileSwitchDismissed
import com.foxhole.guard.ui.onProfilesUiVisibilityChanged
import com.foxhole.guard.ui.onProtocolRecommendationAccepted
import com.foxhole.guard.ui.onProtocolRecommendationDismissed
import com.foxhole.guard.ui.onStatisticsUiVisibilityChanged
import com.foxhole.guard.ui.onTrafficUiVisibilityChanged
import com.foxhole.guard.ui.onWebAppFrameReleased
import com.foxhole.guard.ui.recordPromptAuthFailure
import com.foxhole.guard.ui.scrambleKeypadDigits
import com.foxhole.guard.ui.systemBiometricAllowed
import com.foxhole.guard.ui.unlockWithBiometricCipher
import com.foxhole.guard.ui.unlockWithPassword
import kotlinx.coroutines.delay

@Composable
fun CliApp(viewModel: HomeViewModel, routerUpdate: @Composable () -> Unit = {}) {
    val lockState by viewModel.lockState.collectAsStateWithLifecycle()
    val interfaceModeBinding = viewModel.interfaceMode.collectAsStateWithLifecycle()
    val interfaceMode by interfaceModeBinding

    val screenBinding = rememberSaveable(
        stateSaver = Saver(
            save = { value -> value.name },
            restore = { name -> CliScreen.entries.firstOrNull { e -> e.name == name } ?: CliScreen.HOME },
        ),
    ) { mutableStateOf(CliScreen.HOME) }
    var screen by screenBinding
    val navigationScope = rememberCoroutineScope()
    val routerExit = remember(navigationScope) { RouterSceneExit(navigationScope) }
    val navigate: (CliScreen) -> Unit = { target -> routerExit.navigate(screenBinding, target) }
    val appContext = LocalContext.current.applicationContext
    val terminalStrings = remember(appContext) { cliTerminalStrings(appContext.resources) }
    val terminal = rememberCliTerminalState(strings = terminalStrings)
    val terminalListState = rememberLazyListState()
    var terminalFollowsOutput by rememberSaveable { mutableStateOf(true) }
    val pending = rememberCliPendingBanners(viewModel, terminal)
    CliNoticeHapticEffect(pending, CLI_EXPERIMENTAL_TOP_NOTICES_ENABLED && lockState == LockState.UNLOCKED)

    CliTopNoticeProvider(
        noticeKey = pending.noticeId,
        onNotice = pending::show,
        visible = CLI_EXPERIMENTAL_TOP_NOTICES_ENABLED && lockState == LockState.UNLOCKED &&
            (pending.action != null || pending.notice != null),
        noticeContent = {
            CliPendingNoticeContent(viewModel, pending)
        },
    ) {
        CliTopNoticeHost()
        if (lockState != LockState.UNLOCKED) {
            ReportDrawn()
            CliUnlockGate(viewModel = viewModel, lockState = lockState)
            return@CliTopNoticeProvider
        }

        val onboardingRequired by viewModel.onboardingRequired.collectAsStateWithLifecycle()
        if (onboardingRequired) {
            ReportDrawn()
            CliOnboardingWizard(viewModel = viewModel)
            return@CliTopNoticeProvider
        }

        com.foxhole.guard.router.scene.PreloadRouterModel()
        routerUpdate()

        val homeFrontendReady by viewModel.homeFrontendReady.collectAsStateWithLifecycle()
        ReportDrawnWhen { homeFrontendReady }

        CliStartupNotices(viewModel)

        CliRouteVisibilityEffect(viewModel = viewModel, screen = screen)

        val routerDockVisibleBinding = viewModel.container.settingsRepository.navigation.routerDockShortcutVisible.collectAsStateWithLifecycle()
        val routerDockVisible by routerDockVisibleBinding
        val configuredDockScreens = rememberDockScreens(
            viewModel = viewModel,
            interfaceMode = interfaceMode,
            screen = screen,
            routerShortcutVisible = routerDockVisible,
            onScreenRemoved = { removed ->
                screen = if (removed == CliScreen.STATS) CliScreen.SETTINGS else CliScreen.HOME
            },
        )
        val dockOrderBinding = viewModel.container.settingsRepository.navigation.dockOptionalOrder.collectAsStateWithLifecycle()
        ObserveDockShortcuts(viewModel, configuredDockScreens, routerDockVisible)
        val dockScreens = remember(configuredDockScreens, screen) { dockScreensForPage(configuredDockScreens, screen) }
        val openRouter: () -> Unit = { navigate(CliScreen.ROUTER) }

        val mapOriginBinding = rememberSaveable { mutableStateOf(CliScreen.HOME) }
        var mapOrigin by mapOriginBinding
        BackHandler(
            enabled = screen != CliScreen.HOME
        ) { navigate(if (screen == CliScreen.MAP) mapOrigin else CliScreen.HOME) }

        CliMainScaffold(viewModel, screen, routerExit, pending, dock = {
            CliDockNavigation(
                interfaceModeBinding,
                screenBinding,
                dockScreens,
                dockOrderBinding,
                mapOriginBinding,
                navigate
            )
        }) {
            CliMainTabNavigator(viewModel, screenBinding, terminal, terminalListState, terminalFollowsOutput, {
                terminalFollowsOutput = it
            }, openRouter, mapOriginBinding) { navigate(CliScreen.HOME) }
        }
    }
}

@Composable
private fun CliMainScaffold(
    viewModel: HomeViewModel,
    screen: CliScreen,
    routerExit: RouterSceneExit,
    pending: CliPendingBanners,
    dock: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    var bottomChromeHeightPx by remember { mutableIntStateOf(0) }
    val bottomChromeClearance = with(LocalDensity.current) { bottomChromeHeightPx.toDp() }
    CompositionLocalProvider(
        LocalRouterSceneExit provides routerExit,
        LocalCliGlassBlurEnabled provides false,
        LocalCliBottomChromeClearance provides bottomChromeClearance,
    ) {
        CliHomeStartup(viewModel, required = screen == CliScreen.HOME) {
            Box(modifier = Modifier.fillMaxSize().testTag(CLI_APP_ROOT_TAG)) {
                Box(Modifier.fillMaxSize().background(LocalCliColors.current.bg).clipToBounds()) { content() }
                Column(
                    Modifier.align(Alignment.BottomCenter)
                        .onSizeChanged { size -> bottomChromeHeightPx = size.height }
                        .navigationBarsPadding()
                ) {
                    if (!CLI_EXPERIMENTAL_TOP_NOTICES_ENABLED) {
                        pending.action?.let { banner ->
                            CliActionBannerRow(
                                viewModel = viewModel,
                                banner = banner,
                                onClear = { if (pending.action == banner) pending.action = null },
                            )
                        }
                    }
                    dock()
                }
                CliWebAppOverlay(viewModel = viewModel)
            }
        }
    }
}

private fun RouterSceneExit.navigate(screen: MutableState<CliScreen>, target: CliScreen) {
    if (screen.value == CliScreen.ROUTER && target != CliScreen.ROUTER) {
        before { screen.value = target }
    } else {
        if (target == CliScreen.ROUTER && screen.value != target) beginVisit()
        screen.value = target
    }
}

private fun activeDockShortcuts(actualSettings: Settings, viewModel: HomeViewModel): List<String> =
    buildList {
        if (actualSettings.ui.activityDockOverride == true) add("MAP")
        if (actualSettings.webApps.enabled && actualSettings.webApps.dockScreenEnabled) add("WEBAPPS")
        if (actualSettings.ui.statisticsDockIconEnabled) add("STATS")
        if (viewModel.container.settingsRepository.navigation.routerDockShortcutVisible.value) add("ROUTER")
    }

private class CliPendingBanners(
    actionState: MutableState<FoxholeBannerEvent?>,
    noticeState: MutableState<FoxholeBannerEvent?>,
    noticeIdState: MutableState<Long>,
    noticeStartedAtState: MutableState<Long>,
) {
    var action by actionState
    var notice by noticeState
    var noticeId by noticeIdState
    var noticeStartedAtElapsedMs by noticeStartedAtState
    val lifetime: NoticeLifetime? get() = notice?.let(::userNoticeDurationMillis)?.let {
        NoticeLifetime(noticeStartedAtElapsedMs, it)
    }
    fun show(incoming: FoxholeBannerEvent) {
        if (retainUserNotice(notice, incoming) !== incoming) return
        noticeId += 1L
        noticeStartedAtElapsedMs = SystemClock.elapsedRealtime()
        notice = incoming
    }
}

@Composable
private fun CliNoticeHapticEffect(pending: CliPendingBanners, visible: Boolean) {
    val view = LocalView.current
    var shownAction by rememberSaveable(stateSaver = actionBannerSaver) { mutableStateOf<FoxholeBannerEvent?>(null) }
    var shownNoticeId by rememberSaveable { mutableLongStateOf(0L) }
    val action = pending.action
    val notice = pending.notice
    val noticeId = pending.noticeId
    LifecycleResumeEffect(visible, action, noticeId) {
        if (visible) {
            newNoticeHapticTone(action, shownAction, notice, noticeId, shownNoticeId)?.let { tone ->
                val feedback = when (tone) {
                    FoxholeBannerTone.SUCCESS -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK
                    FoxholeBannerTone.ERROR -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
                    FoxholeBannerTone.INFO, FoxholeBannerTone.WARNING -> HapticFeedbackConstants.CLOCK_TICK
                }
                view.performHapticFeedback(feedback)
            }
            shownAction = action
            shownNoticeId = noticeId
        }
        onPauseOrDispose { }
    }
}

@Composable
private fun rememberCliPendingBanners(viewModel: HomeViewModel, terminal: CliTerminalState): CliPendingBanners {
    val actionState = rememberSaveable(stateSaver = actionBannerSaver) {
        mutableStateOf<FoxholeBannerEvent?>(null)
    }
    val noticeState = rememberSaveable(stateSaver = actionBannerSaver) {
        mutableStateOf<FoxholeBannerEvent?>(null)
    }
    val noticeIdState = rememberSaveable { mutableLongStateOf(0L) }
    val noticeStartedAtState = rememberSaveable { mutableLongStateOf(0L) }
    val pending = remember(actionState, noticeState, noticeIdState, noticeStartedAtState) {
        CliPendingBanners(actionState, noticeState, noticeIdState, noticeStartedAtState)
    }
    val noticeId = pending.noticeId
    NoticeExpiryEffect(noticeId.takeIf { pending.notice != null }, pending.lifetime) {
        if (pending.noticeId == noticeId) pending.notice = null
    }
    LaunchedEffect(pending.action) {
        val banner = pending.action ?: return@LaunchedEffect
        val expiresAt = banner.expiresAtElapsedMs ?: return@LaunchedEffect
        delay(expiresAt - SystemClock.elapsedRealtime())
        if (pending.action == banner) {
            viewModel.dismissBannerAction(banner.action)
            pending.action = null
        }
    }

    CliBannerBridge(
        viewModel = viewModel,
        terminal = terminal,
        onPendingActionBannerChange = { pending.action = it },
        onUserNotice = pending::show,
    )
    return pending
}

val LocalCliBottomChromeClearance = staticCompositionLocalOf { 0.dp }

@Composable
private fun rememberDockScreens(
    viewModel: HomeViewModel,
    interfaceMode: InterfaceMode,
    screen: CliScreen,
    routerShortcutVisible: Boolean,
    onScreenRemoved: (CliScreen) -> Unit,
): List<CliScreen> {
    val settingsRouteState by viewModel.settingsRouteState.collectAsStateWithLifecycle()
    val webAppsVisible = settingsRouteState.settings.webApps.enabled &&
        settingsRouteState.settings.webApps.dockScreenEnabled
    val statisticsDockIconEnabled = settingsRouteState.settings.ui.statisticsDockIconEnabled
    val activityVisible = settingsRouteState.settings.ui.activityDockVisible
    val dockScreens =
        remember(
            webAppsVisible,
            statisticsDockIconEnabled,
            interfaceMode,
            activityVisible,
            routerShortcutVisible,
        ) {
            cliDockScreens(
                webAppsVisible = webAppsVisible,
                statisticsDockIconEnabled = statisticsDockIconEnabled,
                interfaceMode = interfaceMode,
                activityVisible = activityVisible,
                routerShortcutVisible = routerShortcutVisible,
            )
        }
    LaunchedEffect(webAppsVisible, statisticsDockIconEnabled, screen) {
        when {
            !webAppsVisible && screen == CliScreen.WEBAPPS -> onScreenRemoved(CliScreen.WEBAPPS)
            !statisticsDockIconEnabled && screen == CliScreen.STATS -> onScreenRemoved(CliScreen.STATS)
        }
    }
    return dockScreens
}

internal fun cliDockScreens(
    webAppsVisible: Boolean,
    statisticsDockIconEnabled: Boolean,
    interfaceMode: InterfaceMode,
    activityVisible: Boolean = interfaceMode == InterfaceMode.EXPERT,
    routerShortcutVisible: Boolean = false,
): List<CliScreen> = CliScreen.entries.filter { screen ->
    (screen != CliScreen.WEBAPPS || webAppsVisible) &&
        (screen != CliScreen.STATS || statisticsDockIconEnabled) &&
        (screen != CliScreen.MAP || activityVisible) &&
        (screen != CliScreen.ROUTER || routerShortcutVisible)
}

internal fun dockScreensForPage(configured: List<CliScreen>, page: CliScreen): List<CliScreen> {
    if (page in configured || page !in setOf(CliScreen.MAP, CliScreen.ROUTER)) return configured
    return CliScreen.entries.filter { it == page || it in configured }
}

internal fun cliDockSelectedScreen(
    screen: CliScreen,
    interfaceMode: InterfaceMode,
    activityVisible: Boolean = interfaceMode == InterfaceMode.EXPERT,
    mapOrigin: CliScreen = CliScreen.HOME,
    routerShortcutVisible: Boolean = false,
): CliScreen = when {
    screen == CliScreen.ROUTER && !routerShortcutVisible -> CliScreen.HOME
    screen == CliScreen.MAP && !activityVisible -> mapOrigin
    else -> screen
}

@Composable
private fun CliWebAppOverlay(viewModel: HomeViewModel) {
    val openWebApp by viewModel.openWebAppState.collectAsStateWithLifecycle()
    openWebApp?.let { session ->
        val lease = session.activation.lease?.takeIf { it.active } ?: return@let
        val app = session.app
        androidx.compose.runtime.key(app.id, lease.generation) {
            CliWebAppFrame(
                app = app,
                proxyCredentials = session.activation.credentials,
                lease = lease,
                onAttached = { view -> viewModel.attachWebAppFrame(lease, view) },
                onClose = viewModel::closeWebApp,
                onReleased = { viewModel.onWebAppFrameReleased(lease) },
                onExternalBlocked = viewModel::notifyWebAppExternalBlocked,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun CliRouteVisibilityEffect(
    viewModel: HomeViewModel,
    screen: CliScreen,
) {
    LifecycleStartEffect(screen, viewModel) {
        viewModel.onDashboardUiVisibilityChanged(screen == CliScreen.HOME)
        viewModel.onProfilesUiVisibilityChanged(screen == CliScreen.PROFILES)
        viewModel.onTrafficUiVisibilityChanged(screen == CliScreen.HOME || screen == CliScreen.MAP)
        viewModel.onStatisticsUiVisibilityChanged(screen == CliScreen.STATS)
        onStopOrDispose {
            viewModel.onDashboardUiVisibilityChanged(false)
            viewModel.onProfilesUiVisibilityChanged(false)
            viewModel.onTrafficUiVisibilityChanged(false)
            viewModel.onStatisticsUiVisibilityChanged(false)
        }
    }
}

@Composable
private fun CliBannerBridge(
    viewModel: HomeViewModel,
    terminal: CliTerminalState,
    onPendingActionBannerChange: (FoxholeBannerEvent?) -> Unit,
    onUserNotice: (FoxholeBannerEvent) -> Unit,
) {
    val updateNotice by rememberUpdatedState(onUserNotice)

    LaunchedEffect(Unit) {
        viewModel.snackbars.stream.collect { banner ->
            terminal.note(text = banner.message, tone = bannerTone(banner.tone))
            if (banner.action != null) {
                onPendingActionBannerChange(banner)
            } else {
                updateNotice(banner)
            }
        }
    }
}

@Composable
private fun CliUnlockGate(
    viewModel: HomeViewModel,
    lockState: LockState,
) {
    CliUnlockScreen(
        options = CliUnlockOptions(
            lockState = lockState,
            legacyPassword = viewModel.legacyPasswordCredential(),
            biometricAvailable = viewModel.biometricUnlockAvailable(),
            builtInPinPad = viewModel.builtInPinPadEnabled(),
            scrambleDigits = viewModel.scrambleKeypadDigits(),
            initialBackoffSeconds = viewModel.initialUnlockBackoffSeconds(),
        ),
        credentials = CliCredentialActions(
            unlock = viewModel::unlockWithPassword,
            biometricCipher = viewModel::biometricDecryptCipher,
            unlockBiometric = viewModel::unlockWithBiometricCipher,
            resetLocalData = viewModel::factoryResetLocalData,
        ),
        system = CliSystemUnlockActions(
            biometricAllowed = viewModel::systemBiometricAllowed,
            unlock = viewModel::unlockWithSystemAuth,
            recordFailure = viewModel::recordPromptAuthFailure,
        ),
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun CliTabPager(
    screen: CliScreen,
    viewModel: HomeViewModel,
    terminal: CliTerminalState,
    terminalListState: LazyListState,
    terminalFollowsOutput: Boolean,
    onTerminalFollowsOutputChanged: (Boolean) -> Unit,
    onOpenMap: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenRouter: () -> Unit,
    onRouterClosed: () -> Unit,
) {
    val routerExit = LocalRouterSceneExit.current
    AnimatedContent(
        targetState = screen,
        transitionSpec = {
            val forward = targetState.ordinal > initialState.ordinal
            if (initialState == CliScreen.ROUTER && routerExit?.active == true) {
                com.foxhole.guard.router.ui.GuardRouterSheetMotion.leaveRouterTab(forward)
            } else {
                cliSlide(forward)
            }
        },
        modifier = Modifier
            .fillMaxSize(),
        label = "cliTab",
    ) { target ->
        CliTabContent(
            target = target,
            viewModel = viewModel,
            terminal = terminal,
            terminalListState = terminalListState,
            terminalFollowsOutput = terminalFollowsOutput,
            onTerminalFollowsOutputChanged = onTerminalFollowsOutputChanged,
            onOpenMap = onOpenMap,
            onOpenProfiles = onOpenProfiles,
            onOpenRouter = onOpenRouter,
            onRouterClosed = onRouterClosed,
        )
    }
}

@Composable
private fun CliTabContent(
    target: CliScreen,
    viewModel: HomeViewModel,
    terminal: CliTerminalState,
    terminalListState: LazyListState,
    terminalFollowsOutput: Boolean,
    onTerminalFollowsOutputChanged: (Boolean) -> Unit,
    onOpenMap: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenRouter: () -> Unit,
    onRouterClosed: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().testTag(cliScreenTag(target))) {
        when (target) {
            CliScreen.HOME -> CliHomeScreen(
                viewModel = viewModel,
                terminal = terminal,
                terminalListState = terminalListState,
                terminalFollowsOutput = terminalFollowsOutput,
                onTerminalFollowsOutputChanged = onTerminalFollowsOutputChanged,
                onOpenMap = onOpenMap,
                onOpenProfiles = onOpenProfiles,
                onOpenRouter = onOpenRouter,
                modifier = Modifier
                    .statusBarsPadding()
                    .offset(y = -CliTopBarLift)
                    .padding(top = CliTopContentGap),
            )
            CliScreen.PROFILES -> CliProfilesScreen(
                viewModel = viewModel,
                terminal = terminal,
            )
            CliScreen.APPS -> CliRoutingScreen(viewModel = viewModel, onBack = null)
            CliScreen.MAP -> CliMapScreen(viewModel = viewModel)
            CliScreen.WEBAPPS -> CliWebAppsScreen(viewModel = viewModel)
            CliScreen.STATS -> CliStatsScreen(viewModel = viewModel)
            CliScreen.SETTINGS, CliScreen.ROUTER -> CliSettingsScreen(
                viewModel = viewModel,
                routerPage = target == CliScreen.ROUTER,
                onOpenRouter = onOpenRouter,
                onRouterClosed = onRouterClosed,
            )
        }
    }
}

internal const val CLI_APP_ROOT_TAG = "cli_app_root"

internal val CliTopContentGap = 0.dp
internal val CliTopBarLift = 9.dp

internal fun Modifier.cliTopBarLifted(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val liftPx = CliTopBarLift.roundToPx().coerceAtMost(placeable.height)
    layout(placeable.width, (placeable.height - liftPx).coerceAtLeast(0)) {
        placeable.placeRelative(0, -liftPx)
    }
}

internal fun cliScreenTag(screen: CliScreen): String = "cli_screen_${screen.name.lowercase()}"

@Composable
private fun CliActionBannerRow(
    viewModel: HomeViewModel,
    banner: FoxholeBannerEvent,
    onClear: () -> Unit,
) {
    val colors = LocalCliColors.current
    val noticeColor = if (CLI_EXPERIMENTAL_TOP_NOTICES_ENABLED) {
        cliNoticeColor(banner.tone, colors, namedPalette = LocalGuardPalette.current != null)
    } else {
        colors.warn
    }
    val noticeBorder = if (CLI_EXPERIMENTAL_TOP_NOTICES_ENABLED) noticeColor.copy(alpha = 0.65f) else colors.border
    val view = LocalView.current
    NoticeDismissible(
        noticeId = banner,
        onDismiss = {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            viewModel.dismissBannerAction(banner.action)
            onClear()
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = CliSpacing.sm, vertical = CliSpacing.xs),
    ) { _ ->
        Row(
            modifier = Modifier
                .background(colors.panel, RoundedCornerShape(CliRadius.modal))
                .border(1.dp, noticeBorder, RoundedCornerShape(CliRadius.modal))
                .padding(horizontal = CliSpacing.sm, vertical = CliSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = banner.message,
                style = CliType.small,
                color = noticeColor,
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(CliSpacing.sm))
            CliButton(
                label = banner.actionLabel ?: stringResource(R.string.cli_common_btn_ok),
                color = noticeColor,
                onClick = {
                    when (banner.action) {
                        FoxholeBannerAction.ACCEPT_PROTOCOL_RECOMMENDATION ->
                            viewModel.onProtocolRecommendationAccepted()
                        FoxholeBannerAction.ACCEPT_NETWORK_RULE_PROFILE ->
                            viewModel.onNetworkRuleProfileSwitchAccepted()
                        null -> Unit
                    }
                    onClear()
                },
            )
        }
    }
}

private fun HomeViewModel.dismissBannerAction(action: FoxholeBannerAction?) {
    when (action) {
        FoxholeBannerAction.ACCEPT_PROTOCOL_RECOMMENDATION -> onProtocolRecommendationDismissed()
        FoxholeBannerAction.ACCEPT_NETWORK_RULE_PROFILE -> onNetworkRuleProfileSwitchDismissed()
        null -> Unit
    }
}

private val actionBannerSaver: Saver<FoxholeBannerEvent?, Any> = Saver(
    save = { banner ->
        banner?.let {
            listOf(
                it.message,
                it.tone.name,
                it.actionLabel,
                it.action?.name,
                it.durationMillis,
                it.expiresAtElapsedMs,
                it.showInTopNotice,
            )
        }
    },
    restore = { saved ->
        val fields = saved as? List<*> ?: return@Saver null
        val message = fields.getOrNull(0) as? String ?: return@Saver null
        val tone = FoxholeBannerTone.entries.firstOrNull { it.name == fields.getOrNull(1) }
        FoxholeBannerEvent(
            message = message,
            tone = tone ?: FoxholeBannerTone.INFO,
            actionLabel = fields.getOrNull(2) as? String,
            action = FoxholeBannerAction.entries.firstOrNull { it.name == fields.getOrNull(3) },
            durationMillis = fields.getOrNull(4) as? Long,
            expiresAtElapsedMs = fields.getOrNull(5) as? Long,
            showInTopNotice = fields.getOrNull(6) as? Boolean ?: true,
        )
    },
)

private fun cliTerminalStrings(resources: Resources) = CliTerminalStrings(
    bootLoading = resources.getString(R.string.cli_home_term_boot_loading),
    bootReady = resources.getString(R.string.cli_home_term_boot_ready),
    connecting = resources.getString(R.string.cli_home_term_connecting),
    connected = resources.getString(R.string.cli_home_term_connected),
    tunnelUp = resources.getString(R.string.cli_home_term_tunnel_up),
    tunnelUpNamed = resources.getString(R.string.cli_home_term_tunnel_up_named),
    vpnEstablished = resources.getString(R.string.cli_home_term_vpn_established),
    vpnExitFailed = resources.getString(R.string.cli_home_term_vpn_ip_failed),
    i2pEstablished = resources.getString(R.string.cli_home_term_i2p_established),
    reconnecting = resources.getString(R.string.cli_home_term_reconnecting),
    error = resources.getString(R.string.cli_home_term_error),
    unknown = resources.getString(R.string.cli_home_term_unknown_error),
    closed = resources.getString(R.string.cli_home_term_closed),
    torBesideVpn = resources.getString(R.string.cli_home_term_tor_beside_vpn),
    torStarting = resources.getString(R.string.cli_home_term_tor_starting),
    torConnecting = resources.getString(R.string.cli_home_term_tor_connecting),
    torCircuits = resources.getString(R.string.cli_home_term_tor_circuits),
    torConnected = resources.getString(R.string.cli_home_term_tor_connected),
    torExitLookup = resources.getString(R.string.cli_home_term_tor_ip_lookup),
    torExitFailed = resources.getString(R.string.cli_home_term_tor_ip_failed),
    torStopped = resources.getString(R.string.cli_home_term_tor_stopped),
    i2pStarting = resources.getString(R.string.cli_home_term_i2p_starting),
    i2pDiscovering = resources.getString(R.string.cli_home_term_i2p_discovering),
    i2pTunnels = resources.getString(R.string.cli_home_term_i2p_tunnels),
    i2pWaiting = resources.getString(R.string.i2p_readiness_waiting),
    i2pTunnelsCount = resources.getString(R.string.cli_home_term_i2p_tunnels_count),
    i2pConnected = resources.getString(R.string.cli_home_term_i2p_connected),
    i2pStopped = resources.getString(R.string.cli_home_term_i2p_stopped),
    disconnectingVpn = resources.getString(R.string.cli_home_term_disconnecting_vpn),
    disconnectingTor = resources.getString(R.string.cli_home_term_disconnecting_tor),
    disconnectingI2p = resources.getString(R.string.cli_home_term_disconnecting_i2p),
    disconnectingAndroidTunnel = resources.getString(R.string.cli_home_term_disconnecting_android_tunnel),
    exitKeyIp = resources.getString(R.string.cli_home_term_key_ip),
    exitKeyGeo = resources.getString(R.string.cli_home_term_key_geo),
    exitKeyIsp = resources.getString(R.string.cli_home_term_key_isp),
    stepTunnel = resources.getString(R.string.cli_home_term_step_tunnel),
    torConnectingTitle = resources.getString(R.string.cli_home_term_tor_connecting_title),
    torEstablished = resources.getString(R.string.cli_home_term_tor_established),
    reasonLabels = mapOf(
        AutoConnectReasonCode.HANDSHAKE_TIMEOUT to
            resources.getString(R.string.cli_home_term_reason_handshake_timeout),
        AutoConnectReasonCode.VALIDATION_TIMEOUT to
            resources.getString(R.string.cli_home_term_reason_validation_timeout),
        AutoConnectReasonCode.LATENCY_ENDPOINT_BLOCKED to
            resources.getString(R.string.cli_home_term_reason_latency_blocked),
        AutoConnectReasonCode.DNS_FAILURE to
            resources.getString(R.string.cli_home_term_reason_dns_failure),
        AutoConnectReasonCode.CONNECT_ERROR to
            resources.getString(R.string.cli_home_term_reason_connect_error),
        AutoConnectReasonCode.RESTORED_LAST_GOOD to
            resources.getString(R.string.cli_home_term_reason_restored_last_good),
    ),
)

private fun bannerTone(tone: FoxholeBannerTone): CliLineTone = when (tone) {
    FoxholeBannerTone.ERROR -> CliLineTone.ERR
    FoxholeBannerTone.WARNING -> CliLineTone.WARN
    FoxholeBannerTone.SUCCESS -> CliLineTone.INFO
    FoxholeBannerTone.INFO -> CliLineTone.INFO
}

@Composable
private fun CliPendingNoticeContent(
    viewModel: HomeViewModel,
    pending: CliPendingBanners,
) {
    pending.action?.let { banner ->
        CliActionBannerRow(viewModel, banner, onClear = {
            if (pending.action == banner) pending.action = null
        })
    }
    pending.notice?.let { notice ->
        val noticeId = pending.noticeId
        CliUserNoticeRow(
            notice = notice,
            noticeId = noticeId,
            lifetime = pending.lifetime,
            onDismiss = { if (pending.noticeId == noticeId) pending.notice = null },
        )
    }
}

@Composable
private fun CliMainTabNavigator(
    viewModel: HomeViewModel,
    screenBinding: MutableState<CliScreen>,
    terminal: CliTerminalState,
    terminalListState: LazyListState,
    terminalFollowsOutput: Boolean,
    onTerminalFollowsOutputChanged: (Boolean) -> Unit,
    openRouter: () -> Unit,
    mapOriginBinding: MutableState<CliScreen>,
    onRouterClosed: () -> Unit,
) {
    var screen by screenBinding
    var mapOrigin by mapOriginBinding
    CliTabPager(
        screen = screen,
        viewModel = viewModel,
        terminal = terminal,
        terminalListState = terminalListState,
        terminalFollowsOutput = terminalFollowsOutput,
        onTerminalFollowsOutputChanged = onTerminalFollowsOutputChanged,
        onOpenMap = {
            mapOrigin = if (screen == CliScreen.SETTINGS) CliScreen.SETTINGS else CliScreen.HOME
            screen = CliScreen.MAP
        },
        onOpenProfiles = { screen = CliScreen.PROFILES },
        onOpenRouter = openRouter,
        onRouterClosed = onRouterClosed,
    )
}

@Composable
private fun CliDockNavigation(
    interfaceModeBinding: State<InterfaceMode>,
    screenBinding: MutableState<CliScreen>,
    dockScreens: List<CliScreen>,
    dockOrderBinding: State<List<String>>,
    mapOriginBinding: MutableState<CliScreen>,
    navigate: (CliScreen) -> Unit,
) {
    val interfaceMode by interfaceModeBinding
    val screen by screenBinding
    val dockOrder by dockOrderBinding
    var mapOrigin by mapOriginBinding
    CliHintBar(
        current = cliDockSelectedScreen(
            screen,
            interfaceMode,
            CliScreen.MAP in dockScreens,
            mapOrigin,
            CliScreen.ROUTER in dockScreens
        ),
        onSelect = { target ->
            if (target == CliScreen.MAP) {
                mapOrigin = CliScreen.HOME
            }
            navigate(target)
        },
        screens = dockScreens,
        optionalOrder = dockOrder,
    )
}

@Composable
private fun ObserveDockShortcuts(viewModel: HomeViewModel, dockScreens: List<CliScreen>, routerDockVisible: Boolean) {
    val settingsHydrated by viewModel.container.settingsRepository.hydrated.collectAsStateWithLifecycle()
    val visibleOptional = buildList {
        if (CliScreen.MAP in dockScreens) add("MAP")
        if (CliScreen.WEBAPPS in dockScreens) add("WEBAPPS")
        if (CliScreen.STATS in dockScreens) add("STATS")
        if (routerDockVisible) add("ROUTER")
    }
    var previousOptional by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(settingsHydrated, visibleOptional) {
        if (!settingsHydrated) return@LaunchedEffect
        val actualSettings = viewModel.container.settingsRepository.settings.value
        val active = activeDockShortcuts(actualSettings, viewModel)
        val previous = previousOptional
        var order = viewModel.container.settingsRepository.navigation.dockOptionalOrder.value
        if (previous == null) {
            order = order + active.filterNot(order::contains)
        } else {
            active.filterNot(previous::contains).forEach { key -> order = order.filterNot { it == key } + key }
        }
        viewModel.container.settingsRepository.navigation.updateDockOptionalOrder(order)
        previousOptional = active.toSet()
    }
}

@Composable
private fun CliStartupNotices(viewModel: HomeViewModel) {
    CliQuickStartSheet(viewModel = viewModel)

    val betaNoticeRequired by viewModel.betaNoticeRequired.collectAsStateWithLifecycle()
    if (betaNoticeRequired) {
        CliBetaNoticeSheet(onAcknowledge = viewModel::onBetaNoticeAcknowledged)
    } else {
        CliUpdateNoticeSheet(viewModel = viewModel)
    }
    CliConnectionHapticEffect(viewModel = viewModel)
}
