package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandLog
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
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
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.core.IslandTapAction
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandReach
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.geometry.StatusSlots
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.RestingClock
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.roundToInt

/** Gestures reported by the scene. Called on the main thread. */
interface IslandSceneActions {
    fun onTap()
    fun onLongPress()
    fun onBubbleTap(sourceId: String)

    /** A touch on the clock's bubble of the phone's status bar, or on what the resting pill has left of the camera. */
    fun onClockTap() {
        onSwipe(IslandSwipe.DOWN)
    }

    /** The same on the battery's bubble. */
    fun onStatusTap() {
        onSwipe(IslandSwipe.DOWN)
    }

    /**
     * A swipe that is complete. Down and up arrive when the finger lifts after a drag the body
     * followed; sideways on a pill or a card arrives as soon as the finger has gone far enough.
     *
     * Returns false when the host dropped the swipe, because what the finger landed on is no
     * longer what is showing. The body then springs back at once and waits for nothing.
     */
    fun onSwipe(direction: IslandSwipe): Boolean
    fun onAction(sourceId: String, actionId: String)
    fun onSeek(sourceId: String, positionMs: Long)

    /**
     * A finger set the level of an activity to [value]: the volume of a speaker being cast to,
     * the brightness of the flashlight. It arrives while the finger moves, once for each step.
     */
    fun onLevel(sourceId: String, value: Int) {}

    /** A switch of the status card was held, or the one whose controls are open was tapped: they open or fold away. */
    fun onHold(sourceId: String, actionId: String) {}

    /** A finger set a slider of the open controls to [value], once for each step like [onLevel]. */
    fun onSlider(sourceId: String, sliderId: String, value: Int) {}

    /**
     * An answer to a pulled open message is to be sent: [text] goes through the reply button
     * [actionId] of [sourceId]. [fromChoice] is true for a ready answer sent as it was offered
     * and false for one typed into the reply field.
     */
    fun onReply(sourceId: String, actionId: String, text: String, fromChoice: Boolean) {}

    /**
     * The reply field changed, or has just opened, and holds something ([hasText]) or nothing.
     * It arrives for every key. A host never learns what the field holds.
     */
    fun onReplyTyping(hasText: Boolean) {}

    /** The close button of the reply field was pressed: back to the buttons. */
    fun onReplyClose() {}

    /** Open the app behind what is showing. Only a screen reader's "Open" action asks for this directly. */
    fun onOpen() {}

    /**
     * A finger went down anywhere on the scene ([touching] true) or the last one lifted or was
     * cancelled (false), whatever gesture it becomes. The landing is reported before anything
     * else, and the lift after the tap, swipe or button press it completed, so a host can keep
     * what is showing from closing or changing until the gesture has landed on it.
     */
    fun onInteraction(touching: Boolean) {}

    /**
     * A finger landed inside the scene but on nothing: not the body, not a bubble. A host whose
     * window is larger than what it shows treats this as a touch outside the Island.
     */
    fun onOutside() {}

    /** The finger dragged the body past the point where letting go completes the gesture: time for a tick. */
    fun onDragCommit() {}

    /**
     * A finger landed on the body and may drag it anywhere inside [bounds], in display pixels,
     * before it lifts. Reported before the body moves, so a host whose window hugs the Island
     * can make room first. Null once the finger has lifted and the body is on its way to rest.
     */
    fun onReach(bounds: RectPx?) {}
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
 *
 * The body follows the finger. [reach] says where a drag can take it: pulled down it grows
 * towards [IslandReach.opened]; pushed up it shrinks towards [IslandReach.closed] or, without
 * one, towards [home]. From the point where letting go would complete the drag the body already
 * shows what it is turning into, and goes back to what it was if the finger takes the drag back.
 * Which movement means what is decided by [IslandGesture].
 *
 * @param touchOrigin the display position of the host window for the touch being delivered right
 * now. A window that is being moved can be a frame ahead of or behind [origin]; a host that moves
 * its window under a finger passes this so a drag is measured on the display, not in the window.
 * @param status what the phone's status bar says, shown where [target] has [IslandLayout.status].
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
    reach: IslandReach = IslandReach.None,
    touchOrigin: (() -> Offset)? = null,
    onSettled: (IslandLayout) -> Unit = {},
    status: BarFacts? = null,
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
        LocalMotion provides settings.motion,
        LocalBarTime provides status?.time.orEmpty(),
        // Leading and trailing are physical sides of the camera, not reading directions.
        LocalLayoutDirection provides LayoutDirection.Ltr,
    ) {
        SceneRoot(snapshot, target, home, settings, origin, locked, actions, modifier, reach, touchOrigin, onSettled, status)
    }
}

/** What a touch on the body needs to know about it, worked out afresh for every composition. */
private class GestureModel(
    /**
     * Which thing this is: [Stage.key] for an activity or a pop up. A touch belongs to the thing
     * it landed on, and is called off when another key shows up under the finger.
     */
    val key: String,
    val context: GestureContext,
    /** The shape a pull down grows towards, or null when it leads nowhere. */
    val opened: BodyShape?,
    /** The shape a swipe up shrinks towards. */
    val closed: BodyShape,
    /** True when a swipe up takes what is showing away rather than closing it. */
    val leaving: Boolean,
    /** How far past the body a touch still counts as on it, sideways and up or down. */
    val hitSlop: Offset,
    /** Everything [opened] and [closed] cover, bubbles included. */
    val reach: RectPx,
    /** Where the body comes to rest. It can still be on its way there when a finger lands. */
    val target: RectPx,
    /** The bubbles beside the body, which answer their own taps. */
    val bubbles: List<RectPx>,
    /** The clock and the battery beside the body, each a [GestureSurface.STATUS_BAR] of its own. */
    val status: StatusSlots? = null,
    /** What parts the left side of the resting pill from the other: [IslandLayout.middle]. */
    val middle: Float = target.centerX,
)

/** What the body showed at the last composition, to tell a card that has just opened from one that was there. */
private class ShownBefore(var stage: Stage? = null, var opened: Boolean = false, var resting: Boolean = false)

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
    reach: IslandReach,
    touchOrigin: (() -> Offset)?,
    onSettled: (IslandLayout) -> Unit,
    status: BarFacts?,
) {
    val stage = resolveStage(snapshot, target, locked)
    val showing = stage != null
    // At rest and still answering: the pill that stands in for what was swiped away, or the
    // camera with a glance to pull open, drawn or not.
    val resting = !showing && IslandLayouts.restsAnswering(snapshot, target, reach)
    val restoring = resting && snapshot.idleBecauseHidden
    val bar = resting && target.status != null
    val goal = when {
        showing -> BodyGoal.of(target, presence = 1f)
        // Everything was swiped away: the resting pill stays up as the place to pull it back from.
        restoring -> BodyGoal.of(target, presence = 1f)
        // Nothing to show: rest around the camera, or shrink into it and let go.
        else -> BodyGoal.of(home, presence = if (home.visible) 1f else 0f)
    }
    val motion = remember { BodyMotion(BodyGoal.of(home, presence = if (home.visible) 1f else 0f)) }
    val guard = remember { TapGuard() }
    val reduceMotion = settings.motion.calm
    val currentReduceMotion by rememberUpdatedState(reduceMotion)
    val currentOnSettled by rememberUpdatedState(onSettled)
    val overshootPx = with(LocalDensity.current) { 2.5.dp.toPx() }
    // Every touch that ends settles again, moved or not: the host made room for it and wants it back.
    LaunchedEffect(goal, target, motion.dragging, motion.releases) {
        // The finger has the body. It is handed back, and settles, when the finger lifts.
        if (motion.dragging) return@LaunchedEffect
        motion.awaitGoal()
        motion.animateTo(goal, currentReduceMotion, overshootPx)
        guard.onSettled(SystemClock.uptimeMillis())
        currentOnSettled(target)
    }

    // A card that opens by any route, a tap or a screen reader included, is guarded like one that
    // was pulled open: the second tap of a double tap must not land on the button that arrives
    // under the finger. This runs before the effect above gets to report the body at rest.
    val opened = snapshot.alertOpened
    val before = remember { ShownBefore() }
    SideEffect {
        if (opensIntoCard(before.stage, before.opened, stage, opened, before.resting)) guard.onExpanding(SystemClock.uptimeMillis())
        before.stage = stage
        before.opened = opened
        before.resting = resting
    }

    // What a drag is turning the body into, shown from the moment letting go would complete it.
    val preview = remember { mutableStateOf<DragKind?>(null) }
    LaunchedEffect(stage?.key, stage?.layout) { preview.value = null }
    LaunchedEffect(preview.value, motion.dragging) {
        // A drag that was let go but changed nothing after all must not leave its preview behind.
        if (preview.value != null && !motion.dragging) {
            delay(PREVIEW_LINGER_MS)
            preview.value = null
        }
    }
    val ahead = when (preview.value) {
        DragKind.PULL -> reach.opened
        DragKind.PUSH -> reach.closed
        else -> null
    }
    val shownStage = ahead?.let { resolveStage(it.snapshot, it.layout, locked) } ?: stage
    val shownLayout = ahead?.layout ?: target

    val rules = GestureRules.of(LocalDensity.current.density)
    val model = when {
        stage != null -> gestureModel(stage, snapshot, target, home, reach, rules)
        resting -> restModel(target, reach, rules, bar)
        else -> null
    }

    val currentActions = rememberUpdatedState(actions)
    val currentStage = rememberUpdatedState(shownStage)
    val currentModel = rememberUpdatedState(model)
    val currentOrigin = rememberUpdatedState(touchOrigin ?: { origin })
    val pressed = remember { mutableStateOf(false) }
    val room = remember { DragRoom() }
    // The thing under a finger ended or was replaced: a call hung up, a timer was cancelled. The
    // drag was for what is gone, so the body lets go of the finger at once and springs to where
    // the new thing rests, and the room the host made for the drag is given back in the same
    // moment, even under a finger that never moves again. The touch itself hears of it at its
    // next event and completes nothing.
    LaunchedEffect(model?.key) {
        pressed.value = false
        room.giveBack(currentActions.value)
        if (motion.dragging) {
            IslandLog.log("gesture", "drag let go: what was under the finger changed")
            preview.value = null
            motion.release(committed = false)
        }
    }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed.value && (showing || bar)) 0.97f else 1f,
        animationSpec = if (reduceMotion) tween(120) else spring(dampingRatio = 0.55f, stiffness = 600f),
        label = "press",
    )

    // Beside a side camera a pop up is not a card: the capsule swells once as it takes the icon.
    val pulse = remember { Animatable(1f) }
    val pulseFor = slimPulseKey(snapshot, target)
    LaunchedEffect(pulseFor, reduceMotion) {
        if (pulseFor == null || reduceMotion) {
            pulse.snapTo(1f)
        } else {
            pulse.animateTo(SLIM_PULSE_SCALE, tween(SLIM_PULSE_UP_MS))
            pulse.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 260f))
        }
    }

    var lastAccent by remember { mutableStateOf(Color.White) }
    val stageAccent = shownStage?.let { Color(it.content.accent) }
    SideEffect { if (stageAccent != null) lastAccent = stageAccent }
    val accent by animateColorAsState(stageAccent ?: lastAccent, tween(if (reduceMotion) 160 else 320), label = "accent")
    val glow by animateFloatAsState(
        // A still Island has a plain hairline, whatever the glow switch says.
        targetValue = if (showing && settings.accentGlow && !settings.motion.still) 1f else 0f,
        animationSpec = tween(if (reduceMotion) 160 else 280),
        label = "glow",
    )

    val bodyPath = remember { Path() }
    val edgePath = remember { Path() }
    Box(
        modifier
            .fillMaxSize()
            .touchReports(currentActions)
            .islandGestures(rules, motion, guard, pressed, preview, room, currentModel, currentActions, currentOrigin),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = motion.presence.coerceIn(0f, 1f)
                    scaleX = pressScale * pulse.value
                    scaleY = pressScale * pulse.value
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
            // What a screen reader finds: one node that tracks the body exactly. Touches are
            // read one level up, by islandGestures, where no press scale bends their positions.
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
                        when {
                            stage != null -> Modifier
                                .islandSemantics(stage, snapshot, settings, reach.opened != null, currentActions)
                                .focusable()
                            bar -> Modifier.statusBarSemantics(status.takeIf { target.status?.resting is RestingClock }, reach.opened != null, currentActions)
                            // The camera area stands in for what the user swiped away: a pull
                            // down or a tap on it brings it back.
                            restoring -> Modifier.restoreSemantics(currentActions)
                            // Nothing is live: a pull down on the camera opens the glance.
                            resting -> Modifier.glanceSemantics(currentActions)
                            else -> Modifier
                        },
                    ),
            )
            StageHost(shownStage, origin, reduceMotion, currentStage, currentActions, guard)
            RestingStatus(shownLayout, status, origin)
        }
        // Where the phone can draw it, a bubble comes out of the body like a drop and goes back the same way.
        val liquid = remember(motion) { LiquidBody({ motion.shape() }, { motion.presence }) }
        val merging = liquid.takeIf { LiquidMerge.wanted(settings.liquidMerge, reduceMotion) }
        BubbleLayer(
            snapshot,
            target,
            origin,
            showing,
            locked,
            merging,
        ) { id -> currentActions.value.onBubbleTap(id) }
        StatusCapsules(
            shownLayout.takeIf { it.visible }?.status,
            status,
            target.pill.centerX,
            origin,
            merging,
            onClock = { currentActions.value.onClockTap() },
            onStatus = { currentActions.value.onStatusTap() },
        )
    }
}

/** How far the slim capsule swells for a pop up, and how long the way up takes. */
internal const val SLIM_PULSE_SCALE = 1.08f
private const val SLIM_PULSE_UP_MS = 140

/**
 * The pop up the slim capsule pulses for, or null when it does not pulse: once for each pop up,
 * and only beside a side camera, where the pop up has no card of its own to arrive in.
 */
internal fun slimPulseKey(snapshot: IslandSnapshot, target: IslandLayout): String? =
    snapshot.alert?.id?.takeIf { target.isVertical && target.visible && snapshot.presentation == IslandPresentation.ALERT }

/** The [GestureModel.key] of the Island at rest, see [GestureSurface.REST]. */
private const val REST_KEY = "REST"

/**
 * The Island at rest. A pull down either brings back what was hidden, with nothing to grow
 * towards, or grows the body out of the camera into the glance; a hold does the same as that
 * pull. Nothing closes or switches.
 */
private fun restModel(target: IslandLayout, reach: IslandReach, rules: GestureRules, bar: Boolean): GestureModel {
    val density = target.density
    val opened = reach.opened?.layout
    val pullTravel = opened?.let { max(it.pill.bottom - target.pill.bottom, GestureRules.MIN_PULL_TRAVEL_DP * density) } ?: 0f
    val bounds = opened?.bounds?.union(target.bounds) ?: target.bounds
    return GestureModel(
        middle = target.middle,
        key = REST_KEY,
        context = GestureContext(if (bar) GestureSurface.STATUS_BAR else GestureSurface.REST, pullTravel = pullTravel, holdOpens = opened != null),
        opened = opened?.let(BodyShape::of),
        closed = BodyShape.of(target),
        leaving = false,
        hitSlop = target.touchSlop(),
        // Room for what a pull opens, and for the band under it.
        reach = bounds.copy(bottom = bounds.bottom + rules.band),
        target = target.pill,
        bubbles = target.bubbles,
        status = target.status,
    )
}

/** How long what a drag was turning the body into stays up after the finger lifts, waiting for the real thing. */
private const val PREVIEW_LINGER_MS = 500L

/**
 * The slim capsule is narrow and tall, so its touch target reaches [GestureRules.HIT_SLOP_DP]
 * past it and is at least [GestureRules.MIN_TARGET_DP] wide.
 */
internal fun slimHitSlop(pill: RectPx, density: Float): Offset {
    val slop = GestureRules.HIT_SLOP_DP * density
    return Offset(max(slop, (GestureRules.MIN_TARGET_DP * density - pill.width) / 2f), slop)
}

private fun gestureModel(
    stage: Stage,
    snapshot: IslandSnapshot,
    target: IslandLayout,
    home: IslandLayout,
    reach: IslandReach,
    rules: GestureRules,
): GestureModel {
    val density = target.density
    if (target.isVertical) {
        // One shape, one gesture: nothing opens, nothing closes, nothing follows the finger.
        return GestureModel(
            key = stage.key,
            context = GestureContext(GestureSurface.SLIM),
            opened = null,
            closed = BodyShape.of(target),
            leaving = false,
            hitSlop = target.touchSlop(),
            reach = target.bounds,
            target = target.pill,
            bubbles = emptyList(),
        )
    }
    val surface = when (stage.family) {
        StageFamily.COMPACT -> GestureSurface.PILL
        StageFamily.EXPANDED -> GestureSurface.CARD
        StageFamily.ALERT -> GestureSurface.POP_UP
    }
    val opened = reach.opened?.layout
    val closed = reach.closed?.layout ?: home
    // The finger moves the bottom edge: that edge's travel is the length of the gesture.
    val pullTravel = opened?.let { max(it.pill.bottom - target.pill.bottom, GestureRules.MIN_PULL_TRAVEL_DP * density) } ?: 0f
    val pushTravel = max(target.pill.bottom - closed.pill.bottom, GestureRules.MIN_PUSH_TRAVEL_DP * density)
    val card = surface != GestureSurface.PILL && !stage.isWing
    val bounds = listOfNotNull(opened?.bounds, reach.closed?.layout?.bounds).fold(target.bounds) { acc, rect -> acc.union(rect) }
    return GestureModel(
        key = stage.key,
        context = GestureContext(
            surface = surface,
            pullTravel = pullTravel,
            pushTravel = pushTravel,
            loneActivity = surface == GestureSurface.PILL && snapshot.eligibleCount <= 1,
            // A hold opens what a pull opens. Where a pull leads nowhere, so does a hold.
            holdOpens = opened != null && surface != GestureSurface.CARD,
        ),
        opened = opened?.let(BodyShape::of),
        closed = BodyShape.of(closed),
        leaving = reach.closed == null,
        hitSlop = if (card) Offset.Zero else target.touchSlop(),
        reach = bounds.let { if (surface == GestureSurface.POP_UP) it.inset(-rules.maxSlide, 0f) else it }
            .let { it.copy(bottom = it.bottom + rules.band) },
        target = target.pill,
        bubbles = target.bubbles,
        status = target.status,
    )
}

/** Swaps what the body shows, fading and settling the new content in as the body arrives. */
@Composable
private fun StageHost(
    stage: Stage?,
    origin: Offset,
    reduceMotion: Boolean,
    currentStage: State<Stage?>,
    actions: State<IslandSceneActions>,
    guard: TapGuard,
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
            // A card that has just opened under a finger ignores that finger's last moments.
            fun sourceId(): String? = (currentStage.value?.takeIf { it.key == shown.key }?.sourceId ?: shown.sourceId)
                .takeIf { guard.allows(SystemClock.uptimeMillis()) }
            when {
                shown.layout.isVertical -> SlimContent(shown, origin)
                shown.family == StageFamily.COMPACT -> CompactContent(shown, origin) { id -> actions.value.onBubbleTap(id) }
                shown.isWing -> WingContent(shown, origin) { actionId -> sourceId()?.let { actions.value.onAction(it, actionId) } }
                else -> CardContent(
                    stage = shown,
                    origin = origin,
                    onAction = { actionId -> sourceId()?.let { actions.value.onAction(it, actionId) } },
                    onSeek = { positionMs -> sourceId()?.let { actions.value.onSeek(it, positionMs) } },
                    onLevel = { value -> sourceId()?.let { actions.value.onLevel(it, value) } },
                    onHold = { actionId -> sourceId()?.let { actions.value.onHold(it, actionId) } },
                    onSlider = { sliderId, value -> sourceId()?.let { actions.value.onSlider(it, sliderId, value) } },
                    onReply = { actionId, text, fromChoice -> sourceId()?.let { actions.value.onReply(it, actionId, text, fromChoice) } },
                    onReplyTyping = { hasText -> actions.value.onReplyTyping(hasText) },
                    onReplyClose = { actions.value.onReplyClose() },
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
 *
 * The landing is reported on the way down, before anything has seen the touch. The lift is
 * reported on the final pass of the same event, after the body, the buttons and the bubbles
 * have acted on it: the host lets waiting things through when it hears the lift, and the tap or
 * swipe that the lift completes has to land on what was under the finger, not on those.
 */
private fun Modifier.touchReports(actions: State<IslandSceneActions>): Modifier = pointerInput(Unit) {
    var touching = false
    try {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val down = event.changes.any { it.pressed }
                if (down == touching) continue
                // The same event again, once everything else has had it.
                if (!down) awaitPointerEvent(PointerEventPass.Final)
                touching = down
                actions.value.onInteraction(down)
            }
        }
    } finally {
        // The scene went away with a finger still down: nobody will see it lift.
        if (touching) actions.value.onInteraction(false)
    }
}

/**
 * Reads every touch that lands on the body and lets [IslandGesture] decide what it is. The body
 * follows a drag from its first pixel; a tap, a hold or a swipe is reported once, when it is
 * certain. It sits on the scene's root, above nothing and around everything, so that:
 *
 * - positions are not bent by the press scale of the layer the body is drawn in;
 * - a drag may start on a button. Buttons see the touch first and keep their taps, but a finger
 *   that travels takes the whole card with it, and consuming the movement cancels the button's
 *   press. A touch a button owns is never a tap, a hold or a sideways swipe of the card itself;
 * - a touch that lands outside the body, slop included, is left alone. One that lands on
 *   nothing at all, neither a bubble nor where the body is heading, is reported as outside.
 *
 * Positions are taken on the display ([origin] plus the position in the window), because the
 * host may move or grow its window while the finger is down.
 */
private fun Modifier.islandGestures(
    rules: GestureRules,
    motion: BodyMotion,
    guard: TapGuard,
    pressed: MutableState<Boolean>,
    preview: MutableState<DragKind?>,
    room: DragRoom,
    model: State<GestureModel?>,
    actions: State<IslandSceneActions>,
    origin: State<() -> Offset>,
): Modifier = pointerInput(rules) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val touched = model.value ?: return@awaitEachGesture
        val downAt = down.position + origin.value()
        val from = motion.shape()
        val bubble = touched.status?.bubbleAt(downAt.x, downAt.y, touched.hitSlop.y)
        val place = touchPlace(downAt.x, downAt.y, from.rect, touched.target, touched.bubbles, touched.hitSlop.x, touched.hitSlop.y)
        if (bubble == null && place != TouchPlace.BODY) {
            IslandLog.log("gesture", "touch landed $place at ${downAt.x.toInt()},${downAt.y.toInt()}, not the body's")
            if (place == TouchPlace.OUTSIDE) actions.value.onOutside()
            return@awaitEachGesture
        }
        // Something above, a button or the seek bar, has taken the press for itself.
        val owned = !down.isConsumed
        val context = if (bubble == null) touched.context else GestureContext(GestureSurface.STATUS_BAR, holdOpens = true)
        val gesture = IslandGesture(rules, context)
        val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, downAt) }
        val holdAt = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
        var lastUptime = down.uptimeMillis
        var committed = false
        var reaching = false
        // The debug log hears where a touch starts, which way it goes and how it ends. Never each move.
        var dragLogged = false
        var ending = "left unfinished"
        var endLogged = false
        // Said before the gesture acts, so the report reads in the order things happened.
        fun logEnd() {
            if (endLogged) return
            endLogged = true
            IslandLog.log("gesture", "end $ending")
        }
        IslandLog.log(
            "gesture",
            "start on ${context.surface}${bubble?.let { " bubble=$it" }.orEmpty()} at ${downAt.x.toInt()},${downAt.y.toInt()} ownedByBody=$owned " +
                "pullTravel=${context.pullTravel.toInt()} pushTravel=${context.pushTravel.toInt()} " +
                "lone=${context.loneActivity} holdOpens=${context.holdOpens}",
        )
        // Room for the drag is asked for as the finger lands, before it can have moved the body.
        // A press on a button only asks once it turns into a drag after all.
        fun reach() {
            if (reaching) return
            reaching = true
            room.ask(actions.value, from.rect.union(touched.reach))
        }
        val tapOnly = context.surface == GestureSurface.SLIM
        pressed.value = owned && bubble == null
        val onBar = context.surface == GestureSurface.STATUS_BAR
        // Every touch that starts on a bubble or on the left side of the resting pill opens
        // that one's card, whichever way it goes on. Null anywhere else.
        val opensCard: (() -> Unit)? = when {
            bubble == StatusBubble.CLOCK || (bubble == null && onBar && downAt.x < touched.middle) -> ({ actions.value.onClockTap() })
            bubble == StatusBubble.BATTERY -> ({ actions.value.onStatusTap() })
            else -> null
        }
        // What is never dragged needs no room.
        if (owned && !tapOnly && !onBar) reach()
        try {
            while (true) {
                val event = if (owned && gesture.canHold) {
                    withTimeoutOrNull((holdAt - lastUptime).coerceAtLeast(1L)) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
                // Never act on a thing the finger did not land on: see GestureModel.key.
                if (model.value?.key != touched.key) {
                    gesture.onCancel()
                    ending = "cancel: what was under the finger changed, now ${model.value?.context?.surface ?: "nothing"}"
                    event?.changes?.forEach { if (it.id == down.id) it.consume() }
                    break
                }
                if (event == null) {
                    val held = gesture.onHold()
                    ending = if (held) "commit: touch and hold" else "hold timed out, not a hold here"
                    logEnd()
                    if (held) {
                        if (bubble == null && touched.opened != null) guard.onExpanding(SystemClock.uptimeMillis())
                        if (opensCard != null) opensCard() else actions.value.onLongPress()
                    }
                    break
                }
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    ending = "cancel: the finger left the event stream"
                    break
                }
                if (onBar && change.isConsumed) {
                    val at = change.position + origin.value() - downAt
                    val pulled = gesture.wasPull(at.x, at.y)
                    gesture.onCancel()
                    ending = "${if (pulled) "commit: pull" else "cancel"}, the system took the touch, dx=${at.x.toInt()} dy=${at.y.toInt()}"
                    if (pulled) { if (opensCard != null) opensCard() else actions.value.onSwipe(IslandSwipe.DOWN) }
                    break
                }
                // The seek bar took the drag, or a button took the tap.
                if (change.isConsumed && gesture.drag == null) {
                    ending = "handed over: a button or the seek bar took the touch"
                    break
                }
                lastUptime = change.uptimeMillis
                val at = change.position + origin.value()
                velocity.addPosition(change.uptimeMillis, at)
                val dx = at.x - downAt.x
                val dy = at.y - downAt.y
                // A lift that arrives already consumed is no lift: the system took the touch
                // away (screen off, a system gesture, the window made untouchable). A drag that
                // was past its commit point springs back like any other; nothing is completed.
                if (!change.pressed && change.isConsumed) {
                    gesture.onCancel()
                    ending = "cancel: the system took the touch, dx=${dx.toInt()} dy=${dy.toInt()}"
                    break
                }
                if (!change.pressed) {
                    val speed = velocity.calculateVelocity()
                    val wasArmed = gesture.drag?.armed == true
                    val end = gesture.onLift(dx, dy, speed.x, speed.y)
                    val allowed = end != GestureEnd.Tap || (owned && guard.allows(SystemClock.uptimeMillis()))
                    ending = when {
                        end is GestureEnd.Swipe -> "commit: swipe ${end.direction}"
                        end == GestureEnd.Tap && allowed -> "commit: tap"
                        end == GestureEnd.Tap && !owned -> "tap left to the button under it"
                        end == GestureEnd.Tap -> "cancel: tap refused, the card had only just opened"
                        else -> "cancel: sprang back"
                    } + " dx=${dx.toInt()} dy=${dy.toInt()} vx=${speed.x.toInt()} vy=${speed.y.toInt()} px/s armed=$wasArmed " +
                        "after=${change.uptimeMillis - down.uptimeMillis}ms"
                    logEnd()
                    when (end) {
                        GestureEnd.Tap -> if (allowed) {
                            change.consume()
                            // The slim capsule has nothing to expand into: its tap opens the app.
                            when {
                                tapOnly -> actions.value.onOpen()
                                opensCard != null -> opensCard()
                                // A tap on the rest of the status bar asks for the same as a pull: the Island opens.
                                onBar -> actions.value.onSwipe(IslandSwipe.DOWN)
                                else -> actions.value.onTap()
                            }
                        }
                        is GestureEnd.Swipe -> {
                            change.consume()
                            // A swipe the host drops changes nothing: no goal is on its way,
                            // so the body is not left waiting for one behind a preview.
                            // The part of the status bar the finger came down on says which card.
                            committed = if (opensCard != null) false.also { opensCard() } else actions.value.onSwipe(end.direction)
                            if (opensCard != null) {
                                IslandLog.log("gesture", "swipe ${end.direction} on ${bubble ?: "the left of the pill"} opens its card")
                            } else if (!committed) {
                                IslandLog.log("gesture", "swipe ${end.direction} dropped by the host, springing back")
                            } else if (end.direction == IslandSwipe.DOWN && touched.opened != null) {
                                guard.onExpanding(SystemClock.uptimeMillis())
                                preview.value = DragKind.PULL
                            }
                        }
                        GestureEnd.None -> if (motion.dragging) change.consume()
                    }
                    break
                }
                val step = gesture.onMove(dx, dy)
                if (step.tick) actions.value.onDragCommit()
                gesture.drag?.let { drag ->
                    if (!dragLogged) {
                        dragLogged = true
                        IslandLog.log("gesture", "axis chosen ${drag.kind} at dx=${dx.toInt()} dy=${dy.toInt()} slop=${rules.slop.toInt()}")
                    }
                    change.consume()
                    reach()
                    pressed.value = false
                    motion.dragTo(from.dragged(drag, touched.opened, touched.closed, touched.leaving, rules.commitFraction))
                    preview.value = drag.kind.takeIf { drag.armed }
                }
                if (step.swipe != null) {
                    // Sideways across a button is left to the button.
                    ending = (if (owned) "commit: swipe ${step.swipe} with the finger still down" else "sideways left to the button under it") +
                        " dx=${dx.toInt()} dy=${dy.toInt()}"
                    logEnd()
                    if (owned) {
                        change.consume()
                        if (opensCard != null) opensCard() else actions.value.onSwipe(step.swipe)
                    }
                    break
                }
            }
        } finally {
            pressed.value = false
            // A completed drag keeps what it showed until the real thing arrives in its place.
            if (!committed) preview.value = null
            motion.release(committed)
            logEnd()
            room.giveBack(actions.value)
        }
    }
}

/**
 * The room a host made for a drag, asked for when a finger lands on the body. It is given back
 * exactly once, by whichever comes first: the touch ending, or the thing under it going away.
 */
private class DragRoom {
    private var held = false

    fun ask(actions: IslandSceneActions, bounds: RectPx) {
        held = true
        actions.onReach(bounds)
    }

    fun giveBack(actions: IslandSceneActions) {
        if (!held) return
        held = false
        actions.onReach(null)
    }
}

/** The camera with nothing live: a screen reader finds the glance there, and opens it as a pull does. */
private fun Modifier.glanceSemantics(actions: State<IslandSceneActions>): Modifier = semantics {
    contentDescription = GLANCE_SPOKEN
    role = Role.Button
    onClick("Open the glance") {
        actions.value.onSwipe(IslandSwipe.DOWN)
        true
    }
}

/** What a screen reader calls the camera with a glance to open. */
internal const val GLANCE_SPOKEN = "Glance: date, next event and batteries"

/**
 * The resting pill as the phone's status bar. Where it carries the clock and its extras it reads
 * them from [clock], which is null otherwise. The bubbles beside it say what they show.
 */
private fun Modifier.statusBarSemantics(clock: BarFacts?, card: Boolean, actions: State<IslandSceneActions>): Modifier = semantics {
    role = Role.Button
    if (clock != null) {
        contentDescription = listOf(startSpoken(clock), endSpoken(clock, clock.extras)).filter(String::isNotEmpty).joinToString(", ")
        onClick(clock.clockOpens()) {
            actions.value.onClockTap()
            true
        }
    } else {
        contentDescription = STATUS_BAR_SPOKEN
        onClick(if (card) OPEN_STATUS_CARD else "Open the Island") {
            actions.value.onSwipe(IslandSwipe.DOWN)
            true
        }
    }
    if (card) {
        onLongClick(OPEN_STATUS_CARD) {
            actions.value.onLongPress()
            true
        }
    }
}

internal const val STATUS_BAR_SPOKEN = "Status bar"
internal const val OPEN_STATUS_CARD = "Open the status card"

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
    canExpand: Boolean,
    actions: State<IslandSceneActions>,
): Modifier = semantics {
    val content = stage.content
    contentDescription = stageLabel(stage)
    role = Role.Button
    if (stage.layout.isVertical) {
        // The slim capsule does one thing, for a finger and for a screen reader alike.
        stateDescription = if (stage.stale) "Slim, $STALE_DESCRIPTION" else "Slim"
        onClick("Open") {
            actions.value.onOpen()
            true
        }
        return@semantics
    }
    // Every gesture has an action a screen reader can run: expand, collapse, dismiss, open, switch.
    fun action(label: String, run: IslandSceneActions.() -> Unit) = CustomAccessibilityAction(label) {
        actions.value.run()
        true
    }
    val expand = action("Expand") { onSwipe(IslandSwipe.DOWN) }.takeIf { canExpand }
    val open = action("Open") { onOpen() }
    val switch = action("Switch activity") { onSwipe(IslandSwipe.LEFT) }.takeIf { snapshot.eligibleCount > 1 }
    when (stage.family) {
        StageFamily.COMPACT -> {
            stateDescription = stageDescription(stage)
            onClick(if (settings.tapAction == IslandTapAction.EXPAND) "Expand" else "Open") {
                actions.value.onTap()
                true
            }
            onLongClick("Expand") {
                actions.value.onLongPress()
                true
            }
            customActions = listOfNotNull(expand, open.takeIf { content.canOpen }, switch, action("Hide") { onSwipe(IslandSwipe.UP) })
        }

        StageFamily.EXPANDED -> {
            stateDescription = stageDescription(stage)
            onClick(if (content.canOpen) "Open" else null) {
                actions.value.onTap()
                true
            }
            customActions = listOfNotNull(
                action("Collapse") { onSwipe(IslandSwipe.UP) },
                open.takeIf { content.canOpen },
                switch,
            )
        }

        StageFamily.ALERT -> {
            stateDescription = stageDescription(stage)
            // Read out as it appears, without moving focus. Pills and cards never are: a
            // countdown must not chatter, and an app's notification was announced by Android.
            if (stage.announce) liveRegion = LiveRegionMode.Polite
            onClick(if (stage.sourceId != null) "Open" else "Dismiss") {
                actions.value.onTap()
                true
            }
            if (expand != null) {
                onLongClick("Expand") {
                    actions.value.onLongPress()
                    true
                }
            }
            customActions = listOfNotNull(
                expand,
                open.takeIf { stage.sourceId != null },
                action("Dismiss") { onSwipe(IslandSwipe.UP) },
            )
        }
    }
}
