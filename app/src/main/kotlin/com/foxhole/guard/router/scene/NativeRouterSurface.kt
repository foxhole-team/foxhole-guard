package com.foxhole.guard.router.scene

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.foxhole.guard.R
import com.foxhole.guard.ui.motion.MotionHapticRamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

private data class NativeFrame(val bitmap: Bitmap, val pose: RouterPose)
private val modelCache = ConcurrentHashMap<Int, NativeRouterModel>()

private suspend fun routerModel(assets: AssetManager, ports: Int): NativeRouterModel = withContext(Dispatchers.IO) {
    modelCache.computeIfAbsent(ports) { NativeRouterModel.load(assets, it) }
}

@Composable
internal fun PreloadRouterModel() {
    val assets = LocalContext.current.assets
    LaunchedEffect(assets) {
        withFrameMillis { it }
        routerModel(assets, 4)
    }
}

@Composable
internal fun NativeRouterSurface(
    payload: String,
    managementKey: String?,

    modifier: Modifier,
    refreshCard: (suspend () -> Boolean)?,
    onReboot: () -> Unit,
    onReset: () -> Unit
) {
    val state = remember(payload) { NativeRouterData(JSONObject(payload)) }
    val assets = LocalContext.current.assets
    val count = if (state.large) 8 else 4
    val model by produceState(modelCache[count], assets, count) { value = routerModel(assets, count) }
    val currentModel = model
    if (currentModel == null) {
        Box(modifier)
    } else {
        NativeRouterInteractive(
            currentModel,
            state,
            modifier,
            refreshCard,
            onReboot,
            onReset,
            managementKey,

        )
    }
}

@Composable
private fun NativeRouterInteractive(
    model: NativeRouterModel,
    reported: NativeRouterData,
    modifier: Modifier,
    refreshCard: (suspend () -> Boolean)?,
    onReboot: () -> Unit,
    onReset: () -> Unit,
    managementKey: String?,

) {
    val hardware = LocalView.current
    val scope = rememberCoroutineScope()
    val reduced = reported.root.optBoolean("reduce")
    val motion = rememberRouterMotion(managementKey, reduced)
    val state = remember(reported, motion.linkedDisplay) {
        reported.forDisplay(motion.linkedDisplay)
    }
    val clock = routerClockControl(hardware, motion, managementKey, state.pairedFraming)
    val entrance = remember(hardware, motion) { AntennaEntrance(hardware) }
    RouterExitEffect(motion, reduced, managementKey, entrance)
    var area by remember { mutableStateOf(IntSize.Zero) }
    var gpu by remember { mutableStateOf(true) }
    var gpuReady by remember { mutableStateOf(false) }
    val frame = if (gpu) null else rememberRouterFrame(model, motion, area, state)
    val ready = if (gpu) gpuReady else frame != null
    var entered by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    RouterIntro(ready && entered, motion, entrance)
    val open = remember(managementKey) { mutableStateListOf<RouterCardSelection>() }
    val reboot by rememberUpdatedState(onReboot)
    val reset by rememberUpdatedState(onReset)
    val notices = com.foxhole.guard.router.ui.LocalGuardRouterNotices.current
    val resetHint = androidx.compose.ui.res.stringResource(R.string.router_reset_hold_hint)
    val hold = remember(scope, managementKey) { RouterResetHold(scope, hardware) }
    DisposableEffect(hold) { onDispose { hold.cancel() } }
    LaunchedEffect(state.online) { if (!state.online) open.clear() }
    val displayPose = frame?.pose?.copy(screenPower = motion.pose.screenPower) ?: motion.pose
    val camera =
        remember(area, displayPose, model, state.pairedFraming) {
            RouterProjection(area, displayPose, model, state.pairedFraming)
        }
    val scene = RouterGlInput(model, camera, state)
    val targets = remember(model, camera, state) { routerHits(model, camera, state) }
    val latestTargets by rememberUpdatedState(targets)
    val latestCamera by rememberUpdatedState(camera)
    val select by rememberUpdatedState<(RouterHit) -> Unit> { target ->
        activateRouterHit(target, hardware, open, reboot) {
            if (!hold.completed) notices?.show(resetHint)
        }
    }
    val semanticsLabel = remember(state) { routerStatusLabel(state) }
    Box(
        modifier.clipToBounds().graphicsLayer {
            val reveal = (motion.pose.extension * 3.5f).coerceIn(0f, 1f)
            alpha = if (ready) reveal else .02f
            scaleX = .90f + .10f * reveal
            scaleY = scaleX
        }.onSizeChanged { area = it }.onGloballyPositioned { position ->
            val region = position.boundsInWindow()
            visible = region.width > 0f && region.height > 0f
            if (position.size.height > 0 && region.height >= position.size.height * .15f) entered = true
        }
    ) {
        if (gpu) {
            RouterMeshSurface(
                scene,
                Modifier.fillMaxSize(),
                { gpuReady = it },
                { gpu = false }
            )
        }
        RouterInk(
            motion,
            scene,
            frame,
            ready,
            visible,
            reduced,
            Modifier.fillMaxSize().semantics {
                contentDescription = semanticsLabel
                customActions = routerAccessibilityActions(targets, select) {
                    hold.start({ latestTargets.any { it.id == "reset" } }) { reset() }
                } + clock.actions
            }.routerModelGestures(
                model, motion, reduced, scope, { latestTargets }, { latestCamera }, { select(it) },
                hold = hold, confirmReset = { reset() },
                clearCards = { dismissRouterCards(open, hardware) },
                smallScreen = state.root.optBoolean("addScreen") || clock.paired,
                toggleClock = clock.toggle,
            ) {
                hardware.routerHaptic()
            }
        )
        RouterCards(open, state, targets, area, refreshCard)
    }
}

private class RouterClockControl(val paired: Boolean, val toggle: () -> Unit, val actions: List<CustomAccessibilityAction>)

@Composable
private fun routerClockControl(
    hardware: android.view.View,
    motion: RouterMotion,
    managementKey: String?,
    pairedFraming: Boolean,
): RouterClockControl {
    val clockKey = managementKey?.takeIf { pairedFraming && it.isNotBlank() }
    val clockPreferences =
        remember(hardware) { hardware.context.applicationContext.getSharedPreferences("router_lcd_display", 0) }
    LaunchedEffect(motion, clockKey) {
        motion.vpnTimeOnSmallScreen = clockKey != null && clockPreferences.getBoolean(clockKey, false)
    }
    val toggleClock: () -> Unit = {
        if (clockKey != null) {
            motion.vpnTimeOnSmallScreen = !motion.vpnTimeOnSmallScreen
            clockPreferences.edit().putBoolean(clockKey, motion.vpnTimeOnSmallScreen).apply()
        } else {
            motion.versionOnSmallScreen = !motion.versionOnSmallScreen
        }
    }
    val clockAction = androidx.compose.ui.res.stringResource(
        if (motion.vpnTimeOnSmallScreen) com.foxhole.guard.R.string.router_show_uptime else com.foxhole.guard.R.string.router_show_vpn_duration,
    )
    val actions = if (clockKey == null) {
        emptyList()
    } else {
        listOf(
            CustomAccessibilityAction(clockAction) {
                toggleClock()
                true
            }
        )
    }
    return RouterClockControl(clockKey != null, toggleClock, actions)
}

@Composable
private fun rememberRouterMotion(managementKey: String?, reduced: Boolean): RouterMotion {
    val session = LocalRouterSceneExit.current
    val owner = LocalRouterMotionOwner.current
    return remember(session, session?.visit, owner, managementKey, reduced) {
        val initial = when {
            reduced -> RouterPose()
            else -> RouterPose(yaw = .72f, tilt = .21f, extension = 0f, screenPower = 0f)
        }
        if (managementKey == null || session == null) {
            RouterMotion(
                initial
            )
        } else {
            session.management(owner, managementKey, initial)
        }
    }
}

@Composable
private fun RouterExitEffect(motion: RouterMotion, reduced: Boolean, key: String?, entrance: AntennaEntrance) {
    val hardware = LocalView.current
    val exit = LocalRouterSceneExit.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(exit, motion, reduced, hardware, key, lifecycle) {
        var closing: MotionHapticRamp? = null
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) closing?.cancel()
        }
        lifecycle.addObserver(observer)
        val unbind = exit?.bind(key, reduced) {
            entrance.cancel()
            val from = motion.openingPhase
            if (!reduced && from > 0f) {
                closing = antennaWave(hardware, ROUTER_CLOSE_MS, from, 0f)
                closing?.start()
            }
            try { motion.retract(reduced) } finally { closing?.cancel() }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            unbind?.invoke()
            closing?.cancel()
        }
    }
}

private fun dismissRouterCards(open: MutableList<RouterCardSelection>, hardware: android.view.View) {
    if (open.isEmpty()) return
    open.clear()
    hardware.routerHaptic()
}

private data class RouterCardSelection(val id: String, val anchor: String)

private fun MutableList<RouterCardSelection>.selectCard(target: RouterHit): Boolean {
    val selected = RouterCardSelection(target.id, target.anchorId)
    if (target.id.startsWith("radio/")) {
        if (selected in this) return false
        removeAll { it.id.startsWith("radio/") }
    } else if (remove(selected)) {
        return true
    }
    return add(selected)
}

@Composable
private fun RouterCards(
    open: MutableList<RouterCardSelection>,
    state: NativeRouterData,
    targets: List<RouterHit>,
    area: IntSize,
    refresh: (suspend () -> Boolean)?,
) {
    val hardware = LocalView.current
    val currentRefresh by rememberUpdatedState(refresh)
    androidx.activity.compose.BackHandler(enabled = open.isNotEmpty()) {
        if (open.isNotEmpty()) open.removeAt(open.lastIndex)
    }
    open.forEachIndexed { index, selected ->
        androidx.compose.runtime.key(selected) {
            var fetched by remember { mutableStateOf<Boolean?>(if (refresh == null) state.supported else null) }
            LaunchedEffect(selected, refresh != null) {
                fetched = kotlinx.coroutines.coroutineScope {
                    launch { delay(600L) }
                    currentRefresh?.invoke() ?: state.supported
                }
            }
            val anchor = targets.firstOrNull { it.id == selected.id && it.anchorId == selected.anchor }
                ?: targets.firstOrNull { selected.id.startsWith("radio/") && it.anchorId == selected.anchor }
                ?: targets.firstOrNull { it.id == selected.id }
            if (anchor != null) {
                RouterHardwareCard(anchor.id, state, anchor.spot, index, area, fetched) {
                    if (open.remove(selected)) hardware.routerHaptic()
                }
            }
        }
    }
}

@Composable
private fun RouterInk(
    motion: RouterMotion,
    scene: RouterGlInput,
    rendered: NativeFrame?,
    ready: Boolean,
    visible: Boolean,
    reduced: Boolean,
    modifier: Modifier
) {
    val state = scene.data
    val model = scene.model
    val camera = scene.camera
    val rates = motion.displayRates
    val lcd = remember(state) {
        rates.update(state)
        RouterDisplay(state, rates)
    }
    val palette = remember(state) { RouterSurfaceColors(state) }
    val brush = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val flows = flowVisible(camera, state)
    val displayMotion = state.online || state.root.optBoolean("addScreen") || state.root.optString("status") in setOf("READY", "CONNECTING")
    val tick = rememberSignalPhase(
        ready && visible && !reduced && (flows || displayMotion),
        motion.pulseOriginMs,
        flows
    )
    val display = rememberDisplayProgress(state, motion, reduced)
    ConfirmRouterLink(state, motion, ready && visible && !reduced)
    val bitmapBounds = remember { RectF() }
    Canvas(modifier) {
        if (ready) {
            val native = drawContext.canvas.nativeCanvas
            brush.color = android.graphics.Color.WHITE
            rendered?.let {
                bitmapBounds.set(0f, 0f, size.width, size.height)
                native.drawBitmap(
                    it.bitmap,
                    null as Rect?,
                    bitmapBounds,
                    brush
                )
            }
            lcd.draw(
                native,
                camera,
                display.phase,
                display.progress(),
                tick.value,
                motion.versionOnSmallScreen,
                motion.vpnTimeOnSmallScreen,
            )
            drawRouterSignals(native, model, camera, state, brush, palette, tick.value)
        }
    }
}

@Composable
private fun ConfirmRouterLink(state: NativeRouterData, motion: RouterMotion, visible: Boolean) {
    val view = LocalView.current
    val linked = motion.linkedDisplay
    LaunchedEffect(motion, state.verifiedLink, linked, visible, motion.retracting) {
        if (state.verifiedLink == false) motion.confirmedLinkFeedback = false
        if (!visible || !linked || motion.retracting) return@LaunchedEffect
        if (state.verifiedLink == true && !motion.confirmedLinkFeedback) {
            delay(150L)
            if (!view.hasWindowFocus() || motion.retracting) return@LaunchedEffect
            motion.confirmedLinkFeedback = true
            view.routerHaptic(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
}

private class LcdPhase(val phase: String, val progress: () -> Float)

@Composable
private fun rememberDisplayProgress(state: NativeRouterData, motion: RouterMotion, reduced: Boolean): LcdPhase {
    val phase = motion.lcdPhase(state)
    val progress = remember(motion) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(motion, phase, state.online, reduced) {
        if (!state.online) motion.linkedDisplay = false
        when {
            phase == "CONNECTING" && state.online -> motion.linkedDisplay = true
            phase == "CONNECTING" || phase == "SEARCHING" -> {
                progress.snapTo(if (reduced) .5f else 0f)
                if (!reduced) {
                    progress.animateTo(
                        1f,
                        androidx.compose.animation.core.infiniteRepeatable(
                            animation = androidx.compose.animation.core.tween(
                                2100,
                                easing = androidx.compose.animation.core.LinearEasing
                            )
                        )
                    )
                }
            }
            else -> progress.snapTo(0f)
        }
    }
    return remember(phase, motion, progress) {
        LcdPhase(phase) { lcdAmount(phase, motion.pose.extension, progress.value) }
    }
}

private fun lcdAmount(phase: String, extension: Float, progress: Float): Float = when (phase) {
    "SYSTEM STARTING", "LOADING", "DISCONNECTING", "SYSTEM DOWN" -> extension
    "READY", "NOT FOUND" -> 1f
    else -> progress
}

private fun RouterMotion.lcdPhase(state: NativeRouterData): String {
    val discovery = state.root.optBoolean("addScreen")
    return when {
        retracting -> if (discovery) "SYSTEM DOWN" else "DISCONNECTING"
        pose.homeFraming -> if (discovery) "SYSTEM STARTING" else "LOADING"
        state.online && !linkedDisplay -> "CONNECTING"
        state.online -> ""
        else -> state.root.optString("status")
    }
}

private fun activateRouterHit(
    target: RouterHit,
    view: android.view.View,
    cards: MutableList<RouterCardSelection>,
    reboot: () -> Unit,
    resetHint: () -> Unit,
) {
    when (target.id) {
        "reboot" -> {
            view.routerHaptic()
            reboot()
        }
        "reset" -> resetHint()
        else -> if (cards.selectCard(target)) view.routerHaptic()
    }
}

private fun routerAccessibilityActions(targets: List<RouterHit>, select: (RouterHit) -> Unit, reset: () -> Unit) =
    targets.distinctBy { it.id }.filter { it.id != "lcd" }.map { hit ->
        CustomAccessibilityAction(hit.id.uppercase()) {
            if (hit.id == "reset") reset() else select(hit)
            true
        }
    }

private class RouterResetHold(private val scope: kotlinx.coroutines.CoroutineScope, private val view: android.view.View) {
    private var job: kotlinx.coroutines.Job? = null
    var completed = false
        private set

    fun start(eligible: () -> Boolean, confirm: () -> Unit) {
        cancel()
        completed = false
        job = scope.launch {
            val start = android.os.SystemClock.uptimeMillis()
            for (time in listOf(400L, 900L, 1350L, 1710L, 2000L)) {
                delay((start + time - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
                if (!view.hasWindowFocus() || !eligible()) return@launch
                val feedback = when {
                    time == 2000L && android.os.Build.VERSION.SDK_INT >= 30 -> HapticFeedbackConstants.CONFIRM
                    time < 1000L && android.os.Build.VERSION.SDK_INT >= 34 -> HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                    else -> HapticFeedbackConstants.CLOCK_TICK
                }
                view.routerHaptic(feedback)
            }
            completed = true
            confirm()
        }
    }

    fun cancel() { job?.cancel() }
}

private fun Modifier.routerModelGestures(
    model: NativeRouterModel,
    motion: RouterMotion,
    reduced: Boolean,
    scope: kotlinx.coroutines.CoroutineScope,
    targets: () -> List<RouterHit>,
    camera: () -> RouterProjection,
    select: (RouterHit) -> Unit,
    hold: RouterResetHold,
    confirmReset: () -> Unit,
    clearCards: () -> Unit,
    smallScreen: Boolean,
    toggleClock: () -> Unit,
    haptic: () -> Unit,
): Modifier = routerDrag(model, motion, reduced, scope, haptic).pointerInput(model, reduced, hold, smallScreen) {
    detectTapGestures(onPress = { origin ->
        fun eligible() = targets().filter { it.id != "lcd" && it.contains(origin) }
            .minByOrNull { it.distanceTo(origin) }?.id == "reset"
        if (eligible()) {
            hold.start(::eligible, confirmReset)
            try { tryAwaitRelease() } finally { hold.cancel() }
        }
    }) { tap ->
        val view = camera()
        val hit = targets().filter { it.id != "lcd" && it.contains(tap) }
            .minByOrNull { it.distanceTo(tap) }
        if (hit != null) {
            select(hit)
        } else {
            clearCards()
            when {
                smallScreen && view.smallLcdContains(tap) -> {
                    toggleClock()
                    haptic()
                }
                view.lcdContains(tap) -> motion.toggleDisplay(scope, reduced, haptic)
                view.chassisContains(tap) -> motion.reset(scope, reduced, haptic)
            }
        }
    }
}

private fun Modifier.routerDrag(
    model: NativeRouterModel,
    motion: RouterMotion,
    reduced: Boolean,
    scope: kotlinx.coroutines.CoroutineScope,
    haptic: () -> Unit
): Modifier = pointerInput(model, reduced) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val gesture = RouterDragSession(down, size.width.coerceAtLeast(1).toFloat(), viewConfiguration.touchSlop)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val fraction = gesture.progress(event.changes)
            if (fraction != null && motion.scrub(fraction, scope, reduced, haptic)) gesture.commit()
            if (gesture.claimed) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        motion.endDrag(scope, reduced, haptic)
    }
}

private class RouterDragSession(down: PointerInputChange, private val width: Float, private val slop: Float) {
    private enum class Axis { PENDING, HORIZONTAL, BLOCKED }

    private val primary = down.id
    private val start = down.position
    private var axis = Axis.PENDING
    val claimed: Boolean get() = axis != Axis.PENDING

    fun commit() { axis = Axis.BLOCKED }

    fun progress(changes: List<PointerInputChange>): Float? {
        if (changes.any { it.id != primary }) axis = Axis.BLOCKED
        if (axis == Axis.BLOCKED) return null
        val pointer = changes.firstOrNull { it.id == primary } ?: return null
        val delta = pointer.position - start
        if (axis == Axis.PENDING && maxOf(abs(delta.x), abs(delta.y)) > slop) {
            axis = if (abs(delta.x) > abs(delta.y) * 1.20f) Axis.HORIZONTAL else Axis.BLOCKED
        }
        return if (axis == Axis.HORIZONTAL) delta.x / (width * .72f) else null
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Composable
private fun rememberRouterFrame(
    model: NativeRouterModel,
    motion: RouterMotion,
    viewport: IntSize,
    data: NativeRouterData
): NativeFrame? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(data)
    val area by rememberUpdatedState(viewport)
    var frame by remember(model) { mutableStateOf<NativeFrame?>(null) }
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val raster = NativeRouterCanvas(model)
            var motionPixelBudget = 210_000
            snapshotFlow { Triple(area, motion.pose, current.meshState) }
                .transformLatest { input ->
                    emit(input to false)
                    delay(180L)
                    emit(input to true)
                }.conflate().collect { (input, settled) ->
                    val (size, pose, meshState) = input
                    if (size.width == 0 || size.height == 0) return@collect
                    val budget = if (settled) 1_050_000 else motionPixelBudget
                    val factor = minOf(1f, kotlin.math.sqrt(budget.toFloat() / (size.width.toLong() * size.height)))
                    val output = IntSize(
                        (size.width * factor).roundToInt().coerceAtLeast(1),
                        (size.height * factor).roundToInt().coerceAtLeast(1)
                    )
                    val dataNow = current
                    val start = android.os.SystemClock.elapsedRealtimeNanos()
                    val bitmap = withContext(Dispatchers.Default) { raster.render(output, pose, dataNow) }
                    if (!settled) {
                        val took = (android.os.SystemClock.elapsedRealtimeNanos() - start).coerceAtLeast(1L)
                        val target = (motionPixelBudget * (26_000_000.0 / took)).toInt().coerceIn(105_000, 300_000)
                        motionPixelBudget = (motionPixelBudget * 3 + target) / 4
                    }
                    val still = pose == motion.pose
                    val viewportMatches = current.meshState == meshState && area == size
                    if (!settled || (still && viewportMatches)) frame = NativeFrame(bitmap, pose)
                }
        }
    }
    return frame
}

@Composable
private fun RouterIntro(hasFrame: Boolean, motion: RouterMotion, entrance: AntennaEntrance) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(motion, hasFrame, lifecycle) {
        if (hasFrame && motion.pose.extension < 1f) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (!motion.retracting && motion.pose.extension < 1f) {
                    entrance.start(motion.openingPhase)
                    try { motion.intro() } finally { entrance.cancel() }
                }
            }
        }
    }
}

private class AntennaEntrance(private val view: android.view.View) {
    private var wave: MotionHapticRamp? = null

    fun start(from: Float) {
        cancel()
        if (from >= 1f) return
        val duration = (ROUTER_OPEN_MS * (1f - from)).toLong().coerceAtLeast(1L)
        wave = antennaWave(view, duration, from, 1f).also { it.start() }
    }

    fun cancel() {
        wave?.cancel()
        wave = null
    }
}

private fun antennaWave(view: android.view.View, duration: Long, from: Float = 0f, to: Float = 1f): MotionHapticRamp {
    val span = to - from
    val contacts = antennaContacts.map { (it - from) / span }.filter { it in 0f..1f }.sorted()
    return MotionHapticRamp(
        view,
        duration,
        detents = contacts,
        amplitudeAt = { t -> antennaAmplitude(from + span * t) }
    )
}

@Composable
private fun rememberSignalPhase(animates: Boolean, origin: Long, fast: Boolean): androidx.compose.runtime.State<Float> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun elapsed(now: Long) = ((now - origin).coerceAtLeast(0L) % 71_300L).toFloat()
    val tick = remember(origin) { mutableStateOf(elapsed(android.os.SystemClock.uptimeMillis())) }
    LaunchedEffect(animates, lifecycle, origin, fast) {
        if (animates) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    withFrameMillis { ms -> tick.value = elapsed(ms) }
                    if (!fast) delay(30L)
                }
            }
        }
    }
    return tick
}

private fun routerStatusLabel(state: NativeRouterData): String {
    return listOf(
        state.root.optString("status"),
        "GAME MODE " + lcdSwitchLabel(state.gameMode),
        listOf("BYPASS", lcdSwitchLabel(state.exclusions), state.root.optString("bypassCountry"))
            .filter(String::isNotBlank).joinToString(" "),
        when (state.vpn) { true -> "VPN ON"
            false -> "VPN OFF"
            null -> "" }
    ).filter(String::isNotBlank).joinToString(", ")
}

private fun android.view.View.routerHaptic(feedback: Int = HapticFeedbackConstants.CLOCK_TICK) {
    if (isHapticFeedbackEnabled && hasWindowFocus()) performHapticFeedback(feedback)
}
