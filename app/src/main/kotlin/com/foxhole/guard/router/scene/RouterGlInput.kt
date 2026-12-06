package com.foxhole.guard.router.scene

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.atomic.AtomicBoolean

internal class RouterGlInput(val model: NativeRouterModel, val camera: RouterProjection, val data: NativeRouterData) {
    fun matches(
        other: RouterGlInput
    ): Boolean = model === other.model && camera === other.camera && data.meshState == other.data.meshState
}

@Composable
internal fun RouterMeshSurface(
    input: RouterGlInput,
    modifier: Modifier,
    onReady: (Boolean) -> Unit,
    onFailure: () -> Unit
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var started by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    val ready by rememberUpdatedState(onReady)
    val failed by rememberUpdatedState(onFailure)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (!started) ready(false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (started) {
        AndroidView(
            modifier = modifier,
            factory = { context -> RouterTexture(context, { ready(it) }, { failed() }) },
            update = { it.submit(input) },
        )
    }
}

private class RouterTexture(context: Context, val ready: (Boolean) -> Unit, val failure: () -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private var worker: RouterRenderWorker? = null
    private var input: RouterGlInput? = null
    private var presented = false

    init {
        isOpaque = false
        surfaceTextureListener = this
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun submit(value: RouterGlInput) {
        val old = input
        input = value
        if (old != null && old.matches(value)) return
        worker?.request(value)
    }

    // Re-present the last pose if Android kept the texture but discarded its composed buffer.
    private fun redrawVisibleSurface() {
        postOnAnimation {
            if (isAvailable && isShown && isAttachedToWindow) {
                input?.let { worker?.request(it) }
                postInvalidateOnAnimation()
            }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) redrawVisibleSurface()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) redrawVisibleSurface()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        presented = false
        val renderer = RouterRenderWorker(texture) {
            post { if (surfaceTexture === texture && isAttachedToWindow) failure() }
        }
        worker = renderer
        input?.let(renderer::request)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        input?.let { worker?.request(it) }
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        if (!presented) {
            presented = true
            ready(true)
        }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        worker?.close()
        worker = null
        presented = false
        ready(false)
        return false
    }
}

private class RouterRenderWorker(private val texture: SurfaceTexture, private val failed: () -> Unit) {
    private val thread = HandlerThread("FoxHoleRouterGL").apply { start() }
    private val queue = Handler(thread.looper)
    private val scheduled = AtomicBoolean(false)

    @Volatile private var input: RouterGlInput? = null

    @Volatile private var closing = false
    private var window: RouterEglWindow? = null
    private var mesh: RouterGlMesh? = null
    private var model: NativeRouterModel? = null

    fun request(value: RouterGlInput) {
        input = value
        if (!closing && scheduled.compareAndSet(false, true)) queue.post(::render)
    }

    private fun render() {
        scheduled.set(false)
        val frame = input ?: return
        val size = frame.camera.size
        if (closing || size.width == 0 || size.height == 0) return
        try {
            if (window == null) {
                window = RouterEglWindow()
                window?.start(texture)
            }
            if (model !== frame.model) {
                mesh?.close()
                mesh = RouterGlMesh(frame.model)
                model = frame.model
            }
            mesh?.draw(frame, size.width, size.height)
            window?.swap()
        } catch (ex: RuntimeException) {
            if (!closing) {
                closing = true
                Log.w("FoxHoleRouterGL", "Hardware renderer unavailable", ex)
                failed()
            }
        }
    }

    fun close() {
        closing = true
        queue.post {
            try {
                mesh?.close()
                window?.close()
            } finally {
                texture.release()
                thread.quitSafely()
            }
        }
    }
}
