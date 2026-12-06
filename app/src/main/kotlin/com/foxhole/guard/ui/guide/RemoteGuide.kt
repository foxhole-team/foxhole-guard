package com.foxhole.guard.ui.guide

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private fun ConnectivityManager.hasInternet(): Boolean {
    val capabilities = getNetworkCapabilities(activeNetwork) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

@Composable
private fun guideOnline(): Boolean {
    val cm = LocalContext.current.applicationContext.getSystemService(ConnectivityManager::class.java)
    val state = remember(cm) {
        callbackFlow {
            val observer = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { trySend(cm.hasInternet()) }
                override fun onLost(network: Network) { trySend(cm.hasInternet()) }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    trySend(
                        cm.hasInternet()
                    )
                }
            }
            cm.registerDefaultNetworkCallback(observer)
            trySend(cm.hasInternet())
            awaitClose { cm.unregisterNetworkCallback(observer) }
        }.distinctUntilChanged()
    }
    return state.collectAsStateWithLifecycle(initialValue = remember(cm) { cm.hasInternet() }).value
}

@Composable
internal fun RemoteGuide(page: Uri, background: Color, modifier: Modifier, onPage: (Uri) -> Unit) {
    val online = guideOnline()
    if (!online) {
        var settled by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(300)
            settled = true
        }
        GuidePreloader(offline = settled, modifier = modifier)
        return
    }
    var generation by remember(page) { mutableIntStateOf(0) }
    key(page, generation) {
        val context = LocalContext.current.applicationContext
        var ready by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val addressChanged by rememberUpdatedState(onPage)
        val http = remember(context) { GuideHttpSession(context) }
        DisposableEffect(http) { onDispose { http.close() } }
        Box(modifier) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    makeGuideWebView(ctx, background, http, onLoaded = { target ->
                        addressChanged(target)
                        ready = true
                    }, onFailed = { failed = true }).also { it.loadUrl(page.toString()) }
                },
                onRelease = {
                    it.stopLoading()
                    it.destroy()
                },
            )
            if (!ready || failed) {
                val retry = if (failed) Modifier.clickable { generation++ } else Modifier
                GuidePreloader(offline = false, modifier = Modifier.fillMaxSize().then(retry), loadError = failed)
            }
        }
    }
}

private fun makeGuideWebView(
    context: Context,
    background: Color,
    session: GuideHttpSession,
    onLoaded: (Uri) -> Unit,
    onFailed: () -> Unit,
): WebView = WebView(context).apply {
    setBackgroundColor(background.toArgb())
    settings.userAgentString += " FoxHoleGuideWebView/1"
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = session.intercept(request)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            !isGuidePage(request.url) && !(!request.isForMainFrame && request.url.toString() == "about:srcdoc")

        override fun onPageFinished(view: WebView, address: String) {
            val target = Uri.parse(address)
            if (isGuidePage(target)) {
                view.postVisualStateCallback(
                    0L,
                    object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) { onLoaded(target) }
                    }
                )
            }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= 400) onFailed()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) onFailed()
        }
    }
}
