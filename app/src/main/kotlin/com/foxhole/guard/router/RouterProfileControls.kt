package com.foxhole.guard.router

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal class RouterProfileControls(
    private val operations: RouterConnectedOperations,
    private val copyProfile: suspend (String) -> Unit,
    private val importProfile: suspend (String) -> Boolean,
    private val importAuthenticatedProfile: (suspend (RouterAuthenticatedProfileImport) -> Boolean)?,
    private val pairingId: () -> String,
    private val pairingIdentity: () -> RouterTlsIdentity,
) {
    suspend fun copyServer(id: String) = operations.owned {
        val content = serverContent(id)
        checkOwner()
        copyProfile(content)
        checkOwner()
    }

    suspend fun showServer(id: String, onProfile: (String) -> Unit) = operations.owned {
        val content = serverContent(id)
        checkOwner()
        onProfile(content)
        checkOwner()
    }

    suspend fun importServer(id: String): Boolean {
        var stored = false
        operations.owned {
            val content = serverContent(id)
            checkOwner()
            stored = importProfile(content)
            checkOwner()
            if (!stored) publish(state.value.copy(error = RouterWizardError.PROFILE))
        }
        return stored
    }

    private suspend fun RouterConnectedOperations.serverContent(id: String): String {
        val connection = requireConnection()
        if (state.value.snapshot?.servers?.none { it.routerControlText("id") == id } != false) {
            unsupportedRouterAction()
        }
        val result = connection.first.mobileRequest(
            RouterMobileAction.PROFILE_GET,
            JsonObject(mapOf("token" to JsonPrimitive(connection.second.token()), "id" to JsonPrimitive(id)))
        )
        checkOwner()
        if (result.routerControlText("id") != id) invalidRouterResponse()
        return routerWholeShareContent(result)
    }

    suspend fun removeServer(id: String, expectedRevision: Long) = operations.owned {
        val connection = requireConnection()
        if (state.value.snapshot?.revision != expectedRevision ||
            state.value.snapshot?.servers?.none { it.routerControlText("id") == id } != false
        ) {
            conflictingRouterState()
        }
        connection.first.mobileRequest(
            RouterMobileAction.PROFILE_DELETE,
            JsonObject(
                mapOf(
                    "token" to JsonPrimitive(connection.second.token()),
                    "revision" to JsonPrimitive(expectedRevision),
                    "id" to JsonPrimitive(id)
                )
            )
        )
        checkOwner()
        val result = provisioner.snapshot(connection.first, connection.second)
        checkOwner()
        if (result.servers.any { it.routerControlText("id") == id }) invalidRouterResponse()
        publish(
            state.value.copy(
                snapshot = result,
                selectedServerId = if (state.value.selectedServerId == id) result.desiredServerId else state.value.selectedServerId
            )
        )
    }

    suspend fun copyRemoteClient(id: String) = operations.owned {
        val content = remoteClientContent(id)
        checkOwner()
        copyProfile(content)
        checkOwner()
    }

    suspend fun showRemoteClient(id: String, onProfile: (String) -> Unit) = operations.owned {
        val content = remoteClientContent(id)
        checkOwner()
        onProfile(content)
        checkOwner()
    }

    suspend fun importRemoteClient(id: String): Boolean {
        var stored = false
        operations.owned {
            val exported = remoteClientExport(id)
            val content = exported.uri
            checkOwner()
            val name = state.value.snapshot?.clients?.singleOrNull { it.routerControlText("id") == id }?.routerControlText("name")
                ?: invalidRouterResponse()
            val importText = routerClientProfileForImport(routerPinnedClientImportUri(content), name)
            val marker = exported.marker
            val imported = if (marker != null && importAuthenticatedProfile != null) {
                importAuthenticatedProfile.invoke(
                    RouterAuthenticatedProfileImport(importText, content, marker, pairingIdentity())
                )
            } else {
                importProfile(importText)
            }
            if (!imported) {
                checkOwner()
                publish(state.value.copy(error = RouterWizardError.PROFILE))
                return@owned
            }
            checkOwner()
            stored = true
        }
        return stored
    }

    suspend fun createRemoteClient(name: String) = operations.owned {
        if (!state.value.hasConfirmedDirectIp) unsupportedRouterAction()
        if (state.value.clientCreationNeedsSetup) return@owned
        if (!validRouterClientName(name)) {
            publish(state.value.copy(error = RouterWizardError.UNSUPPORTED))
            return@owned
        }
        val connection = requireConnection()
        val result = provisioner.createRemoteClient(connection.first, connection.second, name)
        checkOwner()
        publish(state.value.copy(snapshot = result.snapshot, clientCreationNeedsSetup = !result.provisioned))
    }

    private suspend fun RouterConnectedOperations.remoteClientContent(id: String): String = remoteClientExport(id).uri

    private suspend fun RouterConnectedOperations.remoteClientExport(id: String): RouterClientExport {
        val connection = requireConnection()
        val client = state.value.snapshot?.clients?.singleOrNull {
            it.routerControlText("id") == id
        } ?: unsupportedRouterAction()
        val provisioned = (client["provisioned"] as? JsonPrimitive)?.takeIf {
            !it.isString
        }?.booleanOrNull ?: invalidRouterResponse()
        val content = provisioner.remoteClientExport(
            connection.first,
            connection.second,
            id,
            provisioned,
            pairingId()
        )
        checkOwner()
        return content
    }

    suspend fun removeRemoteClient(id: String, expectedRevision: Long) = operations.owned {
        val connection = requireConnection()
        val snapshot = state.value.snapshot ?: conflictingRouterState()
        val client = snapshot.clients.singleOrNull { it.routerControlText("id") == id } ?: conflictingRouterState()
        if (snapshot.revision != expectedRevision) conflictingRouterState()
        val provisioned = (client["provisioned"] as? JsonPrimitive)?.takeIf {
            !it.isString
        }?.booleanOrNull ?: invalidRouterResponse()
        val result = provisioner.removeRemoteClient(
            connection.first,
            connection.second,
            id,
            expectedRevision,
            provisioned
        )
        checkOwner()
        publish(state.value.copy(snapshot = result))
    }
}
