package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.foxhole.guard.router.RouterDiscoveryIssue
import com.foxhole.guard.router.RouterDiscoveryKind
import com.foxhole.guard.router.RouterDiscoveryResult
import com.foxhole.guard.router.RouterInstallCatalog
import com.foxhole.guard.ui.cli.components.CliButton

@Composable
internal fun GuardRouterEntrySheet(
    onSetup: () -> Unit,
    onPair: () -> Unit,
    setupEnabled: Boolean = true,
    canInstallRouter: Boolean = false,
    canInspectRouter: Boolean = true,
    installationCatalog: RouterInstallCatalog? = null,
    onFind: (() -> Unit)? = null,
    discovery: RouterDiscoveryResult? = null,
    finding: Boolean = false,

    onConnect: ((Boolean) -> Unit)? = null,
    onCancelDiscovery: (() -> Unit)? = null,
    wifiConnected: Boolean? = null,
) {
    val observedWifi by rememberRouterWifiConnected()
    val connected = wifiConnected ?: observedWifi
    val notFound = discovery?.kind == RouterDiscoveryKind.NOT_FOUND

    GuardRouterSheetContent(
        when (discovery?.kind) {
            RouterDiscoveryKind.INSTALLED, RouterDiscoveryKind.SSH_AVAILABLE -> R.string.guard_router_router_review_router_found
            else -> R.string.guard_router_router_review_management
        },
        R.drawable.lin_router,
        titleMaxLines = 2,
        scrollable = false,
        busy = finding,
        actions = {
            if (discovery?.kind !in setOf(RouterDiscoveryKind.INSTALLED, RouterDiscoveryKind.SSH_AVAILABLE)) {
                com.foxhole.guard.ui.motion.SheetIconButton(
                    onClick = onPair,
                    enabled = !finding,
                    modifier = Modifier.size(48.dp)
                ) {
                    androidx.compose.material3.Icon(
                        androidx.compose.ui.res.painterResource(R.drawable.lin_edit),
                        stringResource(R.string.guard_router_router_review_enter_manually),
                        Modifier.size(22.dp)
                    )
                }
            }
            GuardRouterHelpButton(
                R.string.guard_router_vpn_router,
                R.string.guard_router_router_help_setup_pair,
                canInstallRouter = canInstallRouter,
                canInspectRouter = canInspectRouter,
                iconSize = GuardRouterHeaderIconSize
            )
        },
        footer = {
            RouterDiscoveryFooter(onSetup, onPair, setupEnabled, onFind, discovery, finding, onConnect, onCancelDiscovery, connected, notFound)
        },
    ) {
        GuardDiscoveryBody(finding, notFound, discovery?.kind == RouterDiscoveryKind.INSTALLED, discovery?.issue) {
            GuardDiscoveredRouterDetails(canInstallRouter, canInspectRouter, installationCatalog, discovery, notFound)
        }
    }
}

@Composable
private fun GuardDiscoveryBody(
    finding: Boolean,
    notFound: Boolean,

    awaitingAuth: Boolean,
    issue: RouterDiscoveryIssue?,
    details: @Composable () -> Unit
) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val availableHeight = maxHeight
        val compact = availableHeight < 380.dp
        val body = if (compact) {
            Modifier.fillMaxWidth().verticalScroll(
                rememberScrollState()
            )
        } else {
            Modifier.fillMaxSize()
        }
        Column(body, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val art = if (compact) Modifier.heightIn(max = availableHeight * .60f) else Modifier.weight(1f)
            RouterArtworkFrame(art, reserveRadioSpace = false) { artwork ->
                com.foxhole.guard.router.scene.RouterScene(
                    addScreen = true,
                    status = when {
                        finding -> "SEARCHING"
                        notFound -> "NOT FOUND"
                        awaitingAuth -> "READY TO CONNECT"
                        else -> "READY"
                    },
                    vpn = null,
                    exclusions = null,
                    telemetry = null,
                    modifier = artwork,

                )
            }
            if (finding || notFound) {
                if (notFound) {
                    Text(
                        stringResource(discoveryEmptyMessage(issue)),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                details()
            }
        }
    }
}

@Composable
private fun RouterDiscoveryAction(
    notFound: Boolean,
    finding: Boolean,
    connected: Boolean,
    onFind: (() -> Unit)?,
) {
    CliButton(
        label = stringResource(
            if (notFound) {
                R.string.guard_router_router_review_retry_search
            } else {
                R.string.guard_router_router_review_find_router
            }
        ),
        onClick = { onFind?.invoke() },
        modifier = Modifier.fillMaxWidth().heightIn(min = com.foxhole.guard.ui.cli.home.CliPrimaryHomeButtonHeight),
        enabled = !finding && connected && onFind != null,
        filled = false,
    )
}

private fun discoveryEmptyMessage(issue: RouterDiscoveryIssue?): Int =
    when (issue) {
        RouterDiscoveryIssue.ALREADY_ADDED -> R.string.router_find_already_added
        RouterDiscoveryIssue.TLS -> R.string.guard_router_router_discovery_tls
        RouterDiscoveryIssue.UPDATE_VERIFICATION, RouterDiscoveryIssue.PACKAGE_STATUS -> R.string.guard_router_router_discovery_package_check
        else -> R.string.router_search_no_devices
    }

private fun discoveryIssueMessage(issue: RouterDiscoveryIssue, kind: RouterDiscoveryKind): Int =
    when (issue) {
        RouterDiscoveryIssue.ALREADY_ADDED -> R.string.router_find_already_added
        RouterDiscoveryIssue.API_UNAVAILABLE -> if (kind == RouterDiscoveryKind.SSH_AVAILABLE) {
            R.string.guard_router_router_discovery_ssh_only
        } else {
            R.string.guard_router_router_discovery_api_absent
        }
        RouterDiscoveryIssue.TIMEOUT -> R.string.guard_router_router_discovery_timeout
        RouterDiscoveryIssue.TLS -> R.string.guard_router_router_discovery_tls
        RouterDiscoveryIssue.NETWORK -> R.string.guard_router_router_discovery_network
        RouterDiscoveryIssue.UPDATE_VERIFICATION, RouterDiscoveryIssue.PACKAGE_STATUS -> R.string.guard_router_router_discovery_package_check
    }

private fun discoveryKindMessage(kind: RouterDiscoveryKind, canInstallRouter: Boolean, canInspectRouter: Boolean): Int =
    when (kind) {
        RouterDiscoveryKind.INSTALLED -> R.string.guard_router_router_review_package_present
        RouterDiscoveryKind.SSH_AVAILABLE -> if (canInstallRouter) R.string.guard_router_router_review_setup_available else if (canInspectRouter) R.string.help_router_install_unavailable else R.string.help_router_install_manual
        RouterDiscoveryKind.UNKNOWN -> R.string.guard_router_router_review_package_unknown
        RouterDiscoveryKind.NOT_FOUND -> R.string.guard_router_router_review_not_found
    }

@Composable
private fun RouterDiscoveryFooter(
    onSetup: () -> Unit,
    onPair: () -> Unit,
    setupEnabled: Boolean,
    onFind: (() -> Unit)?,
    discovery: RouterDiscoveryResult?,
    finding: Boolean,
    onConnect: ((Boolean) -> Unit)?,
    onCancelDiscovery: (() -> Unit)?,
    connected: Boolean,
    notFound: Boolean,
) {
    if (finding) {
        CliButton(
            label = stringResource(R.string.router_discovery_cancel),
            onClick = { onCancelDiscovery?.invoke() },
            enabled = onCancelDiscovery != null,
            modifier = Modifier.fillMaxWidth(),
            filled = false
        )
        return
    }
    when (discovery?.kind) {
        RouterDiscoveryKind.INSTALLED, RouterDiscoveryKind.SSH_AVAILABLE -> Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CliButton(
                label = stringResource(R.string.router_discovery_cancel),
                onClick = { onCancelDiscovery?.invoke() },
                enabled = !finding && onCancelDiscovery != null,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                filled = false
            )
            if (discovery?.kind == RouterDiscoveryKind.INSTALLED) {
                CliButton(
                    label = stringResource(R.string.router_discovery_continue),
                    onClick = { onConnect?.invoke(false) ?: onPair() },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    enabled = !finding,
                    color = routerConnectColor(),
                    filled = false
                )
            } else {
                CliButton(
                    label = stringResource(R.string.router_discovery_continue),
                    onClick = onSetup,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    enabled = !finding && setupEnabled,
                    filled = false
                )
            }
        }
        else -> {
            RouterDiscoveryAction(notFound, finding, connected, onFind)
        }
    }
}

@Composable
private fun GuardDiscoveredRouterDetails(
    canInstallRouter: Boolean,
    canInspectRouter: Boolean,
    installationCatalog: RouterInstallCatalog?,
    discovery: RouterDiscoveryResult?,
    notFound: Boolean,
) {
    if (discovery?.kind == RouterDiscoveryKind.INSTALLED || discovery?.kind == RouterDiscoveryKind.SSH_AVAILABLE) {
        if (discovery.kind == RouterDiscoveryKind.SSH_AVAILABLE) {
            Text(
                stringResource(R.string.router_discovery_setup_question),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    } else {
        if (discovery == null) {
            RouterFindGuide()
        } else {
            val discoveryMessage = stringResource(
                discovery.issue?.let { issue ->
                    discoveryIssueMessage(issue, discovery.kind)
                } ?: discoveryKindMessage(discovery.kind, canInstallRouter, canInspectRouter)
            )
            Text(discoveryMessage, style = MaterialTheme.typography.bodyMedium)
        }
        if (!notFound) {
            val versions = (
                installationCatalog?.variants.orEmpty().flatMap { it.supportedOpenWrt } +
                    installationCatalog?.compactPlatforms.orEmpty().flatMap { it.supportedOpenWrt }
                ).distinct().sorted()
                .ifEmpty { com.foxhole.guard.router.RouterSupportedBoard.entries.map { it.firmware }.distinct().sorted() }
            RouterFindModelTable(versions)
        }
    }
}
