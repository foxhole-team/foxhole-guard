package com.foxhole.guard.router.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import com.foxhole.guard.router.scene.ROUTER_TAB_EXIT_MS

// Material3 1.4 keeps MotionScheme internal; use its standard fast motion tokens.
internal object GuardRouterSheetMotion {
    fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 1400f)
    fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 3800f)

    fun leaveRouterTab(forward: Boolean): ContentTransform {
        val direction = if (forward) 1 else -1
        return ContentTransform(
            targetContentEnter = fadeIn(tween(ROUTER_TAB_EXIT_MS)) +
                slideInHorizontally(tween(ROUTER_TAB_EXIT_MS)) { it * direction / 12 },
            initialContentExit = fadeOut(tween(ROUTER_TAB_EXIT_MS)) +
                slideOutHorizontally(tween(ROUTER_TAB_EXIT_MS)) { -it * direction / 12 }
        )
    }

    fun pageTransition(animateSize: Boolean = true): ContentTransform = ContentTransform(
        targetContentEnter = fadeIn(fastEffectsSpec()),
        initialContentExit = fadeOut(fastEffectsSpec()),
        sizeTransform = if (animateSize) SizeTransform { _, _ -> defaultSpatialSpec() } else null,
    )
}
