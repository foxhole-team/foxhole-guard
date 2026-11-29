package com.foxhole.guard.router

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal data class RouterPlatform(val openWrtSeries: String, val target: String, val architecture: String)
internal data class RouterSystemInspection(
    val openWrtVersion: String,
    val platform: RouterPlatform,
    val resources: RouterResourceFacts,
    val kernelVersion: String? = null,
    val compactBackupBytes: Long? = null,
    val installedPackages: RouterInstalledPackageSnapshot? = null,
    val boardName: String? = null,
) {
    fun sameSystem(other: RouterSystemInspection): Boolean =
        openWrtVersion == other.openWrtVersion && platform == other.platform &&
            kernelVersion == other.kernelVersion && boardName == other.boardName
}

internal class RouterInspectionFailure : IOException("router_inspection_failed")

private fun invalidInspection(): Nothing = throw RouterInspectionFailure()

internal fun inspectRouterSystem(client: RouterSshClient, supportedPlatforms: Set<RouterPlatform>): RouterSystemInspection {
    val board = client.read(RouterReadCommand.BOARD)
    val architecture = client.read(RouterReadCommand.ARCHITECTURE)
    val flash = client.read(RouterReadCommand.FLASH)
    val memory = client.read(RouterReadCommand.MEMORY)
    val pending = client.read(RouterReadCommand.CONFIGURATION)
    if (routerText(pending).isNotBlank()) invalidInspection()
    val system = parseRouterSystem(board, architecture, flash, memory, supportedPlatforms)
    val kernel = parseRouterKernelVersion(client.read(RouterReadCommand.KERNEL_PACKAGE))
    return system.copy(kernelVersion = kernel)
}

internal fun parseRouterKernelVersion(bytes: ByteArray): String {
    if (bytes.size !in 1..1024) invalidInspection()
    return try {
        val records = Json.parseToJsonElement(routerText(bytes)) as? kotlinx.serialization.json.JsonArray
            ?: invalidInspection()
        val record = records.singleOrNull() as? JsonObject ?: invalidInspection()
        if (record.keys != setOf("name", "version") || record.string("name") != "kernel") invalidInspection()
        record.string("version").also { version ->
            if (!version.matches(Regex("[0-9][A-Za-z0-9.+_~-]{0,159}"))) invalidInspection()
        }
    } catch (_: IllegalArgumentException) {
        invalidInspection()
    }
}

internal fun parseRouterSystem(
    board: ByteArray,
    architecture: ByteArray,
    flash: ByteArray,
    memory: ByteArray,
    supportedPlatforms: Set<RouterPlatform>,
): RouterSystemInspection = try {
    if (board.size > 16384) invalidInspection()
    val boardText = routerText(board)
    requireBoardNesting(boardText)
    val root = Json.parseToJsonElement(boardText) as? JsonObject ?: invalidInspection()
    val release = root["release"] as? JsonObject ?: invalidInspection()
    if (release.string("distribution") != "OpenWrt") invalidInspection()
    val version = release.string("version")
    val match = Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)").matchEntire(version)
        ?: invalidInspection()
    val series = match.groupValues[1] + "." + match.groupValues[2]
    val target = release.string("target")
    val architectures = routerArchitectures(routerText(architecture))
    val platform = supportedPlatforms.singleOrNull {
        it.openWrtSeries == series && it.target == target && it.architecture in architectures && routerInstallTarget(it.architecture) == target
    } ?: invalidInspection()
    RouterSystemInspection(
        version,
        platform,
        RouterResourceFacts(
            routerAvailableFlash(routerText(flash)),
            routerAvailableMemory(routerText(memory)),
        ),
        boardName = (root["board_name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    )
} catch (_: IllegalArgumentException) {
    invalidInspection()
}

private fun JsonObject.string(name: String): String = (this[name] as? JsonPrimitive)
    ?.takeIf { it.isString }?.contentOrNull ?: invalidInspection()

private fun routerArchitectures(text: String): Set<String> {
    val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
    if (lines.size == 1 && lines[0].trim().matches(Regex("[a-z0-9][a-z0-9_-]{0,63}"))) return setOf(lines[0].trim())
    val entries = lines.map { line ->
        val fields = line.trim().split(Regex("\\s+"))
        if (fields.size != 3 || fields[0] != "arch" || !fields[1].matches(Regex("[a-z0-9][a-z0-9_-]{0,63}"))) invalidInspection()
        fields[1] to (fields[2].toLongOrNull()?.takeIf { it > 0 } ?: invalidInspection())
    }
    val maximum = entries.maxOfOrNull { it.second } ?: invalidInspection()
    return entries.filter { it.second == maximum }.map { it.first }.toSet()
}

private fun routerAvailableFlash(text: String): Long {
    val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
    if (lines.size != 2) invalidInspection()
    val fields = lines[1].trim().split(Regex("\\s+"))
    if (fields.size != 6 || fields[5] !in setOf("/", "/overlay") || !fields[4].matches(Regex("[0-9]+%"))) invalidInspection()
    val total = fields[1].toLongOrNull()?.takeIf { it >= 0 } ?: invalidInspection()
    val used = fields[2].toLongOrNull()?.takeIf { it >= 0 } ?: invalidInspection()
    val available = fields[3].toLongOrNull()?.takeIf { it >= 0 && it <= total } ?: invalidInspection()
    if (used > total) invalidInspection()
    return routerKiBytes(available)
}

private fun routerAvailableMemory(text: String): Long {
    val entries = text.lineSequence().filter { it.startsWith("MemAvailable:") }.toList()
    if (entries.size != 1) invalidInspection()
    val match = Regex("MemAvailable:[ \\t]+([0-9]+)[ \\t]+kB[ \\t]*").matchEntire(entries.single())
        ?: invalidInspection()
    return routerKiBytes(match.groupValues[1].toLongOrNull() ?: invalidInspection())
}

private fun routerKiBytes(value: Long): Long {
    if (value < 0 || value > Long.MAX_VALUE / 1024) invalidInspection()
    return value * 1024
}

private fun requireBoardNesting(text: String) {
    var depth = 0
    var quoted = false
    var escaped = false
    for (character in text) {
        when {
            escaped -> escaped = false
            quoted && character == '\\' -> escaped = true
            character == '"' -> quoted = !quoted
            !quoted -> depth += boardNestingChange(character)
        }
        if (depth !in 0..16) invalidInspection()
    }
    if (depth != 0 || quoted) invalidInspection()
}

private fun boardNestingChange(character: Char): Int = when (character) {
    '{', '[' -> 1
    '}', ']' -> -1
    else -> 0
}

private fun routerText(value: ByteArray): String {
    if (value.size > 262144) invalidInspection()
    return try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(value)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) { invalidInspection() }
}

/** Only a bounded byte count is returned by the read-only SSH probe, never backup paths or contents. */
internal fun parseRouterCompactBackupBytes(bytes: ByteArray): Long {
    if (bytes.size !in 1..32) invalidInspection()
    val text = routerText(bytes).trim()
    if (!text.matches(Regex("0|[1-9][0-9]{0,9}"))) invalidInspection()
    return text.toLongOrNull()?.takeIf { it in 0L..536870912L } ?: invalidInspection()
}

internal fun inspectReadonlyRouterSystem(client: RouterSshClient): RouterReadonlyInspection = try {
    val board = client.read(RouterReadCommand.BOARD)
    if (board.size !in 1..16384) invalidInspection()
    val boardText = routerText(board)
    requireBoardNesting(boardText)
    val root = Json.parseToJsonElement(boardText) as? JsonObject ?: invalidInspection()
    val release = root["release"] as? JsonObject ?: invalidInspection()
    if (release.string("distribution") != "OpenWrt") invalidInspection()
    val version = release.string("version")
    if (version.length !in 1..32 || !version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+"))) invalidInspection()
    val architecture = routerArchitectures(routerText(client.read(RouterReadCommand.ARCHITECTURE))).singleOrNull()
        ?: invalidInspection()
    RouterReadonlyInspection(version, architecture)
} catch (_: IllegalArgumentException) {
    invalidInspection()
}
