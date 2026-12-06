package com.foxhole.guard.ui.cli

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.foxhole.core.model.ThemeMode
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.core.data.profileDatabaseDowngradeDetected
import com.foxhole.guard.ui.HomeViewModel
import com.foxhole.guard.ui.applyBenchmarkIntent
import com.foxhole.guard.ui.applyNetworkRuleSwitchIntent
import com.foxhole.guard.ui.applyWebAppOpenIntent
import com.foxhole.guard.ui.cli.palette.GuardPaletteStore
import com.foxhole.guard.ui.cli.palette.GuardPaletteTheme
import com.foxhole.guard.ui.cli.palette.guardEffectiveThemeMode
import kotlinx.coroutines.launch
import android.graphics.Color as AndroidColor

class CliMainActivity : AppCompatActivity() {
    private val tileCommand = androidx.compose.runtime.mutableStateOf<com.foxhole.guard.runtime.GuardTileCommand?>(null)
    private val routerUpdateNotices by lazy { com.foxhole.guard.router.RouterUpdateNotices(this) }
    private var routerUpdateEntry = androidx.compose.runtime.mutableStateOf<com.foxhole.guard.router.RouterUpdateEntry?>(
        null
    )

    private fun openRouterUpdate(intent: Intent?) {
        routerUpdateNotices.readIntent(intent)?.let { routerUpdateEntry.value = it }
    }

    private fun closeRouterUpdate() {
        routerUpdateEntry.value = null
        if (routerUpdateNotices.readIntent(intent) != null) setIntent(Intent(intent).setAction(null).setData(null))
    }

    private val homeViewModel: HomeViewModel by viewModels { HomeViewModel.factory(application) }
    private var appliedSecureScreenPolicy: Boolean? = null

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            homeViewModel.onVpnPermissionResult(result.resultCode == Activity.RESULT_OK)
        }
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            runCatching {
                (application as FoxholeApplication).appGraph.diagnosticsLogger.record(
                    "permissions",
                    "post notifications permission result granted=$granted",
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) tileCommand.value = com.foxhole.guard.runtime.GuardTileCommand.read(this, intent)
        openRouterUpdate(intent)
        applyDarkEdgeToEdge()
        if (profileDatabaseDowngradeDetected(this)) {
            setContent { CliTheme { CliDatabaseDowngradeScreen() } }
            return
        }
        homeViewModel.applyBenchmarkIntent(intent)
        homeViewModel.applyNetworkRuleSwitchIntent(intent)
        homeViewModel.applyWebAppOpenIntent(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                homeViewModel.secureScreenEnabled.collect(::applySecureScreenPolicy)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                window.decorView.post {
                    homeViewModel.onAppForegrounded()
                }
            }
        }

        val paletteStore = GuardPaletteStore.get(applicationContext)
        setContent {
            val paletteSelection by paletteStore.selection.collectAsStateWithLifecycle()
            val appearance by homeViewModel.appearanceUiState.collectAsStateWithLifecycle()
            val resolvedThemeMode = guardEffectiveThemeMode(
                paletteSelection,
                cliResolvedThemeMode(appearance.themeMode),
            )
            LaunchedEffect(resolvedThemeMode) {
                applyEdgeToEdge(light = resolvedThemeMode == ThemeMode.LIGHT)
            }
            GuardPaletteTheme(
                selection = paletteSelection,
                themeMode = appearance.themeMode,
                accentColor = appearance.accentColor,

                pixelArtEnabled = appearance.pixelArtEnabled,
                hideHints = appearance.hideHints,
            ) {
                LaunchedEffect(Unit) {
                    homeViewModel.requestVpnPermission.collect {
                        val prepareIntent = android.net.VpnService.prepare(this@CliMainActivity)
                        if (prepareIntent == null) {
                            homeViewModel.onVpnPermissionResult(true)
                        } else {
                            vpnPermissionLauncher.launch(prepareIntent)
                        }
                    }
                }
                LaunchedEffect(Unit) {
                    homeViewModel.requestNotificationPermission.collect {
                        requestPostNotificationsIfNeeded()
                    }
                }
                CliApp(viewModel = homeViewModel, routerUpdate = {
                    tileCommand.value?.let { command ->
                        GuardTileAction(
                            homeViewModel,
                            command
                        ) { if (tileCommand.value == command) tileCommand.value = null }
                    }
                    routerUpdateEntry.value?.let {
                        com.foxhole.guard.router.RouterUpdateNoticeScreen(
                            it,
                            ::closeRouterUpdate
                        )
                    }
                })
            }
        }
    }

    override fun onStop() {
        super.onStop()
        homeViewModel.onAppBackgrounded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        tileCommand.value = com.foxhole.guard.runtime.GuardTileCommand.read(this, intent)
        openRouterUpdate(intent)
        homeViewModel.applyBenchmarkIntent(intent)
        homeViewModel.applyNetworkRuleSwitchIntent(intent)
        homeViewModel.applyWebAppOpenIntent(intent)
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            return
        }
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun applySecureScreenPolicy(enabled: Boolean) {
        if (appliedSecureScreenPolicy == enabled) {
            return
        }
        appliedSecureScreenPolicy = enabled
        val secureFlag = WindowManager.LayoutParams.FLAG_SECURE
        if (enabled) {
            window.addFlags(secureFlag)
        } else {
            window.clearFlags(secureFlag)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(!enabled)
        }
        window.decorView.invalidate()
    }

    private fun applyDarkEdgeToEdge() = applyEdgeToEdge(light = false)

    private fun applyEdgeToEdge(light: Boolean) {
        val style = if (light) {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
    }

    companion object {
        const val EXTRA_OPEN_WEB_APP_ID = "open_web_app_id"
    }
}
