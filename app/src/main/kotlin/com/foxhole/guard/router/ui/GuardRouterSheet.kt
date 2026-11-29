package com.foxhole.guard.router.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
    if (finding || notFound) {
        val noDevices = discoveryEmptyMessage(discovery?.issue)
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RouterConnectionSearchMessage(finding, noDevices, Modifier.weight(1f))
            if (finding) {
                CliButton(
                    label = stringResource(R.string.router_discovery_cancel),
                    onClick = { onCancelDiscovery?.invoke() },
                    enabled = onCancelDiscovery != null,
                    icon = R.drawable.lin_cross,
                    modifier = Modifier.fillMaxWidth(),
                    filled = false
                )
            } else {
                CliButton(
                    label = stringResource(R.string.guard_router_router_review_retry_search),
                    onClick = { onFind?.invoke() },
                    enabled = connected && onFind != null,
                    icon = R.drawable.lin_restart,
                    modifier = Modifier.fillMaxWidth(),
                    filled = false
                )
                CliButton(
                    label = stringResource(R.string.guard_router_router_review_enter_manually),
                    onClick = onPair,
                    icon = R.drawable.lin_edit,
                    modifier = Modifier.fillMaxWidth(),
                    filled = false
                )
            }
        }
        return
    }
    GuardRouterSheetContent(
        when (discovery?.kind) {
            RouterDiscoveryKind.INSTALLED -> R.string.router_discovery_ready_to_pair
            RouterDiscoveryKind.SSH_AVAILABLE -> R.string.guard_router_router_review_router_found
            else -> R.string.guard_router_router_review_management
        },
        R.drawable.lin_router,
        titleMaxLines = 2,
        busy = finding,
        actions = {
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
        val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        val illustrationHeight = if (windowHeight < 600.dp) 120.dp else 176.dp
        Box(Modifier.fillMaxWidth().height(illustrationHeight), contentAlignment = Alignment.Center) {
            GuardRouterIllustration(
                Modifier.fillMaxSize(),
                searching = finding,
                connected = discovery?.kind == RouterDiscoveryKind.INSTALLED
            )
        }
        RouterFindBetaBadge()
        GuardDiscoveredRouterDetails(canInstallRouter, canInspectRouter, installationCatalog, discovery, notFound)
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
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
            CliButton(
                label = stringResource(R.string.guard_router_router_review_enter_manually),
                onClick = onPair,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !finding,
                filled = false,
            )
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
            RouterFindGuide(canInstallRouter, canInspectRouter)
        } else {
            val discoveryMessage = stringResource(
                discovery.issue?.let { issue ->
                    discoveryIssueMessage(issue, discovery.kind)
                } ?: discoveryKindMessage(discovery.kind, canInstallRouter, canInspectRouter)
            )
            Text(discoveryMessage, style = MaterialTheme.typography.bodyMedium)
        }
        if (!notFound) {
            Text(
                stringResource(R.string.guard_router_router_review_compatibility),
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            val versions = (
                installationCatalog?.variants.orEmpty().flatMap { it.supportedOpenWrt } +
                    installationCatalog?.compactPlatforms.orEmpty().flatMap { it.supportedOpenWrt }
                ).distinct().sorted()
                .ifEmpty { com.foxhole.guard.router.RouterSupportedBoard.entries.map { it.firmware }.distinct().sorted() }
            GuardRouterReviewTable(listOf("OpenWrt" to versions.joinToString(", ")))
            RouterFindModelTable()
        }
    }
}
