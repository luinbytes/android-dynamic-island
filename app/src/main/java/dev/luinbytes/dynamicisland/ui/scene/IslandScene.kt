package dev.luinbytes.dynamicisland.ui.scene

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.core.IslandTapAction
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import kotlin.math.roundToInt

/** Gestures reported by the scene. Called on the main thread. */
interface IslandSceneActions {
    fun onTap()
    fun onLongPress()
    fun onBubbleTap(sourceId: String)
    fun onSwipe(direction: IslandSwipe)
    fun onAction(sourceId: String, actionId: String)
    fun onSeek(sourceId: String, positionMs: Long)

    /**
     * A finger went down anywhere on the scene ([touching] true) or the last one lifted or was
     * cancelled (false), whatever gesture it becomes. Reported before the gesture's own callback,
     * so a host can keep an open card from closing while it is being dragged or held.
     */
    fun onInteraction(touching: Boolean) {}
}

// The outer glow: each stroke is centred on the edge, so half of its width falls outside.
private const val EDGE_BLEED = 4096f
private val GLOW_WIDTHS_DP = floatArrayOf(7f, 5f, 3f, 1.5f)
private val GLOW_ALPHAS = floatArrayOf(0.035f, 0.045f, 0.06f, 0.08f)

/**
 * Draws the Island and animates it towards [target].
 *
 * The scene works in display pixels. [origin] is the display position of this composable's top
 * left corner, so the same scene can run inside a tightly sized overlay window or inside a scaled
 * phone preview. It calls [onSettled] once the body has stopped moving at [target], which is when
 * the host may shrink its window.
 */
@Composable
fun IslandScene(
    snapshot: IslandSnapshot,
    target: IslandLayout,
    home: IslandLayout,
    settings: IslandSettings,
    origin: Offset,
    locked: Boolean,
    actions: IslandSceneActions,
    modifier: Modifier = Modifier,
    onSettled: (IslandLayout) -> Unit = {},
) {
    val ambient = LocalDensity.current
    // The layout is in display pixels at the display's density. Using that same density inside
    // keeps every dp and sp in step with the pill, even when a preview draws the scene scaled.
    // Text is drawn at the scale the card heights were worked out for, so nothing can clip.
    val density = remember(target.density, target.fontScale, ambient.density) {
        Density(
            density = if (target.density > 0f) target.density else ambient.density,
            fontScale = IslandSizing.fontScale(target.fontScale),
        )
    }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    // Keyed on the configuration: the palette changes with the wallpaper and with dark theme.
    val tones = remember(settings.matchPhoneColours, context, configuration) {
        if (settings.matchPhoneColours && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SceneTones.ofPhone(context)
        } else {
            SceneTones.Neutral
        }
    }
    CompositionLocalProvider(
        LocalDensity provides density,
        LocalSceneTones provides tones,
        LocalReduceMotion provides settings.reduceMotion,
        // Leading and trailing are physical sides of the camera, not reading directions.
        LocalLayoutDirection provides LayoutDirection.Ltr,
    ) {
        SceneRoot(snapshot, target, home, settings, origin, locked, actions, modifier, onSettled)
    }
}

@Composable
private fun SceneRoot(
    snapshot: IslandSnapshot,
    target: IslandLayout,
    home: IslandLayout,
    settings: IslandSettings,
    origin: Offset,
    locked: Boolean,
    actions: IslandSceneActions,
    modifier: Modifier,
    onSettled: (IslandLayout) -> Unit,
) {
    val stage = resolveStage(snapshot, target, locked)
    val showing = stage != null
    val goal = when {
        showing -> BodyGoal.of(target, presence = 1f)
        // Everything was swiped away: the resting pill stays up as the place to pull it back from.
        snapshot.idleBecauseHidden && target.visible -> BodyGoal.of(target, presence = 1f)
        // Nothing to show: rest around the camera, or shrink into it and let go.
        else -> BodyGoal.of(home, presence = if (home.visible) 1f else 0f)
    }
    val motion = remember { BodyMotion(BodyGoal.of(home, presence = if (home.visible) 1f else 0f)) }
    val reduceMotion = settings.reduceMotion
    val currentReduceMotion by rememberUpdatedState(reduceMotion)
    val currentOnSettled by rememberUpdatedState(onSettled)
    val overshootPx = with(LocalDensity.current) { 2.5.dp.toPx() }
    LaunchedEffect(goal, target) {
        motion.animateTo(goal, currentReduceMotion, overshootPx)
        currentOnSettled(target)
    }

    val currentActions = rememberUpdatedState(actions)
    val currentStage = rememberUpdatedState(stage)
    // A sideways swipe on the only compact activity hides it rather than switching.
    val loneActivity = rememberUpdatedState(stage?.family == StageFamily.COMPACT && snapshot.eligibleCount <= 1)
    val pressed = remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed.value && showing) 0.97f else 1f,
        animationSpec = if (reduceMotion) tween(120) else spring(dampingRatio = 0.55f, stiffness = 600f),
        label = "press",
    )

    var lastAccent by remember { mutableStateOf(Color.White) }
    val stageAccent = stage?.let { Color(it.content.accent) }
    SideEffect { if (stageAccent != null) lastAccent = stageAccent }
    val accent by animateColorAsState(stageAccent ?: lastAccent, tween(if (reduceMotion) 160 else 320), label = "accent")
    val glow by animateFloatAsState(
        targetValue = if (showing && settings.accentGlow) 1f else 0f,
        animationSpec = tween(if (reduceMotion) 160 else 280),
        label = "glow",
    )

    val bodyPath = remember { Path() }
    val edgePath = remember { Path() }
    Box(modifier.fillMaxSize().touchReports(currentActions)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = motion.presence.coerceIn(0f, 1f)
                    scaleX = pressScale
                    scaleY = pressScale
                    val body = motion.current()
                    if (size.width > 0f && size.height > 0f) {
                        transformOrigin = TransformOrigin(
                            (body.centerX - origin.x) / size.width,
                            (body.centerY - origin.y) / size.height,
                        )
                    }
                }
                .drawWithContent {
                    if (motion.presence <= 0.001f) return@drawWithContent
                    motion.outline(bodyPath, origin)
                    if (bodyPath.isEmpty) return@drawWithContent
                    // A body that hangs from the display edge has no top edge to outline; a line
                    // drawn there would sit on the very first row of pixels.
                    val edgeTop = if (motion.squareTop) motion.current().top - origin.y else Float.NEGATIVE_INFINITY
                    if (glow > 0.01f) {
                        // Wide, faint strokes stand in for a blur. They reach 3.5 dp at most.
                        clipBelow(edgeTop) {
                            for (i in GLOW_WIDTHS_DP.indices) {
                                drawPath(bodyPath, accent.copy(alpha = GLOW_ALPHAS[i] * glow), style = Stroke(GLOW_WIDTHS_DP[i].dp.toPx()))
                            }
                        }
                    }
                    drawPath(bodyPath, Color.Black)
                    clipPath(bodyPath) { this@drawWithContent.drawContent() }
                    // Strokes are centred on their path, so inset it to keep the line inside the body.
                    val hairline = 1.dp.toPx()
                    val rim = 1.5.dp.toPx()
                    clipBelow(edgeTop + rim) {
                        motion.outline(edgePath, origin, inset = hairline / 2f)
                        drawPath(edgePath, SceneColors.Keyline, style = Stroke(hairline))
                        if (glow > 0.01f) {
                            motion.outline(edgePath, origin, inset = rim / 2f)
                            drawPath(edgePath, accent.copy(alpha = 0.4f * glow), style = Stroke(rim))
                        }
                    }
                },
        ) {
            // The touch surface tracks the body exactly; nothing outside the black takes a touch.
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val body = motion.current()
                        val width = body.width.roundToInt().coerceAtLeast(0)
                        val height = body.height.roundToInt().coerceAtLeast(0)
                        val placeable = measurable.measure(Constraints.fixed(width, height))
                        val x = (body.left - origin.x).roundToInt()
                        val y = (body.top - origin.y).roundToInt()
                        layout(
                            if (constraints.hasBoundedWidth) constraints.maxWidth else x + width,
                            if (constraints.hasBoundedHeight) constraints.maxHeight else y + height,
                        ) { placeable.place(x, y) }
                    }
                    .then(
                        if (stage != null) {
                            Modifier
                                .islandSemantics(stage, snapshot, settings, currentActions)
                                .focusable()
                                .islandGestures(pressed, currentActions, loneActivity)
                        } else if (snapshot.idleBecauseHidden && target.visible) {
                            // The camera area stands in for what the user swiped away: a pull
                            // down or a tap on it brings it back.
                            Modifier
                                .restoreSemantics(currentActions)
                                .islandGestures(pressed, currentActions, loneActivity)
                        } else {
                            Modifier
                        },
                    ),
            )
            StageHost(stage, origin, reduceMotion, currentStage, currentActions)
        }
        BubbleLayer(snapshot, target, origin, showing, locked) { id -> currentActions.value.onBubbleTap(id) }
    }
}

/** Swaps what the body shows, fading and settling the new content in as the body arrives. */
@Composable
private fun StageHost(
    stage: Stage?,
    origin: Offset,
    reduceMotion: Boolean,
    currentStage: State<Stage?>,
    actions: State<IslandSceneActions>,
) {
    val enterMs = if (reduceMotion) 160 else 230
    val enterDelay = if (reduceMotion) 0 else 80
    val exitMs = if (reduceMotion) 120 else 170
    AnimatedContent(
        targetState = stage,
        modifier = Modifier.fillMaxSize(),
        contentKey = { it?.key },
        contentAlignment = Alignment.TopStart,
        transitionSpec = {
            fadeIn(tween(enterMs, enterDelay)) togetherWith fadeOut(tween(exitMs)) using null
        },
        label = "stage",
    ) { shown ->
        if (shown == null) {
            Box(Modifier.fillMaxSize())
            return@AnimatedContent
        }
        val settle by transition.animateFloat(
            transitionSpec = {
                if (targetState == EnterExitState.Visible) tween(enterMs, enterDelay) else tween(exitMs)
            },
            label = "settle",
        ) { if (it == EnterExitState.Visible) 1f else 0f }
        val blurPx = with(LocalDensity.current) { 10.dp.toPx() }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (reduceMotion) return@graphicsLayer
                    val scale = 0.92f + 0.08f * settle
                    scaleX = scale
                    scaleY = scale
                    if (size.width > 0f && size.height > 0f) {
                        val pill = shown.layout.pill
                        transformOrigin = TransformOrigin(
                            (pill.centerX - origin.x) / size.width,
                            (pill.centerY - origin.y) / size.height,
                        )
                    }
                    val blur = blurPx * (1f - settle)
                    renderEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blur > 0.5f) {
                        BlurEffect(blur, blur, TileMode.Decal)
                    } else {
                        null
                    }
                },
        ) {
            // Buttons act on the activity that is current when they are pressed, not the one
            // that was showing when this card was first composed.
            fun sourceId(): String? = currentStage.value?.takeIf { it.key == shown.key }?.sourceId ?: shown.sourceId
            when {
                shown.family == StageFamily.COMPACT -> CompactContent(shown, origin)
                shown.isWing -> WingContent(shown, origin)
                else -> CardContent(
                    stage = shown,
                    origin = origin,
                    onAction = { actionId -> sourceId()?.let { actions.value.onAction(it, actionId) } },
                    onSeek = { positionMs -> sourceId()?.let { actions.value.onSeek(it, positionMs) } },
                )
            }
        }
    }
}

/** Draws [block] only below [top]; no clip at all when [top] is negative infinity. */
private inline fun DrawScope.clipBelow(top: Float, block: DrawScope.() -> Unit) {
    if (top == Float.NEGATIVE_INFINITY) {
        block()
    } else {
        // The sides and bottom stay open so the glow can spill past the scene's own bounds.
        clipRect(left = -EDGE_BLEED, top = top, right = size.width + EDGE_BLEED, bottom = size.height + EDGE_BLEED, block = block)
    }
}

/**
 * Watches every touch on its way down to the body, the buttons, the seek bar and the bubbles,
 * without consuming anything, and reports when the first finger lands and the last one leaves.
 */
private fun Modifier.touchReports(actions: State<IslandSceneActions>): Modifier = pointerInput(Unit) {
    var touching = false
    try {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val down = event.changes.any { it.pressed }
                if (down != touching) {
                    touching = down
                    actions.value.onInteraction(down)
                }
            }
        }
    } finally {
        // The scene went away with a finger still down: nobody will see it lift.
        if (touching) actions.value.onInteraction(false)
    }
}

/**
 * One gesture, one callback: a tap, a hold, or a swipe in one of four directions. The first
 * that qualifies wins and the rest of the touch is ignored.
 *
 * While [deliberateSideways] is true a sideways swipe hides the only activity there is, so it
 * has to be meant: a longer travel or a fling (see [SwipeRules]). Until then the finger is still
 * free to turn the gesture into a pull down, and lifting it early does nothing at all.
 */
private fun Modifier.islandGestures(
    pressed: MutableState<Boolean>,
    actions: State<IslandSceneActions>,
    deliberateSideways: State<Boolean>,
): Modifier = pointerInput(Unit) {
    val rules = SwipeRules(
        swipeX = SwipeRules.SWIPE_X_DP.dp.toPx(),
        swipeY = SwipeRules.SWIPE_Y_DP.dp.toPx(),
        deliberateX = SwipeRules.DELIBERATE_X_DP.dp.toPx(),
        flingX = SwipeRules.FLING_X_DP_PER_S.dp.toPx(),
    )
    awaitEachGesture {
        val down = awaitFirstDown()
        pressed.value = true
        val deliberate = deliberateSideways.value
        val velocity = VelocityTracker().apply { addPointerInputChange(down) }
        val longPressAt = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
        var lastUptime = down.uptimeMillis
        var moved = false
        try {
            while (true) {
                // Once the finger has travelled, holding still is no longer a touch and hold.
                val event = if (moved) {
                    awaitPointerEvent()
                } else {
                    withTimeoutOrNull((longPressAt - lastUptime).coerceAtLeast(1L)) { awaitPointerEvent() }
                }
                if (event == null) {
                    actions.value.onLongPress()
                    break
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                lastUptime = change.uptimeMillis
                velocity.addPointerInputChange(change)
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (!change.pressed) {
                    change.consume()
                    val fling = rules.onLift(dx, dy, velocity.calculateVelocity().x, deliberate)
                    when {
                        fling != null -> actions.value.onSwipe(fling)
                        rules.isTap(dx, dy) -> actions.value.onTap()
                    }
                    break
                }
                val swipe = rules.onMove(dx, dy, deliberate)
                if (swipe != null) {
                    change.consume()
                    actions.value.onSwipe(swipe)
                    break
                }
                if (!rules.isTap(dx, dy)) moved = true
            }
        } finally {
            pressed.value = false
        }
    }
}

private fun Modifier.restoreSemantics(actions: State<IslandSceneActions>): Modifier = semantics {
    contentDescription = "Hidden by you"
    role = Role.Button
    onClick("Bring back hidden") {
        actions.value.onTap()
        true
    }
}

private fun Modifier.islandSemantics(
    stage: Stage,
    snapshot: IslandSnapshot,
    settings: IslandSettings,
    actions: State<IslandSceneActions>,
): Modifier = semantics {
    val content = stage.content
    contentDescription = listOfNotNull(content.title, content.subtitle?.takeIf { it.isNotBlank() }).joinToString(", ")
    role = Role.Button
    val several = snapshot.eligibleCount > 1
    val switch = CustomAccessibilityAction("Switch activity") {
        actions.value.onSwipe(IslandSwipe.LEFT)
        true
    }
    when (stage.family) {
        StageFamily.COMPACT -> {
            stateDescription = "Compact"
            val tapExpands = settings.tapAction == IslandTapAction.EXPAND
            onClick(if (tapExpands) "Expand" else "Open") {
                actions.value.onTap()
                true
            }
            onLongClick(if (tapExpands) "Open" else "Expand") {
                actions.value.onLongPress()
                true
            }
            customActions = listOfNotNull(
                CustomAccessibilityAction("Expand") {
                    actions.value.onSwipe(IslandSwipe.DOWN)
                    true
                },
                switch.takeIf { several },
                CustomAccessibilityAction("Hide") {
                    actions.value.onSwipe(IslandSwipe.UP)
                    true
                },
            )
        }

        StageFamily.EXPANDED -> {
            stateDescription = "Expanded"
            onClick(if (content.canOpen) "Open" else null) {
                actions.value.onTap()
                true
            }
            customActions = listOfNotNull(
                CustomAccessibilityAction("Collapse") {
                    actions.value.onSwipe(IslandSwipe.UP)
                    true
                },
                switch.takeIf { several },
            )
        }

        StageFamily.ALERT -> {
            stateDescription = "Pop up"
            onClick(if (stage.sourceId != null) "Open" else "Dismiss") {
                actions.value.onTap()
                true
            }
            customActions = listOf(
                CustomAccessibilityAction("Dismiss") {
                    actions.value.onSwipe(IslandSwipe.UP)
                    true
                },
            )
        }
    }
}
