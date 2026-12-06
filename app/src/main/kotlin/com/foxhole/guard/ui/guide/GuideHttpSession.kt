package com.foxhole.guard.ui.guide

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.FilterInputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal fun isGuidePage(uri: Uri): Boolean = uri.toString().toHttpUrlOrNull()?.isGuideOrigin() == true

private fun HttpUrl.isGuideOrigin(): Boolean =
    isHttps && host == "foxhole-team.github.io" && port == 443 && username.isEmpty() && password.isEmpty() &&
        encodedPath.startsWith("/foxhole-guide/")

private object GuideTransport {
    private var shared: OkHttpClient? = null

    @Synchronized
    fun get(context: Context): OkHttpClient = shared ?: OkHttpClient.Builder()
        .cache(Cache(context.cacheDir.resolve("guide-http-v1"), 48L * 1024 * 1024))
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
        .also { shared = it }
}

private val retention = TimeUnit.DAYS.toMillis(7)
private val offlineLookup = CacheControl.Builder().onlyIfCached().maxStale(7, TimeUnit.DAYS).build()
private val revalidate = CacheControl.Builder().maxAge(0, TimeUnit.SECONDS).build()

internal class GuideHttpSession(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val client by lazy { GuideTransport.get(appContext) }
    private val calls = ConcurrentHashMap.newKeySet<Call>()

    @Volatile private var closed = false

    fun intercept(resource: WebResourceRequest): WebResourceResponse? {
        val scheme = resource.url.scheme
        if (scheme != "http" && scheme != "https") return null
        val url = resource.url.toString().toHttpUrlOrNull()
        if (resource.method != "GET" || url?.isGuideOrigin() != true) return error(403, "Forbidden")
        return try {
            fetch(
                Request.Builder().url(url).apply {
                    for (name in listOf("Accept", "Accept-Language", "Range")) {
                        resource.requestHeaders[name]?.let { header(name, it) }
                    }
                }.build()
            )
        } catch (_: IOException) {
            error(503, "Unavailable")
        }
    }

    private fun fetch(initial: Request): WebResourceResponse {
        var request = initial
        repeat(5) {
            val (call, response) = lookup(request)
            if (!response.isRedirect) {
                if (response.code !in 300..399) return stream(call, response)
                response.close()
                calls.remove(call)
                return error(502, "Invalid response")
            }
            val next = response.header("Location")?.let(request.url::resolve)
            response.close()
            calls.remove(call)
            if (next?.isGuideOrigin() != true) return error(403, "Forbidden")
            request = request.newBuilder().url(next).build()
        }
        return error(502, "Too many redirects")
    }

    private fun lookup(request: Request): Pair<Call, Response> {
        val cached = execute(request.newBuilder().cacheControl(offlineLookup).build())
        val hit = cached.second
        val age = System.currentTimeMillis() - hit.receivedResponseAtMillis
        val upstreamAge = hit.header("Age")?.toLongOrNull()?.coerceAtLeast(0) ?: 0
        if (hit.isSuccessful && age in 0 until retention && upstreamAge < (retention - age) / 1000) return cached
        hit.close()
        calls.remove(cached.first)
        return execute(request.newBuilder().cacheControl(revalidate).build())
    }

    private fun execute(request: Request): Pair<Call, Response> {
        val call = client.newCall(request)
        calls.add(call)
        if (closed) call.cancel()
        try {
            return call to call.execute()
        } catch (failure: IOException) {
            calls.remove(call)
            throw failure
        }
    }

    private fun stream(call: Call, response: Response): WebResourceResponse {
        val type = response.body.contentType()
        val headers = response.headers.toMultimap().mapValues { it.value.joinToString(", ") }.toMutableMap()
        // OkHttp owns the seven-day cache. Chromium must not keep an independent stale copy.
        headers.keys.removeAll { it.equals("Cache-Control", true) || it.equals("Set-Cookie", true) }
        headers["Cache-Control"] = "no-store"
        val input = object : FilterInputStream(response.body.byteStream()) {
            override fun close() {
                try { response.close() } finally { calls.remove(call) }
            }
        }
        return WebResourceResponse(
            type?.let { "${it.type}/${it.subtype}" },
            type?.charset()?.name(),
            response.code,
            response.message.ifBlank { "HTTP ${response.code}" },
            headers,
            input,
        )
    }

    private fun error(status: Int, reason: String) =
        WebResourceResponse("text/plain", "UTF-8", status, reason, mapOf("Cache-Control" to "no-store"), null)

    override fun close() {
        closed = true
        calls.forEach(Call::cancel)
        calls.clear()
    }
}
