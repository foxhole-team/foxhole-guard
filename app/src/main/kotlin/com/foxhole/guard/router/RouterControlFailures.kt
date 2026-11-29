package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

internal class RouterControlFailures(
    private val state: StateFlow<RouterControlState>,
    private val homeBound: () -> Boolean,
    private val clearConnection: () -> Unit,
    private val publish: (RouterControlState) -> Unit,
    private val report: (Long, RouterWizardError, Boolean) -> Unit,
) {
    suspend fun run(ticket: Long, block: suspend () -> Unit) {
        try { block() } catch (
            cancelled: CancellationException
        ) { throw cancelled } catch (failure: RouterUpdateFailure) {
            publish(
                state.value.copy(
                    updates = state.value.updates.copy(plan = null, failure = failure.reason)
                )
            )
        } catch (failure: RouterEngineFailure) {
            engineFailure(failure)
        } catch (failure: RouterApiFailure) {
            apiFailure(ticket, failure)
        } catch (_: RouterHomeVpnRequired) {
            fail(
                ticket,
                RouterWizardError.HOME_VPN
            )
        } catch (_: RouterWifiRequired) {
            fail(
                ticket,
                RouterWizardError.WIFI
            )
        } catch (_: RouterVpnSocketUnavailable) {
            fail(
                ticket,
                RouterWizardError.VPN_ACTIVE
            )
        } catch (_: RouterLocalNetworkPermissionRequired) {
            fail(
                ticket,
                RouterWizardError.LOCAL_NETWORK_PERMISSION
            )
        } catch (failure: RouterSetupFailure) {
            fail(
                ticket,
                failure.kind,
                false
            )
        } catch (_: IOException) {
            fail(
                ticket,
                RouterWizardError.NETWORK
            )
        } catch (_: IllegalArgumentException) {
            fail(
                ticket,
                RouterWizardError.UNSUPPORTED,
                false
            )
        } catch (_: IllegalStateException) { fail(ticket, RouterWizardError.UNAVAILABLE) }
    }

    private fun engineFailure(failure: RouterEngineFailure) {
        if (failure.reason == RouterEngineFailureReason.STALE_SESSION) {
            clearConnection()
            publish(
                state.value.copy(
                    stage = RouterControlStage.OFFLINE,
                    snapshot = null,
                    engines = RouterEngineControlState(failure = failure.reason)
                )
            )
        } else {
            publish(
                state.value.copy(
                    engines = state.value.engines.copy(plan = null, failure = failure.reason)
                )
            )
        }
    }

    private fun apiFailure(ticket: Long, failure: RouterApiFailure) {
        val disconnect = failure.kind in setOf(
            RouterApiError.NETWORK, RouterApiError.IDENTITY, RouterApiError.PIN,
            RouterApiError.CHANGE_PIN, RouterApiError.LOCKED
        )
        val error = if (failure.kind == RouterApiError.NETWORK && homeBound()) {
            RouterWizardError.HOME_VPN
        } else {
            apiError(failure.kind)
        }
        fail(ticket, error, disconnect)
    }

    private fun fail(ticket: Long, error: RouterWizardError, disconnect: Boolean = true) {
        report(ticket, error, disconnect)
    }

    private fun apiError(kind: RouterApiError): RouterWizardError = when (kind) {
        RouterApiError.PIN, RouterApiError.CHANGE_PIN -> RouterWizardError.PIN
        RouterApiError.IDENTITY -> RouterWizardError.IDENTITY
        RouterApiError.LOCKED -> RouterWizardError.LOCKED
        RouterApiError.UNSUPPORTED -> RouterWizardError.UNSUPPORTED
        RouterApiError.INSECURE_TLS -> RouterWizardError.PROFILE
        RouterApiError.NETWORK -> RouterWizardError.NETWORK
        RouterApiError.LIMIT -> RouterWizardError.LIMIT
        else -> RouterWizardError.UNAVAILABLE
    }
}
