package com.foxhole.guard.core.data

import com.foxhole.core.importer.ProfileImportParser
import com.foxhole.core.model.Profile
import com.foxhole.core.model.ProfileSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun repairResolvedConfigIfNeeded(
    parser: ProfileImportParser,
    loaded: LoadedResolvedConfig,
): RepairedResolvedConfig {
    val repaired =
        parser.normalizeLegacyRawResolvedConfig(
            raw = loaded.resolvedConfig,
            settings = loaded.settings,
            allowInsecureTls =
            allowsInsecureTlsForStoredProfileRuntime(
                allowInsecureTlsGlobally = loaded.settings.expert.allowInsecureTls,
                secret = loaded.secret,
            ),
        )
    val runtimeConfig = repaired ?: loaded.resolvedConfig
    require(runtimeConfig.trimStart().startsWith("{")) { "stored profile config is not valid JSON" }
    return RepairedResolvedConfig(
        runtimeConfig = runtimeConfig,
        legacyRawConfigRepaired = repaired != null,
    )
}

internal fun missingResolvedConfig(profile: Profile): Nothing {
    val suffix =
        if (profile.sourceType == ProfileSourceType.SUBSCRIPTION_URL) {
            "; refresh the subscription before loading runtime config"
        } else {
            ""
        }
    error("profile has no resolved config$suffix")
}

internal suspend fun ProfileRepository.resolveLoadedConfig(loaded: LoadedResolvedConfig): String {
    val repaired = repairResolvedConfigIfNeeded(parser = parser, loaded = loaded)
    val effectiveAllowInsecureTls =
        allowsInsecureTlsForStoredProfileRuntime(
            allowInsecureTlsGlobally = loaded.settings.expert.allowInsecureTls,
            secret = loaded.secret,
        )
    val sanitized =
        withContext(Dispatchers.IO) {
            parser.sanitizeResolvedConfig(
                raw = repaired.runtimeConfig,
                allowPrivateOutboundHosts = loaded.settings.expert.allowPrivateOutboundHosts,
                allowInsecureTls = effectiveAllowInsecureTls,
            )
        }
    if (repaired.legacyRawConfigRepaired || sanitized != loaded.resolvedConfig) {
        diagnosticsLogger.record(
            "profile",
            if (repaired.legacyRawConfigRepaired) {
                "legacy raw resolved config normalized for runtime"
            } else {
                "resolved config sanitized for runtime"
            },
        )
    }
    return sanitized
}

internal suspend fun ProfileRepository.loadResolvedConfig(
    profileId: Long,
    protocolOptionIdOverride: String?,
): LoadedResolvedConfig {
    val profile = requireProfile(profileId)
    val secret = secretStore.read(profile.secretRef) ?: error("profile secret is missing")
    val settings = settingsRepository.current()
    val selectedOption = secret.selectedStoredProtocolOptionForRuntime(protocolOptionIdOverride)
    val resolvedConfig =
        selectedOption?.normalizedConfigJson
            ?: secret.resolvedConfigJson
            ?: missingResolvedConfig(profile)
    return LoadedResolvedConfig(
        secret = secret,
        settings = settings,
        selectedOption = selectedOption,
        resolvedConfig = resolvedConfig,
    )
}
