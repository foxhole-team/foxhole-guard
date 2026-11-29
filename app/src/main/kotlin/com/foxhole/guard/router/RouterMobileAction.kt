package com.foxhole.guard.router

internal enum class RouterMobileAction(val action: String, vararg fields: String) {
    UPDATES_STATUS("updates.status"),
    UPDATES_CHECK("updates.check", "expectedRevision"),
    UPDATES_PLAN("updates.plan", "expectedRevision"),
    UPDATES_APPLY("updates.apply", "planId", "planSha256", "expectedRevision", "confirmed"),
    UPDATES_JOB("updates.job", "jobId"),
    UPDATES_SETTINGS("updates.settings", "expectedRevision", "autoUpdateEnabled"),
    ENGINES_STATUS("engines.status"),
    ENGINES_PLAN("engines.plan", "operation", "engineIds", "storage", "expectedRevision", "catalogSha256"),
    ENGINES_APPLY("engines.apply", "planId", "planSha256", "expectedRevision", "confirmed"),
    ENGINES_JOB("engines.job", "jobId"),
    PROFILE_TEST("server.test", "config", "engine"),
    PROFILE_SAVE("server.save", "revision", "config", "id", "name", "engine", "subscription"),
    PROFILE_GET("server.get", "id"),
    PROFILE_START("server.start", "revision", "id"),
    PROFILE_STOP("server.stop", "revision"),
    PROFILE_DELETE("server.delete", "revision", "id"),
    SETTINGS("settings", "revision", "settings", "countries", "devices", "sites"),
    PHONE_PROVISION("phone.provision", "name", "address", "createRemote", "registerPhone"),
    PHONE_STATUS("phone.status", "address"),
    PHONE_CAPABILITIES("phone.capabilities"),
    PHONE_HANDOFF("phone.handoff", "address", "claimId", "mode", "leaseMs", "upstreamTargets", "expectedServerId", "expectedGeneration", "requestUptimeMs"),
    PHONE_RESOLVE("phone.resolve", "address", "host"),
    CLIENT_GET("client.get", "id"),
    CLIENT_DELETE("client.delete", "revision", "id"),
    CLIENT_CREATE("client.save", "revision", "name", "deviceType"),
    VPN_SERVER_PLAN("vpnServer.plan"),
    VPN_SERVER_SET("vpnServer.set", "revision", "enabled", "confirmed", "planSha256", "removeComponent"),
    VPN_SERVER_JOB("vpnServer.job", "jobId"),
    DEVICE_LIST("device.list"),
    CLIENT_STATUS("client.status"),
    PACKAGE_REMOVE("package.remove", "revision", "pairingId");

    private val allowedFields = setOf("token") + fields

    fun acceptsFields(keys: Set<String>): Boolean = allowedFields.containsAll(keys)
}
