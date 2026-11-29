package com.foxhole.guard.router

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class RouterPhoneTransfers(
    private val operations: RouterConnectedOperations,
    private val withSession: suspend (
        suspend (Pair<RouterPanelApi, RouterPanelSession>) -> RouterProfileTransfer
    ) -> Unit,
    private val currentPairing: () -> RouterPairing,
    private val operationOwner: () -> Long,
    private val generation: () -> Long,
) {
    suspend fun sendProfile(name: String, configuration: String) = operations.owned {
        withSession { connection -> provisioner.sendProfile(connection.first, connection.second, name, configuration) }
    }

    suspend fun sendSelection(selection: RouterProfileSelection) = operations.owned {
        withSession { connection ->
            provisioner.sendSelection(
                connection.first,
                connection.second,
                currentPairing(),
                selection
            )
        }
    }

    fun currentCatalog(catalog: RouterPhoneTransferCatalog): Boolean =
        catalog.generation == generation() && catalog.pairingId == operations.state.value.preferences?.pairingId &&
            catalog.pairingId == operations.state.value.selectedRouterId

    suspend fun catalog(requests: List<RouterPhoneTransferRequest>, export: suspend (RouterPhoneTransferRequest) -> RouterProfileSelection?): RouterPhoneTransferCatalog? {
        var catalog: RouterPhoneTransferCatalog? = null
        operations.owned {
            require(requests.size <= 65536)
            if (operations.state.value.engines.running || operations.state.value.updates.running) {
                throw RouterApiFailure(
                    RouterApiError.UNAVAILABLE
                )
            }
            val connection = requireConnection()
            val capability = provisioner.phoneTransferCapabilities(connection.first, connection.second)
            checkOwner()
            val choices = mutableListOf<RouterPhoneTransferChoice>()
            for (request in requests.distinct()) {
                currentCoroutineContext().ensureActive()
                checkOwner()
                val selection = try { export(request) } catch (failure: RouterApiFailure) {
                    if (failure.kind in setOf(RouterApiError.UNSUPPORTED, RouterApiError.INSECURE_TLS, RouterApiError.CONFLICT)) {
                        null
                    } else {
                        throw failure
                    }
                } catch (_: IllegalArgumentException) { null }
                checkOwner()
                if (selection != null && request.matches(selection) && provisioner.canTransferPhoneSelection(selection, capability)
                ) {
                    choices += RouterPhoneTransferChoice.capture(selection)
                }
            }
            checkOwner()
            catalog = RouterPhoneTransferCatalog(requireNotNull(operations.state.value.preferences).pairingId, operationOwner(), choices.toList())
        }
        return catalog?.takeIf { currentCatalog(it) && operations.state.value.error == null }
    }

    suspend fun sendChoices(
        catalog: RouterPhoneTransferCatalog,
        ids: Set<String>,
        export: suspend (RouterPhoneTransferRequest) -> RouterProfileSelection?
    ): RouterPhoneTransferResult {
        val confirmed = linkedSetOf<String>()
        operations.owned {
            if (!currentCatalog(catalog)) conflictingRouterState()
            require(ids.isNotEmpty() && ids.size <= 256)
            val choices = catalog.choices.filter { it.choiceId in ids }
            require(choices.size == ids.size)
            if (operations.state.value.engines.running || operations.state.value.updates.running) {
                throw RouterApiFailure(
                    RouterApiError.UNAVAILABLE
                )
            }
            val connection = requireConnection()
            suspend fun currentSelection(choice: RouterPhoneTransferChoice): RouterProfileSelection {
                currentCoroutineContext().ensureActive()
                checkOwner()
                val selected = export(choice.request) ?: conflictingRouterState()
                checkOwner()
                if (!choice.matches(selected)) conflictingRouterState()
                return selected
            }
            // Only explicitly selected configurations reach the router.
            // Validate every selection before the first write.
            for (choice in choices) {
                provisioner.validatePhoneSelection(connection.first, connection.second, currentSelection(choice))
                checkOwner()
            }
            for (choice in choices) {
                val transferred = provisioner.sendSelection(
                    connection.first,
                    connection.second,
                    currentPairing(),
                    currentSelection(choice)
                )
                checkOwner()
                confirmed += choice.choiceId
                publish(
                    operations.state.value.copy(
                        snapshot = transferred.snapshot,
                        selectedServerId = transferred.profileId
                    )
                )
            }
        }
        return RouterPhoneTransferResult(ids.size, confirmed.toSet())
    }
}
