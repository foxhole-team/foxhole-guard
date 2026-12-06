package com.foxhole.guard.router

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.foxhole.guard.R
import com.foxhole.guard.router.ui.RouterPixelLoader
import com.foxhole.guard.ui.cli.CliRadius
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private enum class Request { READ, PLAN, CONFIRM }

/** Notification intents select a review. Only the final button can consume a particular plan. */
@Composable
internal fun RouterUpdateNoticeScreen(entry: RouterUpdateEntry, dismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val notices = remember(context) { RouterUpdateNotices(context) }
    val link = remember(context) { RouterNoticeLink(context) }
    var resumed by remember { mutableStateOf(false) }
    val review = remember(entry) { RouterNoticeReview(entry) }
    val percent by review.progress.collectAsState()
    LifecycleResumeEffect(entry) {
        resumed = true
        onPauseOrDispose {
            resumed = false
            review.request = Request.READ
            review.plan = null
        }
    }
    LaunchedEffect(entry, review.attempt, resumed) {
        if (resumed) review.refresh(link, notices)
    }
    review.Dialog(percent, dismiss)
}

@Composable
private fun RouterNoticeReview.Dialog(percent: Int?, dismiss: () -> Unit) {
    val modal = com.foxhole.guard.ui.motion.modalAppearance()
    val shape = androidx.compose.material3.AlertDialogDefaults.shape
    AlertDialog(
        shape = shape,
        containerColor = modal.surface,
        textContentColor = modal.secondary,
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.guard_router_router_updates_title)) },
        text = {
            com.foxhole.guard.ui.motion.ModalWindowDim(modal.scrim)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                version?.takeUnless { done }?.let {
                    Text(
                        stringResource(R.string.guard_router_router_updates_available_version, it)
                    )
                }
                Text(stringResource(label))
                if (busy && !done) {
                    percent?.let { value ->
                        LinearProgressIndicator(progress = { value / 100f }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.guard_router_router_updates_progress, value))
                    } ?: RouterPixelLoader(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            if (!done) {
                TextButton(shape = CliRadius.shape, enabled = !busy, onClick = {
                    request = if (!ready) Request.READ else if (plan == null) Request.PLAN else Request.CONFIRM
                    attempt++
                }) {
                    Text(
                        stringResource(
                            if (!ready) {
                                R.string.guard_router_router_updates_check_entry
                            } else if (plan == null) {
                                R.string.router_update_manual
                            } else {
                                R.string.guard_router_router_updates_apply
                            }
                        )
                    )
                }
            }
        },
        dismissButton = {
            TextButton(shape = CliRadius.shape, onClick = dismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

private fun staleUpdatePlan(): Nothing = throw RouterUpdateFailure(RouterUpdateFailureReason.STALE_PLAN)

private class RouterNoticeReview(private val entry: RouterUpdateEntry) {
    var request by mutableStateOf(Request.READ)
    var attempt by mutableIntStateOf(0)
    var plan by mutableStateOf<RouterUpdatePlan?>(null)
    var label by mutableIntStateOf(R.string.guard_router_router_updates_waiting)
    var version by mutableStateOf<String?>(null)
    val progress = kotlinx.coroutines.flow.MutableStateFlow<Int?>(null)
    var ready by mutableStateOf(false)
    var busy by mutableStateOf(true)
    var done by mutableStateOf(false)

    suspend fun refresh(link: RouterNoticeLink, notices: RouterUpdateNotices) {
        val token = entry.token
        busy = true
        ready = false
        done = false
        progress.value = null
        label = R.string.guard_router_router_updates_checking
        try {
            val target = notices.target(token) ?: staleUpdatePlan()
            val operation = request
            val prepared = plan
            plan = null
            val completed = withTimeoutOrNull(210_000) {
                link.session(target.pairingId) { pair, api, session ->
                    visit(link, notices, target, pair, api, session, operation, prepared)
                }
                true
            }
            if (completed != true) label = R.string.guard_router_router_updates_unreachable
        } catch (cancelled: CancellationException) { throw cancelled } catch (e: RouterUpdateFailure) {
            label = com.foxhole.guard.router.ui.routerUpdateFailureLabel(e.reason)
        } catch (_: Exception) { label = R.string.guard_router_router_updates_unreachable } finally {
            busy = false
            progress.value = null
        }
    }

    private suspend fun visit(
        link: RouterNoticeLink,
        notices: RouterUpdateNotices,
        target: RouterUpdateTarget,
        pair: String,
        api: RouterPanelApi,
        session: RouterPanelSession,
        operation: Request,
        prepared: RouterUpdatePlan?,
    ) {
        val token = entry.token
        val backend = link.provisioner
        val status = backend.updateStatus(api, session)
        if (status.routerId != target.routerId || notices.target(token) != target) {
            staleUpdatePlan()
        }
        version = target.version
        if (notices.receipt(token) == null) {
            requireNoticeTarget(status, pair, target)
            when (operation) {
                Request.READ, Request.PLAN -> {
                    prepare(link, notices, target, pair, api, session, operation, status)
                    return
                }
                Request.CONFIRM -> confirm(link, notices, target, pair, api, session, prepared, status)
            }
        }
        observeApply(link, notices, target, pair, api, session)
    }

    private suspend fun prepare(
        link: RouterNoticeLink,
        notices: RouterUpdateNotices,
        target: RouterUpdateTarget,
        pair: String,
        api: RouterPanelApi,
        session: RouterPanelSession,
        operation: Request,
        initial: RouterUpdateStatus,
    ) {
        val token = entry.token
        var status = initial
        val backend = link.provisioner
        if (status.deviceDownloadRequired) {
            val explicit = operation == Request.PLAN
            if ((!entry.allowRelay && !explicit) ||
                !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { notices.reserveRelay(token, explicit) }
            ) {
                label = R.string.router_update_notice_action_needed
                ready = true
                return
            }
            label = R.string.guard_router_router_updates_device_download
            status = link.relay.prepare(api, session, status) { value -> progress.value = value }
                ?: staleUpdatePlan()
            progress.value = null
            if (status.noticeTarget(pair, System.currentTimeMillis()) != target || !link.selected(pair)) {
                staleUpdatePlan()
            }
        }
        plan = backend.updatePlan(api, session, status)
        label = if (plan?.impact == RouterEngineImpact.RECONNECT_REQUIRED) {
            R.string.guard_router_router_updates_reconnect_note
        } else {
            R.string.guard_router_router_updates_available
        }
        ready = true
    }

    private suspend fun confirm(
        link: RouterNoticeLink,
        notices: RouterUpdateNotices,
        target: RouterUpdateTarget,
        pair: String,
        api: RouterPanelApi,
        session: RouterPanelSession,
        prepared: RouterUpdatePlan?,
        status: RouterUpdateStatus,
    ) {
        val token = entry.token
        val backend = link.provisioner
        if (prepared == null || !link.selected(pair) || !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                notices.claim(token, target, status, prepared)
            }
        ) {
            staleUpdatePlan()
        }
        backend.applyUpdate(api, session, status, prepared)
    }

    private suspend fun verifyFinishedApply(
        backend: RouterHttpProvisioner,
        api: RouterPanelApi,
        session: RouterPanelSession,
        status: RouterUpdateStatus,
        target: RouterUpdateTarget,
        claim: RouterUpdateClaim,
        job: RouterUpdateJob,
    ) {
        val after = backend.updateStatus(api, session)
        val sameRouter = after.routerId == target.routerId && after.revision >= status.revision
        if (sameRouter && after.verifiedApply(job, claim.plan, target.version, claim.revision) &&
            after.installedModules.inventoryHash() == claim.inventory
        ) {
            done = true
            label = R.string.router_update_applied
        } else {
            throw RouterUpdateFailure(
                job.progress.failureReason ?: RouterUpdateFailureReason.STALE_PLAN
            )
        }
        progress.value = null
    }

    private suspend fun observeApply(
        link: RouterNoticeLink,
        notices: RouterUpdateNotices,
        target: RouterUpdateTarget,
        pair: String,
        api: RouterPanelApi,
        session: RouterPanelSession,
    ) {
        val token = entry.token
        val backend = link.provisioner
        val claim = notices.receipt(token) ?: staleUpdatePlan()
        val start = SystemClock.elapsedRealtime()
        do {
            val status = backend.updateStatus(api, session)
            if (status.routerId != target.routerId || !link.selected(pair)) {
                throw RouterApiFailure(
                    RouterApiError.IDENTITY
                )
            }
            val ref = listOfNotNull(status.activeOwnJob, status.lastOwnJob).firstOrNull {
                it.operation == RouterUpdateOperation.APPLY && it.planId == claim.plan
            }
            if (ref != null) {
                val job = backend.updateJob(api, session, status, ref)
                if (!job.running) {
                    verifyFinishedApply(backend, api, session, status, target, claim, job)
                    return
                }
                label = R.string.guard_router_router_updates_running
                progress.value = job.progress.progressPercent
            } else {
                label = R.string.guard_router_router_updates_waiting
                progress.value = null
            }
            delay(2000)
        } while (SystemClock.elapsedRealtime() - start < 90_000)
    }
}

private fun requireNoticeTarget(status: RouterUpdateStatus, pair: String, target: RouterUpdateTarget) {
    if (status.noticeTarget(pair, System.currentTimeMillis()) != target) {
        staleUpdatePlan()
    }
    if (status.failureReason == RouterUpdateFailureReason.LEGACY_CONNECTION_ACTIVE ||
        status.autoUpdate.suspendedReason == RouterUpdateFailureReason.LEGACY_CONNECTION_ACTIVE
    ) {
        throw RouterUpdateFailure(RouterUpdateFailureReason.LEGACY_CONNECTION_ACTIVE)
    }
}
