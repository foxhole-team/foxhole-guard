package com.foxhole.guard.router

import kotlinx.serialization.json.JsonObject

// Schema 1 describes an isolated RAM preparation. Its signed budget cannot authorize a host APK install.
internal fun routerRamPreparationStatus(
    plan: JsonObject,
    platform: RouterCompactPlatform,
    system: RouterSystemInspection,
    selection: RouterInstallProtocolSelection,
): RouterWizardError {
    val board = RouterSupportedBoard.WR3000
    require(platform.freshInstallBoard == board && board.matches(system))
    if (selection.protocols != setOf(RouterInstallProtocol.HYSTERIA2) || selection.includeServer) {
        return RouterWizardError.UNSUPPORTED
    }
    verifyIsolatedRamPlatform(plan, board, system, platform)
    require(
        plan.compactHash("packageCatalogSha256") == selection.catalogSha256 &&
            plan.compactHash("packageUniverseSha256") == platform.packageUniverse.sha256 &&
            plan.compactHash("basePackageSha256") == platform.basePackage.sha256 &&
            plan.compactStrings("protocols", 1..1) == listOf("hysteria2")
    )
    require(
        !plan.compactBoolean("hostApkWorldMutation") && plan.compactLong("hostPackageFlashBytes") == 0L &&
            !plan.compactBoolean("activationQualified") && !plan.compactBoolean("coldBootRecovery")
    )
    val required = plan.compactLong("requiredMemAvailableBytes", 1L..2147483648L)
    plan.compactLong("requiredTmpfsAvailableBytes", 1L..required)
    return if (system.resources.availableRamBytes < required) RouterWizardError.STORAGE else RouterWizardError.UNAVAILABLE
}

private fun verifyIsolatedRamPlatform(
    plan: JsonObject,
    board: RouterSupportedBoard,
    system: RouterSystemInspection,
    platform: RouterCompactPlatform,
) {
    require(
        plan.compactLong("schema") == 1L && plan.compactText("kind") == "ram-root-install-plan-v1" &&
            plan.compactText("deployment") == "isolated-apk-root" && plan.compactText("boardName") == board.boardName &&
            plan.compactText("firmware") == board.firmware && plan.compactText("storageMode") == "ram" &&
            plan.compactText("target") == system.platform.target && plan.compactText("architecture") == platform.architecture
    )
}
