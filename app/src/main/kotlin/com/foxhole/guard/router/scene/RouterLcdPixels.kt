package com.foxhole.guard.router.scene

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.SparseArray
import kotlin.math.roundToInt

internal enum class RouterLcdGlass(val ink: Int, val off: Int) {
    BACKLIT(0xff24404b.toInt(), 0xff586a70.toInt()),
    EMISSIVE(0xffe6eeee.toInt(), android.graphics.Color.BLACK),
}

internal val NativeRouterData.lcdGlass: RouterLcdGlass
    get() = if (theme.optBoolean("mono")) RouterLcdGlass.EMISSIVE else RouterLcdGlass.BACKLIT

internal class RouterLcdPixels {
    fun label(canvas: Canvas, value: String, center: Float, baseline: Float, size: Float, width: Float, pen: Paint) {
        if (value.isEmpty()) return
        val columns = value.length * 6 - 1
        val available = width / columns
        val pitch = minOf(
            (size * .90f / 7f).roundToInt().coerceAtLeast(1).toFloat(),
            available.toInt().coerceAtLeast(1).toFloat(),
            available
        )
        val left = (center - columns * pitch / 2f).roundToInt().toFloat()
        val top = (baseline - 7f * pitch).roundToInt().toFloat()
        val save = canvas.save()
        canvas.translate(left, top)
        canvas.scale(pitch, pitch)
        for (letter in value) {
            if (letter != ' ') canvas.drawPath(LcdGlyphs[letter], pen)
            canvas.translate(6f, 0f)
        }
        canvas.restoreToCount(save)
    }

    fun indicator(canvas: Canvas, x: Float, y: Float, pitch: Float, pen: Paint, locked: Boolean) {
        val save = canvas.save()
        canvas.translate(x - 3.5f * pitch, y - (if (locked) 3.5f else 3f) * pitch)
        canvas.scale(pitch, pitch)
        canvas.drawPath(LcdGlyphs[if (locked) LOCK_SYMBOL else '♥'], pen)
        canvas.restoreToCount(save)
    }
}

// Solid contiguous cells leave just the exterior glyph edge to be sampled on the projected panel.
private object LcdGlyphs {
    private val glyphs = SparseArray<Path>()
    private fun glyph(symbol: Char, vararg rows: Int) {
        val width = if (symbol == '♥' || symbol == LOCK_SYMBOL) 7 else 5
        val outline = Path()
        rows.forEachIndexed { y, bits ->
            var start = -1
            for (x in 0..width) {
                val lit = x < width && bits and (1 shl (width - 1 - x)) != 0
                if (lit && start < 0) start = x
                if (!lit && start >= 0) {
                    outline.addRect(start.toFloat(), y.toFloat(), x.toFloat(), y + 1f, Path.Direction.CW)
                    start = -1
                }
            }
        }
        glyphs.put(symbol.code, outline)
    }

    init {
        glyph('A', 14, 17, 17, 31, 17, 17, 17)
        glyph('B', 30, 17, 17, 30, 17, 17, 30)
        glyph('C', 14, 17, 16, 16, 16, 17, 14)
        glyph('D', 30, 17, 17, 17, 17, 17, 30)
        glyph('E', 31, 16, 16, 30, 16, 16, 31)
        glyph('F', 31, 16, 16, 30, 16, 16, 16)
        glyph('G', 14, 17, 16, 23, 17, 17, 15)
        glyph('H', 17, 17, 17, 31, 17, 17, 17)
        glyph('I', 14, 4, 4, 4, 4, 4, 14)
        glyph('J', 7, 2, 2, 2, 2, 18, 12)
        glyph('K', 17, 18, 20, 24, 20, 18, 17)
        glyph('L', 16, 16, 16, 16, 16, 16, 31)
        glyph('M', 17, 27, 21, 21, 17, 17, 17)
        glyph('N', 17, 25, 25, 21, 19, 19, 17)
        glyph('O', 14, 17, 17, 17, 17, 17, 14)
        glyph('P', 30, 17, 17, 30, 16, 16, 16)
        glyph('Q', 14, 17, 17, 17, 21, 18, 13)
        glyph('R', 30, 17, 17, 30, 20, 18, 17)
        glyph('S', 15, 16, 16, 14, 1, 1, 30)
        glyph('T', 31, 4, 4, 4, 4, 4, 4)
        glyph('U', 17, 17, 17, 17, 17, 17, 14)
        glyph('V', 17, 17, 17, 17, 17, 10, 4)
        glyph('W', 17, 17, 17, 21, 21, 21, 10)
        glyph('X', 17, 17, 10, 4, 10, 17, 17)
        glyph('Y', 17, 17, 10, 4, 4, 4, 4)
        glyph('Z', 31, 1, 2, 4, 8, 16, 31)
        glyph('0', 14, 17, 19, 21, 25, 17, 14)
        glyph('1', 4, 12, 4, 4, 4, 4, 14)
        glyph('2', 14, 17, 1, 2, 4, 8, 31)
        glyph('3', 30, 1, 1, 14, 1, 1, 30)
        glyph('4', 2, 6, 10, 18, 31, 2, 2)
        glyph('5', 31, 16, 16, 30, 1, 1, 30)
        glyph('6', 6, 8, 16, 30, 17, 17, 14)
        glyph('7', 31, 1, 2, 4, 8, 8, 8)
        glyph('8', 14, 17, 17, 14, 17, 17, 14)
        glyph('9', 14, 17, 17, 15, 1, 2, 12)
        glyph('%', 25, 26, 2, 4, 8, 11, 19)
        glyph('°', 6, 9, 9, 6, 0, 0, 0)
        glyph('↓', 4, 4, 4, 4, 21, 14, 4)
        glyph('↑', 4, 14, 21, 4, 4, 4, 4)
        glyph('/', 1, 2, 2, 4, 8, 8, 16)
        glyph('.', 0, 0, 0, 0, 0, 12, 12)
        glyph(':', 0, 12, 12, 0, 12, 12, 0)
        glyph('-', 0, 0, 0, 31, 0, 0, 0)
        glyph('?', 14, 17, 1, 2, 4, 0, 4)
        glyph(LOCK_SYMBOL, 0b0011100, 0b0100010, 0b0100010, 0b1111111, 0b1110111, 0b1110111, 0b1111111)
        glyph('♥', 0b0110110, 0b1111111, 0b1111111, 0b0111110, 0b0011100, 0b0001000)
    }

    operator fun get(symbol: Char): Path = glyphs.get(symbol.uppercaseChar().code) ?: requireNotNull(glyphs.get('?'.code))
}

private const val LOCK_SYMBOL = '\uE000'
