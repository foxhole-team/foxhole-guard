package com.foxhole.guard.router.scene

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private enum class RouterDetent(val yaw: Float, val tilt: Float) {
    HOME(0f, .31f), LCD(0f, 0f), REAR(Math.PI.toFloat(), .22f);

    fun distance(pose: RouterPose): Float {
        val dy = angleDelta(yaw - pose.yaw)
        val dt = tilt - pose.tilt
        return dy * dy + dt * dt
    }
}

private fun angleDelta(delta: Float): Float = atan2(sin(delta), cos(delta))

internal class RouterMotion(private val initial: RouterPose) {
    var pose by mutableStateOf(initial)
        private set
    private var job: Job? = null
    private var fixed = RouterDetent.entries.firstOrNull { it.distance(initial) < .000001f }
    private var destination: RouterDetent? = null
    private var dragOrigin: RouterDetent? = null
    private var dragStart = initial
    val displayRates = RouterRates()
    val pulseOriginMs = android.os.SystemClock.uptimeMillis()
    var versionOnSmallScreen by mutableStateOf(false)
    var vpnTimeOnSmallScreen by mutableStateOf(false)
    var linkedDisplay by mutableStateOf(false)
    var confirmedLinkFeedback = false
    var openingPhase: Float = initial.extension
        private set

    private var userControlsPose = false
    private var exit by mutableStateOf<CompletableDeferred<Unit>?>(null)

    private fun freeze() {
        job?.cancel()
        destination = null
        dragOrigin = null
        userControlsPose = true
    }

    fun scrub(fraction: Float, scope: CoroutineScope, reduced: Boolean, haptic: () -> Unit): Boolean {
        if (exit != null) return true
        val origin = dragOrigin ?: beginDrag()
        val opposite = if (origin == RouterDetent.REAR) RouterDetent.HOME else RouterDetent.REAR
        val travel = fraction.coerceIn(-.5f, .5f)
        pose = pose.copy(
            yaw = dragStart.yaw + travel * Math.PI.toFloat(),
            tilt = dragStart.tilt + (opposite.tilt - dragStart.tilt) * abs(travel)
        )
        val crossed = abs(fraction) >= .5f
        if (crossed) request(scope, opposite, reduced, haptic)
        return crossed
    }

    private fun beginDrag(): RouterDetent {
        val origin = fixed ?: destination ?: nearest()
        freeze()
        dragStart = pose
        dragOrigin = origin
        fixed = null
        return origin
    }

    fun endDrag(scope: CoroutineScope, reduced: Boolean, haptic: () -> Unit) {
        val origin = dragOrigin ?: return
        request(scope, origin, reduced, haptic)
    }

    private fun nearest() = RouterDetent.entries.minBy { it.distance(pose) }

    fun toggleDisplay(scope: CoroutineScope, reduced: Boolean, haptic: () -> Unit) {
        val target = if (fixed == RouterDetent.LCD) RouterDetent.HOME else RouterDetent.LCD
        request(scope, target, reduced, haptic)
    }

    fun reset(scope: CoroutineScope, reduced: Boolean, haptic: () -> Unit) =
        request(scope, RouterDetent.HOME, reduced, haptic)

    private fun request(scope: CoroutineScope, target: RouterDetent, reduced: Boolean, haptic: () -> Unit) {
        if (exit != null || destination == target || fixed == target) return
        freeze()
        if (reduced) lock(target, haptic) else job = scope.launch { settle(target, haptic) }
    }

    private suspend fun settle(target: RouterDetent, haptic: () -> Unit) {
        if (fixed == target) return
        fixed = null
        destination = target
        val first = pose
        val yaw = angleDelta(target.yaw - first.yaw)
        val tilt = target.tilt - first.tilt
        if (abs(yaw) + abs(tilt) > .0001f) {
            val length = (130f + abs(yaw) * 30f).coerceAtMost(195f)
            animateFrames(length) { t ->
                val eased = 1f - (1f - t) * (1f - t) * (1f - t)
                pose = pose.copy(yaw = first.yaw + yaw * eased, tilt = first.tilt + tilt * eased)
            }
        }
        lock(target, haptic)
    }

    private fun lock(target: RouterDetent, haptic: () -> Unit) {
        val changed = fixed != target
        pose = pose.copy(yaw = target.yaw, tilt = target.tilt)
        fixed = target
        destination = null
        if (changed) haptic()
    }

    val retracting get() = exit != null

    suspend fun intro() {
        if (retracting || pose.extension >= 1f) return
        val start = pose
        val startPhase = openingPhase
        animateFrames(ROUTER_OPEN_MS * (1f - startPhase)) { t ->
            if (!retracting) {
                openingPhase = startPhase + (1f - startPhase) * t
                val lift = FastOutSlowInEasing.transform(openingPhase)
                val eased = (lift - start.extension) / (1f - start.extension).coerceAtLeast(.0001f)
                val next = pose.copy(
                    extension = lift,
                    homeFraming = t < 1f,
                    screenPower = screenPowerAt(openingPhase),
                )
                pose = if (userControlsPose) {
                    next
                } else {
                    next.copy(
                        yaw = start.yaw * (1f - eased),
                        tilt = start.tilt + (RouterDetent.HOME.tilt - start.tilt) * eased
                    )
                }
                if (t >= 1f && !userControlsPose) {
                    pose = RouterPose(yaw = RouterDetent.HOME.yaw, tilt = RouterDetent.HOME.tilt)
                    fixed = RouterDetent.HOME
                }
            }
        }
    }

    suspend fun retract(reduced: Boolean) {
        exit?.let {
            it.await()
            return
        }
        freeze()
        val finished = CompletableDeferred<Unit>()
        exit = finished
        val start = pose
        val startPhase = openingPhase
        try {
            if (!reduced && startPhase > 0f) {
                animateFrames(ROUTER_CLOSE_MS.toFloat()) { t ->
                    openingPhase = startPhase * (1f - t)
                    val extension = FastOutSlowInEasing.transform(openingPhase)
                    val remaining = (extension / start.extension.coerceAtLeast(.0001f)).coerceIn(0f, 1f)
                    pose = start.copy(
                        yaw = start.yaw + angleDelta(initial.yaw - start.yaw) * (1f - remaining),
                        tilt = initial.tilt + (start.tilt - initial.tilt) * remaining,
                        extension = extension,
                        screenPower = minOf(start.screenPower, screenPowerAt(openingPhase)),
                        homeFraming = start.homeFraming || start == RouterPose(),
                    )
                }
                // Keep the host attached until Compose has presented the fully folded pose.
                withFrameMillis { }
            }
            openingPhase = 0f
            pose = initial.copy(extension = 0f, screenPower = 0f)
            finished.complete(Unit)
        } catch (cancelled: CancellationException) {
            pose = start
            openingPhase = startPhase
            exit = null
            finished.cancel(cancelled)
            throw cancelled
        }
    }

    private suspend fun animateFrames(duration: Float, step: (Float) -> Unit) {
        val from = withFrameMillis { it }
        var t = 0f
        while (t < 1f) {
            t = withFrameMillis { ((it - from) / duration).coerceIn(0f, 1f) }
            step(t)
        }
    }
}

private fun screenPowerAt(phase: Float): Float = ((phase - .10f) / .32f).coerceIn(0f, 1f)

// The GLB has three nested .93-unit stages, rooted at y=.92. The tip keeps moving as the next stage takes over.
internal data class AntennaSection(val scale: Float, val offset: Float) {
    fun at(y: Float) = scale * y + offset
}

internal val fixedSection = AntennaSection(1f, 0f)

internal fun antennaSection(stage: Int, extension: Float): AntennaSection {
    val travel = extension.coerceIn(0f, 1f) * 3
    val scale = .08f + .92f * (travel - stage).coerceIn(0f, 1f)
    val pivot = .92f + stage * .93f
    val base = .92f + .93f * (.08f * stage + .92f * minOf(travel, stage.toFloat()))
    return AntennaSection(scale, base - pivot * scale)
}

private fun phaseAtExtension(extension: Float): Float {
    var low = 0f
    var high = 1f
    repeat(14) {
        val mid = (low + high) * .5f
        if (FastOutSlowInEasing.transform(mid) < extension) low = mid else high = mid
    }
    return (low + high) * .5f
}

// The last click lands just before the stop, so its decay is audible on the return stroke as well.
internal val antennaContacts = listOf(phaseAtExtension(1f / 3), phaseAtExtension(2f / 3), .97f)

internal fun antennaAmplitude(fraction: Float): Int {
    if (fraction <= 0f || fraction >= 1f) return 0
    val baseline = FastOutSlowInEasing.transform(fraction)
    val peak = antennaContacts.maxOf { contact ->
        val distance = fraction - contact
        val span = if (distance < 0) .018f else .028f
        (1f - abs(distance) / span).coerceAtLeast(0f)
    }
    return (baseline + 180f * peak).toInt()
}

internal const val ROUTER_OPEN_MS = 930L
internal const val ROUTER_CLOSE_MS = 500L
