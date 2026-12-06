package com.foxhole.guard.router.scene

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal val LocalRouterSceneExit = staticCompositionLocalOf<RouterSceneExit?> { null }

@androidx.compose.runtime.Composable
internal fun routerSceneBack(action: () -> Unit): () -> Unit {
    val owner = LocalRouterSceneExit.current
    val latest = androidx.compose.runtime.rememberUpdatedState(action)
    return androidx.compose.runtime.remember(owner) {
        {
            if (owner == null) latest.value() else owner.beforeBack { latest.value() }
        }
    }
}

internal class RouterSceneExit(private val scope: CoroutineScope) {
    private data class Binding(val screen: String?, val reduced: Boolean, val callback: suspend () -> Unit)
    private val animations = androidx.compose.runtime.mutableStateListOf<Binding>()
    private var pending: Job? = null
    private val motions = mutableMapOf<Pair<Any?, String>, RouterMotion>()
    private val readings = mutableMapOf<String, RouterSceneReadings>()

    var visit by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    fun beginVisit() {
        animations.clear()
        forget()
        visit++
    }

    fun management(owner: Any?, key: String, initial: RouterPose): RouterMotion {
        val id = owner to key
        return motions[id]?.takeUnless { it.retracting } ?: RouterMotion(initial).also { motions[id] = it }
    }

    fun releaseVisit(owner: Any) { motions.keys.removeAll { it.first === owner } }

    fun readings(key: String): RouterSceneReadings = readings.getOrPut(key) { RouterSceneReadings() }

    private fun forget() {
        motions.clear()
        readings.clear()
    }

    val active: Boolean get() = animations.isNotEmpty()

    fun bind(screen: String? = null, reduced: Boolean = false, effect: suspend () -> Unit): () -> Unit {
        val binding = Binding(screen, reduced, effect)
        animations.add(binding)
        return { animations.remove(binding) }
    }

    fun beforeBack(action: () -> Unit) = leave(back = true, action = action)
    fun before(action: () -> Unit) = leave(back = false, action = action)

    private fun leave(back: Boolean, action: () -> Unit) {
        if (pending?.isActive == true) return
        val bound = animations.lastOrNull()
        if (bound == null) {
            if (!back) forget()
            action()
            return
        }
        pending = scope.launch {
            bound.callback()
            if (back && bound.screen == DISCOVERY_SCENE_KEY) {
                motions.keys.removeAll { it.second == DISCOVERY_SCENE_KEY }
            } else {
                forget()
            }
            action()
        }
    }
}

internal val LocalRouterMotionOwner = staticCompositionLocalOf<Any?> { null }

internal const val DISCOVERY_SCENE_KEY = "discovery-add"

internal const val ROUTER_TAB_EXIT_MS = 200
