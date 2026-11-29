package com.foxhole.guard.router

import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** An explicit notification tap can request Android VPN consent before dispatching the owned profile. */
class RouterSmartReconnectActivity : ComponentActivity() {
    private val monitor get() = (application as com.foxhole.guard.FoxholeApplication).routerProfileMonitor.smartHome
    private var waitingForConsent = false
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        waitingForConsent = false
        if (it.resultCode == RESULT_OK) reconnect() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!current()) {
            finish()
            return
        }
        waitingForConsent = savedInstanceState?.getBoolean("waiting_for_consent") == true
        val permission = VpnService.prepare(this)
        if (permission == null) {
            reconnect()
        } else if (!waitingForConsent) {
            waitingForConsent = true
            consent.launch(permission)
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("waiting_for_consent", waitingForConsent)
        super.onSaveInstanceState(outState)
    }
    private fun current(): Boolean {
        val token = intent.getStringExtra(RouterSmartHomeService.EXTRA_TOKEN) ?: return false
        val epoch = intent.getLongExtra(RouterSmartHomeService.EXTRA_EPOCH, -1)
        return intent.action == RouterSmartHomeService.ACTION_CONNECT && monitor.canRequestManual(epoch, token)
    }
    private fun reconnect() {
        lifecycleScope.launch {
            try {
                if (current()) {
                    monitor.manualReconnect(
                        intent.getLongExtra(RouterSmartHomeService.EXTRA_EPOCH, -1),
                        requireNotNull(intent.getStringExtra(RouterSmartHomeService.EXTRA_TOKEN))
                    )
                }
            } catch (
                cancelled: CancellationException
            ) { throw cancelled } catch (
                _: Exception
            ) { /* The monitor retains a retry while the pause is still owned. */ } finally { finish() }
        }
    }
}
