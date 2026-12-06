package com.foxhole.guard.router.scene

import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.opengl.GLES20 as GL

internal class RouterGlMesh(model: NativeRouterModel) {
    private data class Batch(val group: String, val material: String, val first: Int, val count: Int)

    private val batches = mutableListOf<Batch>()
    private val buffer = IntArray(1)
    private val program = linkProgram()
    private val view = GL.glGetUniformLocation(program, "uView")
    private val frame = GL.glGetUniformLocation(program, "uFrame")
    private val extension = GL.glGetUniformLocation(program, "uExtension")
    private val tint = GL.glGetUniformLocation(program, "uColor")
    private val focus = GL.glGetUniformLocation(program, "uFocus")
    private var lastPalette: Any? = null
    private var colors = IntArray(0)

    init {
        val vertexCount = model.meshes.sumOf { it.indices.size }
        val vertices = ByteBuffer.allocateDirect(vertexCount * STRIDE).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for ((key, meshes) in model.meshes.groupBy { it.group to it.material }) {
            val start = vertices.position() / 6
            for (mesh in meshes) {
                for (index in mesh.indices) {
                    vertices.put(mesh.xyz, index * 3, 3)
                    vertices.put(mesh.normal, index * 3, 3)
                }
            }
            batches += Batch(key.first, key.second, start, vertices.position() / 6 - start)
        }
        vertices.flip()
        GL.glGenBuffers(1, buffer, 0)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, buffer[0])
        GL.glBufferData(GL.GL_ARRAY_BUFFER, vertexCount * STRIDE, vertices, GL.GL_STATIC_DRAW)
        GL.glUseProgram(program)
        GL.glEnableVertexAttribArray(0)
        GL.glEnableVertexAttribArray(1)
        GL.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, STRIDE, 0)
        GL.glVertexAttribPointer(1, 3, GL.GL_FLOAT, false, STRIDE, 12)
        GL.glEnable(GL.GL_DEPTH_TEST)
        GL.glDepthFunc(GL.GL_LEQUAL)
        GL.glClearColor(0f, 0f, 0f, 0f)
        check(GL.glGetError() == GL.GL_NO_ERROR) { "Router vertex upload failed" }
    }

    fun draw(input: RouterGlInput, width: Int, height: Int) {
        val c = input.camera
        val data = input.data
        if (lastPalette != data.meshState) {
            val palette = RouterSurfaceColors(data)
            colors = IntArray(batches.size) { palette.color(batches[it].material) }
            lastPalette = data.meshState
        }
        GL.glViewport(0, 0, width, height)
        GL.glClear(GL.GL_COLOR_BUFFER_BIT or GL.GL_DEPTH_BUFFER_BIT)
        GL.glUniform4f(view, c.cy, c.sy, c.ct, c.st)
        GL.glUniform4f(
            frame,
            2f * c.scale / c.size.width,
            2f * c.scale / c.size.height,
            2f * c.originX / c.size.width - 1f,
            1f - 2f * c.originY / c.size.height
        )
        GL.glUniform1f(focus, c.focusY)
        for ((index, batch) in batches.withIndex()) {
            if (!routerGroupVisible(batch.group, c, data)) continue
            val color = colors[index]
            GL.glUniform3f(tint, (color shr 16 and 255) / 255f, (color shr 8 and 255) / 255f, (color and 255) / 255f)
            val section = c.section(batch.group)
            GL.glUniform2f(extension, section.scale, section.offset)
            GL.glDrawArrays(GL.GL_TRIANGLES, batch.first, batch.count)
        }
    }

    fun close() {
        GL.glDeleteBuffers(1, buffer, 0)
        GL.glDeleteProgram(program)
    }

    private fun linkProgram(): Int {
        val result = GL.glCreateProgram()
        for ((kind, source) in listOf(GL.GL_VERTEX_SHADER to VERTEX, GL.GL_FRAGMENT_SHADER to FRAGMENT)) {
            val shader = GL.glCreateShader(kind)
            GL.glShaderSource(shader, source)
            GL.glCompileShader(shader)
            val ok = IntArray(1)
            GL.glGetShaderiv(shader, GL.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] == GL.GL_TRUE) { GL.glGetShaderInfoLog(shader) }
            GL.glAttachShader(result, shader)
            GL.glDeleteShader(shader)
        }
        GL.glBindAttribLocation(result, 0, "aPosition")
        GL.glBindAttribLocation(result, 1, "aNormal")
        GL.glLinkProgram(result)
        val linked = IntArray(1)
        GL.glGetProgramiv(result, GL.GL_LINK_STATUS, linked, 0)
        check(linked[0] == GL.GL_TRUE) { GL.glGetProgramInfoLog(result) }
        return result
    }

    private companion object {
        const val STRIDE = 24
        const val VERTEX = """
            uniform vec4 uView, uFrame;
            uniform vec2 uExtension;
            uniform float uFocus;
            attribute vec3 aPosition, aNormal;
            varying mediump float light;
            void main() {
                vec3 p = aPosition;
                p.y = p.y * uExtension.x + uExtension.y - uFocus;
                float z = -uView.y * p.x + uView.x * p.z;
                float depth = uView.w * p.y + uView.z * z;
                float w = 1.0 - 0.023 * depth;
                vec2 xy = vec2(uView.x * p.x + uView.y * p.z, uView.z * p.y - uView.w * z);
                gl_Position = vec4(uFrame.zw * w + uFrame.xy * xy, -depth * 0.075, w);
                vec3 n = normalize(vec3(uView.x * aNormal.x + uView.y * aNormal.z, aNormal.y,
                                        -uView.y * aNormal.x + uView.x * aNormal.z));
                light = 0.72 + 0.30 * max(0.0, dot(n, vec3(-0.5, 0.8, 0.65)) / 1.15);
            }
        """
        const val FRAGMENT = """
            precision mediump float;
            uniform vec3 uColor;
            varying mediump float light;
            void main() { gl_FragColor = vec4(uColor * light, 1.0); }
        """
    }
}
