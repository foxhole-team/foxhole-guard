package com.foxhole.guard.ui.launcher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import com.foxhole.guard.R

@Composable
internal fun foxCoatPainter(fullBody: Boolean = false): Painter {
    val style = LocalFoxCoat.current
    val known = foxCoatArtwork[style.tone.toArgb() and 0xffffff]
    if (style.night || known != null) return painterResource(com.foxhole.guard.ui.cli.guardFoxArtwork(fullBody))
    val base = ImageBitmap.imageResource(
        if (fullBody) R.drawable.fox_body_material_base else R.drawable.fox_mark_material_base
    )
    val mask = ImageBitmap.imageResource(
        if (fullBody) R.drawable.fox_body_material_stitch else R.drawable.fox_mark_material_stitch
    )
    return remember(base, mask, style.tone) {
        val tint = ColorFilter.tint(style.tone, BlendMode.Modulate)
        object : Painter() {
            override val intrinsicSize = Size(base.width.toFloat(), base.height.toFloat())
            override fun DrawScope.onDraw() {
                scale(size.width / base.width, size.height / base.height, androidx.compose.ui.geometry.Offset.Zero) {
                    drawImage(base)
                    drawImage(mask, colorFilter = tint)
                }
            }
        }
    }
}
