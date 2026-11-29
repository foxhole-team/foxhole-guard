package com.foxhole.guard.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl

internal object RouterPackageReleaseNotes {
    private const val Repository = "foxhole-team/foxhole-openwrt-client"
    private val packageVersion = Regex("""([0-9]{1,9}\.[0-9]{1,9}\.[0-9]{1,9})(?:-r[1-9][0-9]{0,8})?""")
    val apiPath = Regex("""/repos/$Repository/releases/tags/v[0-9]{1,9}\.[0-9]{1,9}\.[0-9]{1,9}""")

    suspend fun read(version: String): String? = withContext(Dispatchers.IO) {
        val core = packageVersion.matchEntire(version)?.groupValues?.get(1) ?: return@withContext null
        val tag = "v$core"
        try {
            val url = "https://api.github.com/repos/$Repository/releases/tags/$tag".toHttpUrl()
            parse(RouterDeviceReleaseHttp().read(url, 1_048_576), tag)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    internal fun parse(bytes: ByteArray, tag: String): String? {
        requireBoundedRouterJson(bytes, maxNodes = 100_000)
        val release = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as? JsonObject ?: return null
        if (release.engineBoolean("draft") || release.engineText("tag_name") != tag ||
            release.engineText("html_url", 512) != "https://github.com/$Repository/releases/tag/$tag"
        ) {
            return null
        }
        val body = (release["body"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val text = body.replace("\r\n", "\n").filter {
            it == '\n' || it == '\t' || !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt()
        }.trim()
        return text.takeIf { it.isNotEmpty() }
    }
}
