package com.foxhole.guard.router

import android.content.Context
import android.net.ConnectivityManager
import androidx.annotation.Keep
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.foxhole.guard.FoxholeApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Socket
import java.util.concurrent.TimeUnit

/** Only the selected, enabled pairing may open an update session on its pinned physical LAN. */
internal class RouterNoticeLink(context: Context) {
    private val app = context.applicationContext as FoxholeApplication
    private val manager = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
    private val pairing = EncryptedRouterPairingStore(app)
    private val preferences = LocalRouterControlPreferenceStore(app, pairings = pairing)
    private val protection = object : RouterSocketProtection {
        override fun protect(socket: Socket) = GuardRouterSocketOwners.protect(socket)
        override fun isCurrent(socket: Socket) = GuardRouterSocketOwners.isCurrent(socket)
    }
    private val access = { requireRouterLocalNetworkAccess(app) }
    private val transport = WifiRouterWizardTransport(manager, socketProtection = protection, accessCheck = access)
    val provisioner = RouterHttpProvisioner(localAddress = { identity ->
        requireNotNull(
            RouterWifiConnection.select(manager, identity.endpoint, protection, access).localAddress.hostAddress
        )
    }, pairingStore = pairing)
    val relay by lazy { RouterDeviceUpdateRelay(RouterDeviceReleaseSource(app.cacheDir)) }

    private fun authorized(): Boolean = app.appGraph.appLockManager.currentLockState() ==
        com.foxhole.guard.core.security.LockState.UNLOCKED

    suspend fun selected(id: String): Boolean = authorized() && transport.hasPhysicalWifi() &&
        pairing.listSaved().selectedId == id && preferences.read(id).enabled

    suspend fun <T> session(expectedPair: String?, run: suspend (String, RouterPanelApi, RouterPanelSession) -> T): T {
        if (!authorized() || !transport.hasPhysicalWifi()) throw RouterApiFailure(RouterApiError.UNAVAILABLE)
        val saved = pairing.read() ?: conflictingRouterState()
        try {
            if (!saved.active) conflictingRouterState()
            if (expectedPair != null && saved.id != expectedPair) conflictingRouterState()
            if (!selected(saved.id)) conflictingRouterState()
            return runSelectedSession(saved, run)
        } finally { saved.clear() }
    }

    private suspend fun <T> runSelectedSession(
        saved: RouterPairing,
        run: suspend (String, RouterPanelApi, RouterPanelSession) -> T,
    ): T =
        transport.openManagement(saved, preferences.read(saved.id)).use { api ->
            api.unlockPairing(saved).use { session ->
                if (!selected(saved.id) || !provisioner.capabilities(api, session).packageUpdates) {
                    unsupportedRouterAction()
                }
                run(saved.id, api, session)
            }
        }
}

@Keep
class RouterUpdateNoticeWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val notices = RouterUpdateNotices(applicationContext)
        if (!notices.permitted()) return Result.success()
        val link = RouterNoticeLink(applicationContext)
        try {
            withTimeoutOrNull(45_000) {
                link.session(null) { pair, api, session ->
                    link.observeAvailableUpdate(pair, api, session, notices)
                }
            }
        } catch (
            cancelled: CancellationException
        ) { throw cancelled } catch (_: Exception) { /* The next scheduled visit can retry on the paired LAN. */ }
        return Result.success()
    }

    private suspend fun RouterNoticeLink.observeAvailableUpdate(
        pair: String,
        api: RouterPanelApi,
        session: RouterPanelSession,
        notices: RouterUpdateNotices,
    ) {
        val backend = provisioner
        var status = backend.updateStatus(api, session)
        val router = status.routerId
        val now = System.currentTimeMillis()
        if (status.shouldCheckForNotice(now, notices.lastCheck(router)) && selected(pair) && notices.reserveCheck(router, now)) {
            if (!awaitNoticeCheck(pair, api, session, status)) return
            status = backend.updateStatus(api, session)
        }
        if (status.routerId == router && selected(pair)) notices.observe(pair, status)
    }

    private suspend fun RouterNoticeLink.awaitNoticeCheck(
        pair: String,
        api: RouterPanelApi,
        session: RouterPanelSession,
        status: RouterUpdateStatus,
    ): Boolean {
        val backend = provisioner
        var job = backend.checkUpdates(api, session, status)
        repeat(8) {
            if (job.running) {
                delay(1500)
                val observed = backend.updateStatus(api, session)
                if (observed.routerId != status.routerId || !selected(pair)) return false
                val ref = listOfNotNull(observed.activeOwnJob, observed.lastOwnJob).firstOrNull {
                    it.jobId == job.jobId && it.operation == RouterUpdateOperation.CHECK
                } ?: return false
                job = backend.updateJob(api, session, observed, ref)
            }
        }
        return job.progress.state == RouterEngineJobState.SUCCEEDED && job.progress.failureReason == null
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<RouterUpdateNoticeWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "paired-router-package-notice",
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
