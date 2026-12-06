package com.foxhole.guard.router.scene

import android.graphics.SurfaceTexture
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.util.Log
import android.opengl.EGL14 as Egl

internal class RouterEglWindow : AutoCloseable {
    private val display = Egl.eglGetDisplay(Egl.EGL_DEFAULT_DISPLAY)
    private var context = Egl.EGL_NO_CONTEXT
    private var surface = Egl.EGL_NO_SURFACE

    fun start(texture: SurfaceTexture) {
        check(display != Egl.EGL_NO_DISPLAY && Egl.eglInitialize(display, IntArray(1), 0, IntArray(1), 0))
        val config = sequenceOf(4, 2, 0).mapNotNull(::chooseConfig).first()
        context = Egl.eglCreateContext(
            display, config, Egl.EGL_NO_CONTEXT, intArrayOf(Egl.EGL_CONTEXT_CLIENT_VERSION, 2, Egl.EGL_NONE), 0
        )
        check(context != Egl.EGL_NO_CONTEXT)
        surface = Egl.eglCreateWindowSurface(display, config, texture, intArrayOf(Egl.EGL_NONE), 0)
        check(surface != Egl.EGL_NO_SURFACE && Egl.eglMakeCurrent(display, surface, surface, context))
        val samples = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_SAMPLES, samples, 0)
        Log.i("FoxHoleRouterGL", "Surface ready, samples=${samples[0]}")
    }

    fun swap() = check(Egl.eglSwapBuffers(display, surface)) { "Router surface lost" }

    private fun chooseConfig(samples: Int): EGLConfig? {
        val attributes = intArrayOf(
            Egl.EGL_RENDERABLE_TYPE, Egl.EGL_OPENGL_ES2_BIT, Egl.EGL_SURFACE_TYPE, Egl.EGL_WINDOW_BIT,
            Egl.EGL_RED_SIZE, 8, Egl.EGL_GREEN_SIZE, 8, Egl.EGL_BLUE_SIZE, 8, Egl.EGL_ALPHA_SIZE, 8,
            Egl.EGL_DEPTH_SIZE, 16, Egl.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, Egl.EGL_SAMPLES, samples,
            Egl.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        return if (Egl.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) configs[0] else null
    }

    override fun close() {
        if (display == Egl.EGL_NO_DISPLAY) return
        Egl.eglMakeCurrent(display, Egl.EGL_NO_SURFACE, Egl.EGL_NO_SURFACE, Egl.EGL_NO_CONTEXT)
        if (surface != Egl.EGL_NO_SURFACE) Egl.eglDestroySurface(display, surface)
        if (context != Egl.EGL_NO_CONTEXT) Egl.eglDestroyContext(display, context)
        Egl.eglReleaseThread()
        Egl.eglTerminate(display)
    }
}
