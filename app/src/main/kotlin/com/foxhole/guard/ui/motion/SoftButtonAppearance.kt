package com.foxhole.guard.ui.motion

import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.LocalCliColors
import com.foxhole.guard.ui.cli.LocalCliOutlineOnly

internal fun softButtonInk(face: Color, preferred: Color): Color {
    val light = face.luminance() + .05f
    val ink = preferred.luminance() + .05f
    if (maxOf(light, ink) / minOf(light, ink) >= 4.5f) return preferred
    return if (light / .05f >= 1.05f / light) Color.Black else Color.White
}

internal fun softButtonTone(surface: Color, tint: Color, highlighted: Boolean = false): Color =
    lerp(surface, tint, if (highlighted) .18f else .065f)

@Composable
internal fun SoftActionSurface(
    onClick: () -> Unit,
    face: Color,
    ink: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CliRadius.shape,
    onLongClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(0.dp),
    inset: PaddingValues = PaddingValues(0.dp),
    stationary: Boolean = false,
    selected: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val outline = LocalCliOutlineOnly.current
    val palette = LocalCliColors.current
    val contentInk = if (outline) softButtonInk(palette.bg, ink) else ink
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val focused by interactions.collectIsFocusedAsState()
    val depth by softButtonDepth(pressed, enabled)
    val finish = remember(face, enabled) {
        val top = if (enabled) lerp(face, Color.White, .032f) else face
        Brush.verticalGradient(listOf(top, lerp(face, Color.Black, .035f)))
    }
    Box(
        modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).combinedClickable(
            interactionSource = interactions,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
            onLongClick = onLongClick,
        ),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true
    ) {
        Box(
            Modifier.padding(inset).graphicsLayer {
                scaleX = if (stationary) 1f else 1f - .025f * depth
                scaleY = scaleX
                translationY = if (stationary) 0f else 1.dp.toPx() * depth
            }.then(
                if (outline) {
                    outlinedButtonFace(
                        face,
                        palette.bg,
                        palette.borderBright,
                        shape,
                        enabled,
                        selected || focused || pressed
                    )
                } else {
                    Modifier.shadow(
                        if (enabled) (4f - 2.5f * depth).dp else 0.dp,
                        shape,
                        clip = false,
                        ambientColor = Color.Black,
                        spotColor = lerp(Color.Black, face, .28f)
                    ).background(finish, shape)
                }
            ).clip(shape)
                .indication(interactions, ripple(bounded = true, color = contentInk))
                .drawWithContent {
                    drawContent()
                    if (focused && enabled) {
                        val half = minOf(14.dp.toPx(), size.width * .17f)
                        val y = size.height - 4.dp.toPx()
                        drawLine(contentInk, Offset(center.x - half, y), Offset(center.x + half, y), 2.dp.toPx())
                    }
                }.padding(padding),
            contentAlignment = Alignment.Center,
            propagateMinConstraints = false
        ) {
            CompositionLocalProvider(LocalContentColor provides contentInk) { content() }
        }
    }
}

@Composable
private fun softButtonDepth(pressed: Boolean, enabled: Boolean): androidx.compose.runtime.State<Float> {
    val resolver = LocalContext.current.contentResolver
    val reduce = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    return animateFloatAsState(
        if (pressed && enabled && !reduce) 1f else 0f,
        tween(if (reduce) 0 else if (pressed) 90 else 170),
        label = "soft-action-press"
    )
}

private fun outlinedButtonFace(
    face: Color,
    background: Color,
    edge: Color,
    shape: Shape,
    enabled: Boolean,
    emphasized: Boolean,
): Modifier {
    val width = if (emphasized) 2.dp else 1.dp
    val faceLight = face.luminance() + .05f
    val backgroundLight = background.luminance() + .05f
    val faintEdge = maxOf(faceLight, backgroundLight) / minOf(faceLight, backgroundLight) < 3f
    // Retain the exact GUI face color on the outer edge, including on nearly matching surfaces.
    val innerEdge = if (faintEdge) {
        Modifier.border(width + 1.dp, edge.copy(alpha = if (enabled) 1f else .45f), shape)
    } else {
        Modifier
    }
    return Modifier.border(width, face, shape).then(innerEdge)
}
