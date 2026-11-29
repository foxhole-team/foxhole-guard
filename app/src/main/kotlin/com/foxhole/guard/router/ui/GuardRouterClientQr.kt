package com.foxhole.guard.router.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxhole.guard.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** QR is generated locally from an explicitly requested authenticated export; never fetched. */
@Composable
internal fun GuardRouterClientQr(profile: String?, name: String, loading: Boolean) {
    // The minimum starts at entry and runs alongside both fetching and local encoding.
    val elapsed by produceState(false) {
        delay(1_000L)
        value = true
    }
    val rendered = key(profile) { if (profile == null) null else rememberClientQr(profile) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            when {
                !elapsed || rendered == ClientQrState.Loading || (profile == null && loading) -> RouterDataProgress()
                rendered is ClientQrState.Ready -> Image(
                    rendered.bitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.guard_router_router_control_qr_description, name),
                    modifier = Modifier.fillMaxSize()
                )
                else -> Text(stringResource(R.string.guard_router_router_control_qr_unavailable))
            }
        }
    }
}

private sealed interface ClientQrState {
    data object Loading : ClientQrState
    data object Unavailable : ClientQrState
    data class Ready(val bitmap: Bitmap) : ClientQrState
}

@Composable
private fun rememberClientQr(profile: String): ClientQrState {
    val state by produceState<ClientQrState>(ClientQrState.Loading, profile) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                require(profile.toByteArray(Charsets.UTF_8).size in 1..8192)
                val code = QRCodeWriter().encode(
                    profile,
                    BarcodeFormat.QR_CODE,
                    600,
                    600,
                    mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 2),
                )
                val pixels = IntArray(code.width * code.height) { position ->
                    if (code[position % code.width, position / code.width]) {
                        android.graphics.Color.BLACK
                    } else {
                        android.graphics.Color.WHITE
                    }
                }
                Bitmap.createBitmap(pixels, code.width, code.height, Bitmap.Config.ARGB_8888)
            }.fold(onSuccess = { ClientQrState.Ready(it) }, onFailure = { ClientQrState.Unavailable })
        }
    }
    return state
}
