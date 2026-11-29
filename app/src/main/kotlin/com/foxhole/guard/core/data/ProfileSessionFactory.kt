package com.foxhole.guard.core.data

import android.util.Log
import com.foxhole.core.model.DiagnosticSanitizer
import com.foxhole.core.model.DnsFilterCategory
import com.foxhole.core.model.FoxCoreDnsRuleSetBootstrap
import com.foxhole.core.model.FoxCoreSessionConfig
import com.foxhole.core.model.PrivacyRouteMode
import com.foxhole.core.model.Profile
import com.foxhole.core.model.ProtocolHint
import com.foxhole.core.model.Settings
import com.foxhole.core.model.StoredProfileSecret
import com.foxhole.core.model.TrafficMode
import com.foxhole.core.model.VpnSession
import com.foxhole.core.model.dnsRuleSetFilteringEnabled
import com.foxhole.core.model.enabledDnsFilterCategories
import com.foxhole.core.model.isUdpTransport
import com.foxhole.core.runtime.DnsFilterRuntimePaths
import com.foxhole.core.runtime.FoxCoreConfigTranslator
import com.foxhole.core.runtime.I2pdEndpoints
import com.foxhole.core.runtime.I2pdManager
import com.foxhole.core.runtime.PrivateDnsMode
import com.foxhole.core.runtime.PrivateDnsState
import com.foxhole.core.runtime.RuntimeConfigAssembler
import com.foxhole.core.runtime.TorRuntimeInstaller
import com.foxhole.core.runtime.appliedTorRouteOrNull
import com.foxhole.core.runtime.i2pRuntimeActive
import com.foxhole.core.runtime.isTorPrivacyRouteActive
import com.foxhole.core.runtime.requireI2pPrivateDnsCompatibility
import com.foxhole.core.runtime.torBridgePolicy
import com.foxhole.core.runtime.withIdentityVersion
import com.foxhole.guard.BuildConfig
import com.foxhole.guard.core.diagnostics.DiagnosticsLogger
import com.foxhole.guard.core.settings.SettingsRepository
import com.foxhole.guard.core.settings.ensureNewAppQuarantineBaseline
import com.foxhole.guard.runtime.DnsFilterAssetInstaller
import com.foxhole.guard.runtime.FoxholeVpnService
import com.foxhole.guard.runtime.dnsCategoryAttempt
import com.foxhole.guard.runtime.forProtocolTestTrafficFreeze
import com.foxhole.guard.runtime.requiredCategorizedDnsRuntimePaths
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.UUID

internal class ProfileSessionFactory(
    private val settingsRepository: SettingsRepository,
    private val routingRepository: RoutingRepository,
    private val runtimeConfigAssembler: RuntimeConfigAssembler,
    private val torRuntimeInstaller: TorRuntimeInstaller,
    private val i2pdManager: I2pdManager,
    private val dnsFilterAssetInstaller: DnsFilterAssetInstaller,
    private val diagnosticsLogger: DiagnosticsLogger,
    private val profileProvider: suspend (Long) -> Profile,
    private val secretProvider: suspend (String) -> StoredProfileSecret?,
    private val resolvedConfigProvider: suspend (Long, String?) -> String,
) {
    private val foxCoreConfigTranslator = FoxCoreConfigTranslator()

    suspend fun getSession(
        profileId: Long,
        protocolOptionIdOverride: String? = null,
        privateDnsMode: PrivateDnsMode? = null,
        privateDnsState: PrivateDnsState? = null,
        deferTorRoute: Boolean = false,
        protocolTestTrafficFreeze: Boolean = false,
        preparedSnapshot: PreparedProfileSessionSnapshot? = null,
        presetOverride: RuntimePresetSnapshot? = null,
        atomicPreview: Boolean = false,
    ): VpnSession {
        preparedSnapshot.requireMatchingRequest(profileId, protocolOptionIdOverride)
        val profile = preparedSnapshot?.profile ?: profileProvider(profileId)
        val secret = preparedSnapshot?.secret ?: secretProvider(profile.secretRef) ?: error("profile secret is missing")
        val selectedOption = secret.selectedStoredProtocolOptionForRuntime(protocolOptionIdOverride)
        val selectedProtocolHint = selectedOption?.protocolHint ?: profile.protocolHint
        val correlationId = newRuntimeCorrelationId()
        val settings = preparedSnapshot?.settings ?: settingsRepository.ensureNewAppQuarantineBaseline()
        val dnsFilterRuntimePaths = settings.prepareVerifiedDnsFilterRuntimePaths()
        val baseRuntimeSettings =
            settings
                .forProtocolTestTrafficFreeze(protocolTestTrafficFreeze)

        val requestedRuntimeSettings =
            if (deferTorRoute && baseRuntimeSettings.privacyRoute.enabled) {
                diagnosticsLogger.record(
                    "runtime",
                    "tor route deferred for vpn-first startup sessionId=$correlationId",
                )
                baseRuntimeSettings.copy(
                    privacyRoute = baseRuntimeSettings.privacyRoute.copy(mode = PrivacyRouteMode.OFF),
                )
            } else {
                baseRuntimeSettings
            }
        val runtimeSettings = requestedRuntimeSettings.withSupportedI2pLane(selectedProtocolHint)
        val activePreset = if (presetOverride != null) presetOverride.preset else routingRepository.currentPresetForRuntime()
        requireI2pPrivateDnsCompatibility(
            i2pActive = runtimeSettings.i2pRuntimeActive(),
            privateDnsMode = privateDnsState?.mode ?: privateDnsMode,
        )
        val knownApplications = runtimeSettings.knownApplicationsForNativeQuarantine()
        val torRuntimePaths =
            if (runtimeSettings.shouldPrepareTorRuntime(selectedProtocolHint)) {
                torRuntimeInstaller
                    .prepare(runtimeSettings.privacyRoute.torBridgePolicy())
                    .withIdentityVersion(runtimeSettings.privacyRoute.identityVersion)
            } else {
                null
            }
        val i2pEndpoint =
            prepareI2pEndpointOrNull(runtimeSettings, atomicPreview, runtimeSettings.traffic.mode == TrafficMode.TUNNEL)
        val assembled =
            dnsCategoryAttempt {
                runtimeConfigAssembler.assemble(
                    baseConfigJson = preparedSnapshot?.resolvedConfig ?: resolvedConfigProvider(profileId, protocolOptionIdOverride),
                    settings = runtimeSettings,
                    activePreset = activePreset,
                    privateDnsMode = privateDnsMode,
                    privateDnsState = privateDnsState,
                    torRuntimePaths = torRuntimePaths,
                    dnsFilterRuntimePaths = dnsFilterRuntimePaths,
                    vpnProtocolHint = selectedProtocolHint,
                    i2pSocksPort = i2pEndpoint?.socksPort,
                    i2pSocksEndpoint = i2pEndpoint?.socksEndpoint(),
                    protocolTestTrafficFreeze = protocolTestTrafficFreeze,
                )
            }.onFailure { error -> reportSessionFailure(error, correlationId) }.getOrThrow()
        diagnosticsLogger.record("runtime", runtimeConfigAssembler.redactedRuntimeShape(assembled))
        val session = VpnSession(
            profileId = profile.id,
            profileName = profile.name,
            protocolHint = selectedProtocolHint,
            protocolOptionId = selectedOption?.id,
            configJson = assembled,
            correlationId = correlationId,
            torActive = runtimeSettings.isTorPrivacyRouteActive(selectedProtocolHint),
            appliedTorRoute = runtimeSettings.appliedTorRouteOrNull(selectedProtocolHint),
            quarantineNewApps = runtimeSettings.expert.newAppQuarantineEnabled,
            knownApplications = knownApplications,
            runtimeConfigFingerprint =
            runtimeConfigAssembler.runtimeFingerprint(
                settings = runtimeSettings,
                activePreset = activePreset,
                privateDnsState = privateDnsState,
                privateDnsMode = privateDnsMode,
                protocolTestTrafficFreeze = protocolTestTrafficFreeze,
            ),
            quarantinePolicyRevision = runtimeSettings.expert.quarantinePolicyRevision,
            i2pEndpointGeneration = i2pEndpoint?.generation,
            coreTuning = runtimeSettings.expert.core,
        )
        return session.copy(
            foxCoreConfig =
            foxCoreConfigTranslator.translate(
                session = session,
                dnsRuleSetBootstrap = dnsFilterRuntimePaths?.foxCoreBootstrap,
            ).let { translated -> requireDnsFilterRuntimePolicy(runtimeSettings, session, translated) },
        )
    }

    suspend fun getTorOnlySession(
        privateDnsMode: PrivateDnsMode? = null,
        privateDnsState: PrivateDnsState? = null,
        settingsOverride: Settings? = null,
        presetOverride: RuntimePresetSnapshot? = null,
        atomicPreview: Boolean = false,
    ): VpnSession {
        val settings = settingsOverride ?: settingsRepository.ensureNewAppQuarantineBaseline()
        require(settings.privacyRoute.permitted && settings.privacyRoute.enabled) { "TOR route is disabled" }
        val correlationId = newRuntimeCorrelationId()
        val dnsFilterRuntimePaths = settings.prepareVerifiedDnsFilterRuntimePaths()
        val runtimeSettings = settings
        requireI2pPrivateDnsCompatibility(
            i2pActive = runtimeSettings.i2pRuntimeActive(),
            privateDnsMode = privateDnsState?.mode ?: privateDnsMode,
        )
        val knownApplications = runtimeSettings.knownApplicationsForNativeQuarantine()
        val activePreset = if (presetOverride != null) presetOverride.preset else routingRepository.currentPresetForRuntime()
        val i2pEndpoint = prepareI2pEndpointOrNull(runtimeSettings, atomicPreview, tunnelCarrier = true)
        val assembled =
            dnsCategoryAttempt {
                val torRuntimePaths =
                    torRuntimeInstaller
                        .prepare(runtimeSettings.privacyRoute.torBridgePolicy())
                        .withIdentityVersion(runtimeSettings.privacyRoute.identityVersion)
                runtimeConfigAssembler.assembleTorOnly(
                    settings = runtimeSettings,
                    activePreset = activePreset,
                    privateDnsMode = privateDnsMode,
                    privateDnsState = privateDnsState,
                    torRuntimePaths = torRuntimePaths,
                    dnsFilterRuntimePaths = dnsFilterRuntimePaths,
                    i2pSocksPort = i2pEndpoint?.socksPort,
                    i2pSocksEndpoint = i2pEndpoint?.socksEndpoint(),
                )
            }.onFailure { error ->

                if (error is CancellationException) {
                    diagnosticsLogger.record("profile", "tor-only session build cancelled sessionId=$correlationId")
                    throw error
                }
                diagnosticsLogger.recordFailure(
                    "profile",
                    "tor-only session build failed sessionId=$correlationId error=${error.javaClass.simpleName}: ${error.message.orEmpty()}",
                )
                val logMessage = "tor-only session build failed sessionId=$correlationId error=${error.javaClass.simpleName}"
                if (BuildConfig.DEBUG) {
                    Log.e(LOG_TAG, "$logMessage\n${sanitizedDiagnosticStackTrace(error)}")
                } else {
                    Log.e(LOG_TAG, DiagnosticSanitizer.sanitizeForExport(logMessage))
                }
            }.getOrThrow()
        diagnosticsLogger.record("runtime", runtimeConfigAssembler.redactedRuntimeShape(assembled))
        val session = VpnSession(
            profileId = FoxholeVpnService.TOR_ONLY_PROFILE_ID,
            profileName = "TOR",
            protocolHint = ProtocolHint.TOR,
            configJson = assembled,
            correlationId = correlationId,
            torActive = true,
            appliedTorRoute = runtimeSettings.appliedTorRouteOrNull(ProtocolHint.TOR),
            quarantineNewApps = runtimeSettings.expert.newAppQuarantineEnabled,
            knownApplications = knownApplications,
            runtimeConfigFingerprint =
            runtimeConfigAssembler.runtimeFingerprint(
                settings = runtimeSettings,
                activePreset = activePreset,
                privateDnsState = privateDnsState,
                privateDnsMode = privateDnsMode,
            ),
            quarantinePolicyRevision = runtimeSettings.expert.quarantinePolicyRevision,
            i2pEndpointGeneration = i2pEndpoint?.generation,
            coreTuning = runtimeSettings.expert.core,
        )
        return session.copy(
            foxCoreConfig =
            foxCoreConfigTranslator.translate(
                session = session,
                dnsRuleSetBootstrap = dnsFilterRuntimePaths?.foxCoreBootstrap,
            ).let { translated -> requireDnsFilterRuntimePolicy(runtimeSettings, session, translated) },
        )
    }

    private suspend fun prepareI2pEndpointOrNull(
        settings: Settings,
        atomicPreview: Boolean,
        tunnelCarrier: Boolean,
    ): I2pdEndpoints? {
        if (!settings.i2pRuntimeActive()) {
            // A rejected preview must leave the current tunnel and its endpoint intact.
            if (!atomicPreview) i2pdManager.stop()
            return null
        }
        if (!tunnelCarrier && (!settings.i2p.allowOutsideTunnel || settings.expert.firewallEnabled)) return null
        return dnsCategoryAttempt {
            if (tunnelCarrier) {
                i2pdManager.prepareTunnelEndpoint(
                    settings.i2p
                )
            } else {
                i2pdManager.ensureStarted(settings.i2p)
            }
        }
            .onFailure { error ->
                if (error is CancellationException) throw error
                diagnosticsLogger.recordFailure("i2pd", "i2pd start failed")
            }.getOrThrow()
    }

    private suspend fun Settings.withSupportedI2pLane(protocolHint: ProtocolHint): Settings {
        if (!i2pRuntimeActive() || protocolHint != ProtocolHint.WIREGUARD) {
            return this
        }

        i2pdManager.stop()
        diagnosticsLogger.record(
            "i2pd",
            "I2P lane unavailable for packet-tunnel profile; VPN continues fail-closed",
        )
        return copy(i2p = i2p.copy(engaged = false))
    }

    private fun reportSessionFailure(error: Throwable, correlationId: String) {
        if (error is CancellationException) {
            diagnosticsLogger.record("profile", "session build cancelled sessionId=$correlationId")
            throw error
        }
        diagnosticsLogger.recordFailure(
            "profile",
            "session build failed sessionId=$correlationId error=${error.javaClass.simpleName}: ${error.message.orEmpty()}",
        )
        val logMessage = "session build failed sessionId=$correlationId error=${error.javaClass.simpleName}"
        if (BuildConfig.DEBUG) {
            Log.e(LOG_TAG, "$logMessage\n${sanitizedDiagnosticStackTrace(error)}")
        } else {
            Log.e(LOG_TAG, DiagnosticSanitizer.sanitizeForExport(logMessage))
        }
    }

    private fun Settings.shouldPrepareTorRuntime(selectedProtocolHint: ProtocolHint): Boolean =
        privacyRoute.permitted &&
            privacyRoute.enabled &&
            traffic.mode == TrafficMode.TUNNEL &&
            (privacyRoute.bypassVpnTunnel || !selectedProtocolHint.isUdpTransport())

    private fun Settings.knownApplicationsForNativeQuarantine() =
        if (expert.newAppQuarantineEnabled) expert.quarantineKnownApplications else emptyList()

    private suspend fun Settings.prepareVerifiedDnsFilterRuntimePaths(): DnsFilterRuntimePaths? {
        if (!dns.dnsRuleSetFilteringEnabled()) return null
        return requiredCategorizedDnsRuntimePaths(dns, dnsFilterAssetInstaller.prepareCategorized(dns))
    }

    private fun newRuntimeCorrelationId(): String =
        "s-" + UUID.randomUUID().toString().replace("-", "").take(12)

    private companion object {
        private const val LOG_TAG = "FoxholeProfileSession"
    }
}

internal fun sanitizedDiagnosticStackTrace(error: Throwable): String =
    buildString {
        append(error.javaClass.name)
        error.message?.takeIf(String::isNotBlank)?.let { message ->
            append(": ")
            append(DiagnosticSanitizer.sanitizeForExport(message))
        }
        error.stackTrace.take(MAX_DIAGNOSTIC_STACK_FRAMES).forEach { frame ->
            append("\n\tat ")
            append(frame.className)
            append('.')
            append(frame.methodName)
            append('(')
            append(frame.fileName ?: "Unknown Source")
            frame.lineNumber.takeIf { line -> line >= 0 }?.let { line ->
                append(':')
                append(line)
            }
            append(')')
        }
        error.cause?.takeIf { cause -> cause !== error }?.let { cause ->
            append("\nCaused by: ")
            append(cause.javaClass.name)
            cause.message?.takeIf(String::isNotBlank)?.let { message ->
                append(": ")
                append(DiagnosticSanitizer.sanitizeForExport(message))
            }
        }
    }

private const val MAX_DIAGNOSTIC_STACK_FRAMES = 64

private fun PreparedProfileSessionSnapshot?.requireMatchingRequest(profileId: Long, optionId: String?) {
    if (this != null) {
        require(profile.id == profileId && protocolOptionId == optionId) {
            "prepared profile session does not match the request"
        }
    }
}

internal class DnsFilterPolicyUnavailableException(val protocol: ProtocolHint) :
    IllegalStateException("dns_filter_profile_policy_unavailable")

internal fun requireDnsFilterRuntimePolicy(settings: Settings, session: VpnSession, config: FoxCoreSessionConfig): FoxCoreSessionConfig {
    if (!settings.dns.dnsRuleSetFilteringEnabled()) return config
    val bootstrap = config.dnsRuleSetBootstrap ?: throw DnsFilterPolicyUnavailableException(session.protocolHint)
    val requested = settings.dns.enabledDnsFilterCategories()
    if (!dnsPolicyRequiresSelectedCategories(config.engineConfigJson, bootstrap, requested) ||
        !dnsPolicyRequiresSelectedCategories(config.policyConfigJson, bootstrap, requested)
    ) {
        throw DnsFilterPolicyUnavailableException(session.protocolHint)
    }
    return config
}

private fun dnsPolicyRequiresSelectedCategories(document: String, bootstrap: FoxCoreDnsRuleSetBootstrap, requested: Set<DnsFilterCategory>): Boolean {
    val root = Json.parseToJsonElement(document) as? JsonObject ?: return false
    val dns = root["dns"] as? JsonObject ?: return false
    val rules = dns["rule_sets"] as? JsonArray ?: return false
    val expected = requested.map { it.name.lowercase(java.util.Locale.US) }.toSet()
    return rules.any { entry ->
        val rule = entry as? JsonObject ?: return@any false
        val name = (rule["name"] as? JsonPrimitive)?.contentOrNull
        val required = (rule["required"] as? JsonPrimitive)?.booleanOrNull == true
        val categories = rule["enabled_categories"] as? JsonArray ?: return@any false
        val selected = categories.map { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        name == bootstrap.name && required && selected == expected
    }
}
