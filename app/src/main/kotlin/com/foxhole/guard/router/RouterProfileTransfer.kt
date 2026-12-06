package com.foxhole.guard.router

internal data class RouterProfileTransfer(val snapshot: RouterControlSnapshot, val profileId: String)

internal fun RouterProfileSelection.requireTransferProtocol(
    capability: RouterPanelCapabilities,
    importedProtocol: String,
    rejected: Int,
    optionCount: Int,
): String {
    if (rejected != 0 || optionCount > 1) unsupportedRouterAction()
    val protocol = if (importedProtocol == "OUTLINE") "shadowsocks" else importedProtocol.lowercase()
    val supported = capability.coreProtocols + capability.legacyProtocols
    if (protocol != selectedProtocol || protocol !in supported) unsupportedRouterAction()
    return protocol
}
