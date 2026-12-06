package com.foxhole.guard.ui.about

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal const val PORTAL_WIDTH = 252
internal const val PORTAL_HEIGHT = 280
internal const val PORTAL_ENTRANCE_MS = 7100L
private const val ENTRANCE_FRAMES = 178
private const val CELLS = 12
private const val COLUMNS = 4
private const val ORIGINAL = 0xFFF07A14.toInt()

internal data class PortalFrame(val idle: Boolean, val index: Int) {
    val sheet: Int get() = index / CELLS
    val sheetKey: Int get() = if (idle) 100 + sheet else sheet
    val cell: Int get() = index % CELLS
    val source: Rect get() {
        val x = cell % COLUMNS * PORTAL_WIDTH
        val y = cell / COLUMNS * PORTAL_HEIGHT
        return Rect(x, y, x + PORTAL_WIDTH, y + PORTAL_HEIGHT)
    }

    fun nextSheet(): PortalFrame {
        val next = (sheet + 1) * CELLS
        return when {
            !idle && next >= ENTRANCE_FRAMES -> PortalFrame(true, 0)
            else -> PortalFrame(idle, next)
        }
    }

    companion object {
        fun at(elapsed: Long): PortalFrame {
            if (elapsed < PORTAL_ENTRANCE_MS) {
                return PortalFrame(false, (elapsed.coerceAtLeast(0L) / 40L).toInt().coerceAtMost(ENTRANCE_FRAMES - 1))
            }
            return PortalFrame(true, 0)
        }
    }
}

internal data class PortalColors(val accent: Int, val bright: Int) {
    val original: Boolean get() = accent == ORIGINAL && bright == ORIGINAL
}

internal class PortalFrames(private val assets: AssetManager, private val colors: PortalColors) {
    private fun decode(prefix: String, role: String): Bitmap =
        assets.open("about_portal/$prefix-$role.webp").use { input ->
            BitmapFactory.decodeStream(
                input, null,
                BitmapFactory.Options().apply {
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: throw IOException("Unreadable About artwork")
        }

    suspend fun sheet(frame: PortalFrame): Bitmap = withContext(Dispatchers.IO) {
        val prefix = if (frame.idle) "stand" else "entrance-${frame.sheet}"
        val art = decode(prefix, "art")
        var material: Bitmap? = null
        var weights: Bitmap? = null
        try {
            if (!colors.original) {
                material = decode(prefix, "material")
                weights = decode(prefix, "weight")
            }
            unpack(art, material, weights, if (frame.idle) 1 else CELLS)
        } finally {
            art.recycle()
            material?.recycle()
            weights?.recycle()
        }
    }

    // Consecutive scanlines of the source strip belong to consecutive animation frames.
    // This preserves temporal redundancy in standard WebP assets and bounds decoding to one short sheet.
    private suspend fun unpack(art: Bitmap, material: Bitmap?, weights: Bitmap?, cells: Int): Bitmap {
        val columns = minOf(cells, COLUMNS)
        val sheet = Bitmap.createBitmap(
            PORTAL_WIDTH * columns,
            PORTAL_HEIGHT * (cells / columns),
            Bitmap.Config.ARGB_8888
        )
        val pixels = IntArray(PORTAL_WIDTH * cells)
        val neutral = IntArray(pixels.size)
        val gain = IntArray(pixels.size)
        for (y in 0 until PORTAL_HEIGHT) {
            if (y % 16 == 0) coroutineContext.ensureActive()
            val row = y * cells
            art.getPixels(pixels, 0, PORTAL_WIDTH, 0, row, PORTAL_WIDTH, cells)
            if (weights != null && material != null) {
                weights.getPixels(gain, 0, PORTAL_WIDTH, 0, row, PORTAL_WIDTH, cells)
                material.getPixels(neutral, 0, PORTAL_WIDTH, 0, row, PORTAL_WIDTH, cells)
                applyMaterials(pixels, neutral, gain)
            }
            for (cell in 0 until cells) {
                sheet.setPixels(
                    pixels,
                    cell * PORTAL_WIDTH,
                    PORTAL_WIDTH,
                    cell % columns * PORTAL_WIDTH,
                    cell / columns * PORTAL_HEIGHT + y,
                    PORTAL_WIDTH,
                    1
                )
            }
        }
        return sheet
    }

    private fun applyMaterials(pixels: IntArray, neutral: IntArray, gain: IntArray) {
        for (i in pixels.indices) {
            if (gain[i] ushr 24 != 0) pixels[i] = applyMaterial(pixels[i], neutral[i], gain[i])
        }
    }

    private fun applyMaterial(source: Int, neutral: Int, gain: Int): Int {
        val a = Color.red(gain)
        val b = Color.green(gain)
        fun channel(shift: Int): Int {
            val reference = ORIGINAL ushr shift and 255
            val base = if (neutral ushr 24 != 0) {
                neutral ushr shift and 255
            } else {
                (source ushr shift and 255) - ((a + b) * reference + 127) / 255
            }
            val tint = a * (colors.accent ushr shift and 255) + b * (colors.bright ushr shift and 255)
            return (base + (tint + 127) / 255).coerceIn(0, 255)
        }
        return (source and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}
