package com.foxhole.guard.runtime

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.foxhole.core.model.ConnectionSnapshot
import com.foxhole.core.model.ConnectionState
import com.foxhole.core.model.LOCAL_GUARD_PROFILE_ID
import com.foxhole.core.model.RoutingModePreset
import com.foxhole.core.model.Settings
import com.foxhole.core.model.TOR_ONLY_PROFILE_ID
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.home.CliConnectMode
import com.foxhole.guard.ui.cli.home.configuredConnectMode
import com.foxhole.guard.withStoredAppLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal enum class GuardTileKind(val title: Int, val icon: Int, val route: RoutingModePreset? = null) {
    AUTO(R.string.qs_auto, R.drawable.qs_vpn),
    VPN(R.string.qs_vpn, R.drawable.qs_vpn, RoutingModePreset.VPN),
    TOR(R.string.qs_tor, R.drawable.qs_tor, RoutingModePreset.TOR),
    VPN_TOR(R.string.qs_vpn_tor, R.drawable.qs_vpn_tor, RoutingModePreset.VPN_TOR),
    I2P(R.string.qs_i2p, R.drawable.qs_i2p),
    FIREWALL(R.string.qs_firewall, R.drawable.qs_firewall),
    DNS(R.string.qs_dns, R.drawable.qs_dns),
}

internal data class GuardTileState(val shown: GuardTileKind, val available: Boolean, val active: Boolean) {
    fun subtitle(connection: ConnectionState): Int = when {
        !available -> R.string.qs_unavailable
        !active -> R.string.cli_common_off
        shown.route == null || connection == ConnectionState.CONNECTED -> R.string.cli_common_on
        connection == ConnectionState.DISCONNECTING -> R.string.status_disconnecting
        else -> R.string.status_connecting
    }
}

private fun GuardTileKind.available(settings: Settings): Boolean = when (this) {
    GuardTileKind.VPN -> true
    GuardTileKind.I2P -> settings.i2p.enabled
    GuardTileKind.FIREWALL -> (settings.expert.firewallEnabled || settings.expert.firewallPausedFromTile) &&
        settings.expert.pendingQuarantinePackages.isEmpty()
    GuardTileKind.DNS -> settings.dns.filteringEnabled || settings.dns.filteringPausedFromTile
    else -> settings.privacyRoute.permitted
}

private fun ConnectionSnapshot.activeTileRoute(selected: GuardTileKind): GuardTileKind? = when {
    profileId == LOCAL_GUARD_PROFILE_ID || state == ConnectionState.IDLE || state == ConnectionState.ERROR -> null
    profileId == TOR_ONLY_PROFILE_ID -> GuardTileKind.TOR
    torActive || appliedTorRoute != null -> GuardTileKind.VPN_TOR
    state == ConnectionState.CONNECTED -> GuardTileKind.VPN
    else -> selected
}

internal fun GuardTileKind.presentation(settings: Settings, connection: ConnectionSnapshot): GuardTileState {
    val selected = when (configuredConnectMode(settings)) {
        CliConnectMode.VPN -> GuardTileKind.VPN
        CliConnectMode.TOR -> GuardTileKind.TOR
        CliConnectMode.VPN_TOR -> GuardTileKind.VPN_TOR
    }
    val activeRoute = connection.activeTileRoute(selected)
    val shown = if (this == GuardTileKind.AUTO) activeRoute ?: selected else this
    val active = when (this) {
        GuardTileKind.I2P -> settings.i2p.engaged
        GuardTileKind.FIREWALL -> settings.expert.firewallEnabled
        GuardTileKind.DNS -> settings.dns.filteringEnabled
        else -> shown == activeRoute
    }
    return GuardTileState(shown, available(settings), active)
}

private const val COMMAND_TARGET = "com.foxhole.guard.runtime.GuardTileEntry"
private const val COMMAND_AGE_MS = 30_000L

internal data class GuardTileCommand(val kind: GuardTileKind, val shown: GuardTileKind, val enable: Boolean, val profile: Long?, val issued: Long) {
    fun fresh(): Boolean = SystemClock.elapsedRealtime() - issued in 0..COMMAND_AGE_MS

    fun intent(context: Context): Intent = Intent().setClassName(context.packageName, COMMAND_TARGET)
        .setAction(kind.name)
        .putExtra("shown", shown.name)
        .putExtra("profile", profile ?: Long.MIN_VALUE)
        .putExtra("enable", enable)
        .putExtra("issued", issued)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    companion object {
        fun read(context: Context, intent: Intent?): GuardTileCommand? {
            if (intent == null || intent.component != ComponentName(context.packageName, COMMAND_TARGET)) return null
            val kind = GuardTileKind.entries.firstOrNull { it.name == intent.action } ?: return null
            val shown = GuardTileKind.entries.firstOrNull { it.name == intent.getStringExtra("shown") } ?: return null
            val profile = intent.getLongExtra("profile", Long.MIN_VALUE).takeUnless { it == Long.MIN_VALUE }
            return GuardTileCommand(
                kind,
                shown,
                intent.getBooleanExtra("enable", false),
                profile,
                intent.getLongExtra("issued", 0)
            )
                .takeIf { it.fresh() && intent.hasExtra("enable") }
        }
    }
}

abstract class GuardScenarioTileService internal constructor(private val kind: GuardTileKind) : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null
    private val graph get() = (application as FoxholeApplication).appGraph

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(newBase.withStoredAppLocale())

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch {
            val repository = graph.settingsRepository
            repository.current()
            combine(repository.settings, graph.connectionController.snapshot) { settings, snapshot ->
                kind.presentation(settings, snapshot) to snapshot
            }.collect { (state, snapshot) -> render(state, snapshot.state) }
        }
    }

    private fun render(state: GuardTileState, connection: ConnectionState) {
        val tile = qsTile ?: return
        val label = getString(state.shown.title)
        val subtitle = getString(state.subtitle(connection))
        tile.label = if (kind == GuardTileKind.AUTO) "${getString(R.string.qs_auto)} · $label" else label
        tile.icon = Icon.createWithResource(this, state.shown.icon)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = subtitle
        tile.contentDescription = "${tile.label}, $subtitle"
        tile.state = when {
            !state.available -> Tile.STATE_UNAVAILABLE
            state.active -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val repository = graph.settingsRepository
        if (!repository.hydrated.value) return
        val snapshot = graph.connectionController.snapshot.value
        val state = kind.presentation(repository.settings.value, snapshot)
        if (!state.available) return
        val command =
            GuardTileCommand(kind, state.shown, !state.active, snapshot.profileId, SystemClock.elapsedRealtime())
        if (isLocked) unlockAndRun { launch(command) } else launch(command)
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun launch(command: GuardTileCommand) {
        if (!command.fresh()) return
        val intent = command.intent(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    kind.ordinal,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        } else {
            startActivityAndCollapse(intent)
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

class FoxholeTileService : GuardScenarioTileService(GuardTileKind.AUTO)
class GuardVpnTileService : GuardScenarioTileService(GuardTileKind.VPN)
class GuardTorTileService : GuardScenarioTileService(GuardTileKind.TOR)
class GuardVpnTorTileService : GuardScenarioTileService(GuardTileKind.VPN_TOR)
class GuardI2pTileService : GuardScenarioTileService(GuardTileKind.I2P)
class GuardFirewallTileService : GuardScenarioTileService(GuardTileKind.FIREWALL)
class GuardDnsTileService : GuardScenarioTileService(GuardTileKind.DNS)
