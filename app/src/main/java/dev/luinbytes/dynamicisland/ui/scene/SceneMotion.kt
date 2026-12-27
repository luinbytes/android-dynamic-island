package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where the body should come to rest. */
internal data class BodyGoal(
    val rect: RectPx,
    val topRadius: Float,
    val bottomRadius: Float,
    /** 0 when the Island is away, 1 when it is on screen. */
    val presence: Float,
) {
    companion object {
        fun of(layout: IslandLayout, presence: Float) =
            BodyGoal(layout.pill, layout.topRadiusPx, layout.bottomRadiusPx, presence)
    }
}

/** The body as a finger holds it: where it is, how round, and how much of it is there. */
internal data class BodyShape(
    val rect: RectPx,
    val topRadius: Float,
    val bottomRadius: Float,
    val alpha: Float = 1f,
) {
    /**
     * This shape, taken where [drag] has got to. A pull grows it towards [opened], or only
     * stretches it when there is nothing to open. A push shrinks it towards [closed], fading when
     * [leaving] because the swipe takes it away rather than closing it. A slide moves it sideways.
     *
     * The bottom edge is what the finger moves, so the height follows the drag all the way. The
     * width is the wider of the two shapes for as long as the wider content is showing: a pull
     * is at full width by the [commit] point, where the card's content appears, and a push only
     * starts to narrow from there, where it gives way to the pill's. Content is then only ever
     * cut off at the bottom, where the finger is, and never at the sides.
     */
    fun dragged(drag: Drag, opened: BodyShape?, closed: BodyShape, leaving: Boolean, commit: Float): BodyShape = when (drag.kind) {
        DragKind.PULL -> {
            val across = if (commit > 0f) min(drag.progress / commit, 1f) else 1f
            val grown = if (opened != null) towards(opened, across, drag.progress) else this
            grown.copy(rect = grown.rect.copy(bottom = grown.rect.bottom + drag.stretch))
        }
        DragKind.PUSH -> {
            val across = if (commit < 1f) max((drag.progress - commit) / (1f - commit), 0f) else 0f
            towards(closed, across, drag.progress).copy(alpha = if (leaving) 1f - LEAVING_FADE * drag.progress else 1f)
        }
        DragKind.SLIDE -> copy(rect = rect.offset(drag.stretch, 0f), alpha = 1f - LEAVING_FADE * drag.progress)
    }

    /** Part of the way to [other]: [across] of the way sideways, [down] of the way in height and roundness. */
    private fun towards(other: BodyShape, across: Float, down: Float): BodyShape {
        fun mix(from: Float, to: Float, fraction: Float) = from + (to - from) * fraction
        return BodyShape(
            RectPx(
                mix(rect.left, other.rect.left, across),
                mix(rect.top, other.rect.top, down),
                mix(rect.right, other.rect.right, across),
                mix(rect.bottom, other.rect.bottom, down),
            ),
            mix(topRadius, other.topRadius, down),
            mix(bottomRadius, other.bottomRadius, down),
        )
    }

    companion object {
        /** How much of the body has faded by the time a drag that takes it away is complete. */
        private const val LEAVING_FADE = 0.5f

        fun of(layout: IslandLayout) = BodyShape(layout.pill, layout.topRadiusPx, layout.bottomRadiusPx)
    }

    /** Whether a bubble at [bubble] lies wholly under this body, its rounded corners included. */
    fun covers(bubble: RectPx): Boolean {
        val corner = max(0f, max(topRadius, bottomRadius) - bubble.height / 2f)
        return bubble.left >= rect.left + corner && bubble.right <= rect.right - corner &&
            bubble.top >= rect.top && bubble.bottom <= rect.bottom
    }
}

/** Animated as left, top, width, height so a bounce in size never drags the position with it. */
internal val RectConverter = TwoWayConverter<RectPx, AnimationVector4D>(
    convertToVector = { AnimationVector4D(it.left, it.top, it.width, it.height) },
    convertFromVector = { RectPx(it.v1, it.v2, it.v1 + it.v3, it.v2 + it.v4) },
)

private val RadiiConverter = TwoWayConverter<Offset, AnimationVector2D>(
    convertToVector = { AnimationVector2D(it.x, it.y) },
    convertFromVector = { Offset(it.v1, it.v2) },
)

/** Half a pixel in every animated dimension: the point at which the body counts as at rest. */
internal val RectThreshold = RectPx(0.5f, 0.5f, 1f, 1f)

/**
 * The body's shape over time. Every change retargets the running springs from their current
 * value and velocity, so interrupting an expansion halfway never produces a jump.
 *
 * A finger can take the body over with [dragTo]. From then until [animateTo] next runs the body
 * is exactly the shape the finger gave it, and the springs pick it up from there.
 */
@Stable
internal class BodyMotion(initial: BodyGoal) {
    private val rect = Animatable(initial.rect, RectConverter, RectThreshold)
    private val radii = Animatable(Offset(initial.topRadius, initial.bottomRadius), RadiiConverter)
    private val presenceAnim = Animatable(initial.presence)

    /** The furthest the body may reach while it overshoots, so it stays inside the host window. */
    private var limit: RectPx = initial.rect

    /** The shape a finger is holding the body at, or left it at when it lifted. */
    private var held by mutableStateOf<BodyShape?>(null)
    private val heldAlpha = Animatable(1f)
    private var awaitsGoal = false

    /**
     * How fast the rectangle is going. A new goal ends the coroutine that ran the spring, and an
     * [Animatable] whose animation is cancelled forgets its speed.
     */
    private var speed = RectPx.Zero

    /** True while a finger is moving the body. No spring runs and nothing is reported as settled. */
    var dragging by mutableStateOf(false)
        private set

    /**
     * True when a finger pulled the body out of a camera it had faded into: it is drawn whole
     * from the first pixel of the drag, and [animateTo] takes it from there.
     */
    private var drawnWhole by mutableStateOf(false)

    val presence: Float get() = (if (drawnWhole) 1f else presenceAnim.value) * (held?.alpha ?: heldAlpha.value)

    /** True while the top corners are square, which is when the body hangs from the display edge. */
    val squareTop: Boolean get() = (held?.topRadius ?: radii.value.x) <= 0.5f

    /** The body as it is right now, for a drag to start from. */
    fun shape(): BodyShape = held ?: BodyShape(current(), radii.value.x, radii.value.y)

    /** Puts the body where the finger has it. */
    fun dragTo(shape: BodyShape) {
        held = shape
        dragging = true
        if (presenceAnim.value < 1f) drawnWhole = true
    }

    /** Counts the touches that have ended on the body, so the scene settles again after each one. */
    var releases by mutableIntStateOf(0)
        private set

    /**
     * The finger let go, after a drag or not. A dragged body stays as it was left until
     * [animateTo] takes it from there. When the drag was [committed] the goal is about to change,
     * so [awaitGoal] gives the new one a moment to arrive rather than starting back towards the
     * old one. The body goes on at the [fling] the finger left it with, in pixels a second.
     */
    fun release(committed: Boolean, fling: Offset = Offset.Zero) {
        if (dragging) {
            dragging = false
            awaitsGoal = committed
            // Up and down the finger holds the bottom edge, and sideways the whole body.
            speed = RectPx(fling.x, 0f, fling.x, fling.y)
        }
        releases++
    }

    /** Waits briefly after a committed drag. A new goal restarts the caller, which ends the wait. */
    suspend fun awaitGoal() {
        if (!awaitsGoal) return
        awaitsGoal = false
        delay(COMMIT_WAIT_MS)
    }

    /** The body rectangle right now, in display pixels. */
    fun current(): RectPx {
        held?.let { return it.rect }
        val r = rect.value
        val left = max(r.left, limit.left)
        val top = max(r.top, limit.top)
        val right = max(left, min(r.right, limit.right))
        val bottom = max(top, min(r.bottom, limit.bottom))
        return RectPx(left, top, right, bottom)
    }

    /** Rebuilds [path] as the body outline, with [inset] pixels taken off every side. */
    fun outline(path: Path, origin: Offset, inset: Float = 0f) {
        val r = current()
        path.reset()
        val width = r.width - 2f * inset
        val height = r.height - 2f * inset
        if (width <= 0f || height <= 0f) return
        val cap = min(width, height) / 2f
        val shape = held
        val top = ((shape?.topRadius ?: radii.value.x) - inset).coerceIn(0f, cap)
        val bottom = ((shape?.bottomRadius ?: radii.value.y) - inset).coerceIn(0f, cap)
        val left = r.left - origin.x + inset
        val topEdge = r.top - origin.y + inset
        path.addRoundRect(
            RoundRect(
                rect = Rect(left, topEdge, left + width, topEdge + height),
                topLeft = CornerRadius(top),
                topRight = CornerRadius(top),
                bottomRight = CornerRadius(bottom),
                bottomLeft = CornerRadius(bottom),
            ),
        )
    }

    /**
     * Runs until the body has come to rest at [goal]. Cancelling it leaves the motion mid-flight.
     * [since] is when the goal became known, for the debug log to tell how long the first frame took.
     */
    suspend fun animateTo(goal: BodyGoal, reduceMotion: Boolean, overshootPx: Float, since: Long = System.nanoTime()) {
        val flung = held != null
        held?.let { left ->
            // Carry on from where the finger left the body.
            rect.snapTo(left.rect)
            radii.snapTo(Offset(left.topRadius, left.bottomRadius))
            heldAlpha.snapTo(left.alpha)
            held = null
        }
        if (drawnWhole) {
            // Shrinks back into the camera before it fades, as a body that was there all along.
            presenceAnim.snapTo(1f)
            drawnWhole = false
        }
        val from = rect.value
        val growing = goal.rect.width * goal.rect.height >= from.width * from.height
        limit = from.union(current()).union(goal.rect).inset(-overshootPx, -overshootPx)
        val damping = if (growing) 0.74f else 0.86f
        val stiffness = if (growing) 380f else 520f
        val rectSpec: AnimationSpec<RectPx> = if (reduceMotion) {
            tween(160, easing = FastOutSlowInEasing)
        } else {
            spring(damping, stiffness, RectThreshold)
        }
        // Corners follow without their own bounce; a wobbling radius reads as a glitch.
        val radiiSpec: AnimationSpec<Offset> = if (reduceMotion) tween(160) else spring(1f, stiffness)
        val appearing = goal.presence > presenceAnim.value
        val presenceSpec: AnimationSpec<Float> = when {
            reduceMotion -> tween(160)
            appearing -> tween(110)
            // Shrink into the camera first, then let go of the last of the black.
            else -> tween(200, delayMillis = 110)
        }
        val start = if (flung) speed.heldTo(from, goal.rect, sqrt(stiffness)) else speed
        val pace = FramePace(since)
        coroutineScope {
            val watch = launch { while (true) withFrameNanos(pace::frame) }
            launch {
                rect.animateTo(goal.rect, rectSpec, start) { speed = velocity }
                speed = RectPx.Zero
                watch.cancel()
            }
            launch { radii.animateTo(Offset(goal.topRadius, goal.bottomRadius), radiiSpec) }
            launch { presenceAnim.animateTo(goal.presence, presenceSpec) }
            launch { heldAlpha.animateTo(1f, tween(160)) }
        }
        pace.log()
    }

    private companion object {
        /** Longer than the host takes to hand the scene the target a committed drag leads to. */
        const val COMMIT_WAIT_MS = 250L
    }
}

/**
 * This speed of a finger, held to what a spring of [frequency] can take up on the way from
 * [from] to [to]: a faster one would only press the body flat against its limit.
 */
private fun RectPx.heldTo(from: RectPx, to: RectPx, frequency: Float): RectPx {
    fun held(speed: Float, way: Float): Float {
        val most = abs(way) * frequency
        return speed.coerceIn(-most, most)
    }
    val left = held(left, to.left - from.left)
    val top = held(top, to.top - from.top)
    return RectPx(left, top, left + held(width, to.width - from.width), top + held(height, to.height - from.height))
}

/** Counts the frames of one movement of the body, so a debug report shows whether it was smooth. */
private class FramePace(private val since: Long) {
    private var frames = 0
    private var last = since
    private var first = 0L
    private var longest = 0L

    fun frame(now: Long) {
        val gap = now - last
        if (frames++ == 0) first = gap else longest = max(longest, gap)
        last = now
    }

    fun log() {
        if (frames == 0) return
        IslandLog.log("motion", "moved in ${ms(last - since)}ms, $frames frames, first after ${ms(first)}ms, longest gap ${ms(longest)}ms")
    }

    private fun ms(nanos: Long) = nanos / 1_000_000L
}

/** The body as a bubble that is joining or leaving it sees it, frame by frame. */
internal class LiquidBody(val shape: () -> BodyShape, val presence: () -> Float)

/**
 * The liquid joint between the body and a bubble on its way in or out: for those few hundred
 * milliseconds the two are drawn as one shape with a neck between them, which thins and snaps
 * as the bubble comes free. At rest nothing of this is drawn, so the settled shapes are exactly
 * the separate ones, each with its own hairline.
 *
 * The shape is the smooth union of two rounded boxes. [reachPx] is how far apart their edges may
 * be and still pull on each other; it shrinks to the gap the bubble keeps from the body, and at
 * that point the union is the two shapes on their own, to within less than one step of what a
 * screen can show. What is left of the joint also fades over the last stretch, so the hand over
 * from the joined drawing to the separate one has nothing to jump.
 *
 * The functions here are the same arithmetic as [AGSL], kept in Kotlin so it can be tested
 * without a graphics card.
 */
internal object LiquidMerge {
    /** RuntimeShader arrived with Android 13. Older phones keep the plain scale in. */
    const val MIN_SDK = 33

    /** How far apart two edges still pull on each other when a bubble starts out, in dp. */
    const val REACH_DP = 20f

    /** A bubble this close to its full size is drawn on its own again. */
    const val FREE_AT = 0.985f

    /** The last stretch of the way over which whatever is left of the joint fades. */
    private const val FADE_FROM = 0.9f

    /** How much the outline has to have moved, in pixels, before the joined drawing fully takes over. */
    const val TAKE_OVER_PX = 0.75f

    /** Set once a shader failed to build, so the plain scale in is used from then on. */
    @Volatile
    var broken: Boolean = false
        private set

    /** Whether a bubble's way in and out is drawn joined to the body at all. */
    fun wanted(enabled: Boolean, reduceMotion: Boolean, sdkInt: Int = android.os.Build.VERSION.SDK_INT): Boolean =
        enabled && !reduceMotion && sdkInt >= MIN_SDK && !broken

    /** True for the part of a bubble's scale, 0 gone to 1 there, over which the joint is drawn. */
    fun joining(scale: Float): Boolean = scale > 0.02f && scale < FREE_AT

    /**
     * How far two edges pull on each other while a bubble is at [scale]: [REACH_DP] as it starts
     * out, down to [gapPx], where they no longer touch, as it arrives.
     */
    fun reachPx(scale: Float, gapPx: Float, density: Float): Float {
        val s = scale.coerceIn(0f, 1f)
        return gapPx + max(0f, REACH_DP * density - gapPx) * (1f - s * s)
    }

    /** How much of the joint is drawn at [scale]: all of it until the bubble is nearly there. */
    fun strength(scale: Float): Float = ((1f - scale) / (1f - FADE_FROM)).coerceIn(0f, 1f)

    /**
     * How much of the joint a body of [bodyHeight] gets beside bubbles of [bubbleHeight]: all of
     * it for a pill, none for a card. A card that is closing has no side for a drop to come out
     * of yet, and joined to one the bubble would smear along its whole edge.
     */
    fun pillLike(bodyHeight: Float, bubbleHeight: Float): Float {
        if (bubbleHeight <= 0f) return 0f
        return (1f - (bodyHeight / bubbleHeight - 1.3f) / 0.5f).coerceIn(0f, 1f)
    }

    /** Whether [bubble] is close enough to the body for a neck to form between them. */
    fun beside(body: RectPx, bubble: RectPx, density: Float): Boolean =
        max(bubble.left - body.right, body.left - bubble.right) < REACH_DP * density / 2f

    /** A bubble's shape at [scale], grown out of the middle of the side that faces the body. */
    fun scaled(bubble: RectPx, scale: Float, pillCenterX: Float): RectPx {
        val s = scale.coerceIn(0f, 1f)
        val height = bubble.height * s
        val width = bubble.width * s
        val top = bubble.centerY - height / 2f
        return if (bubble.centerX >= pillCenterX) {
            RectPx(bubble.left, top, bubble.left + width, top + height)
        } else {
            RectPx(bubble.right - width, top, bubble.right, top + height)
        }
    }

    /** Distance from a point to the edge of a rounded box, negative inside. */
    fun box(x: Float, y: Float, rect: RectPx, topRadius: Float, bottomRadius: Float): Float {
        val qx = x - rect.centerX
        val qy = y - rect.centerY
        val radius = min(if (qy < 0f) topRadius else bottomRadius, min(rect.width, rect.height) / 2f)
        val dx = abs(qx) - rect.width / 2f + radius
        val dy = abs(qy) - rect.height / 2f + radius
        val outside = hypot(max(dx, 0f), max(dy, 0f))
        return min(max(dx, dy), 0f) + outside - radius
    }

    /** How far the joint moves the outline at a point that is [a] from one shape and [b] from the other. */
    fun pull(a: Float, b: Float, reach: Float): Float {
        if (reach <= 0f) return 0f
        val h = max(reach - abs(a - b), 0f) / reach
        return h * h * reach * 0.25f
    }

    /**
     * What the joint draws over a point, from 0 for nothing to 1 for solid: the black of the
     * joined shape, but only where joining the two moved the outline. Everywhere else the two
     * shapes are already drawn, hairlines and all, and are left alone.
     */
    fun cover(x: Float, y: Float, pill: BodyShape, bubble: RectPx, reach: Float): Float {
        val a = box(x, y, pill.rect, pill.topRadius, pill.bottomRadius)
        val b = box(x, y, bubble, bubble.height / 2f, bubble.height / 2f)
        val moved = pull(a, b, reach)
        val inside = (0.5f - (min(a, b) - moved)).coerceIn(0f, 1f)
        return inside * (moved / TAKE_OVER_PX).coerceIn(0f, 1f)
    }

    /** Never spoken of again after the first time: one line is all the report needs. */
    fun failed(reason: String) {
        if (broken) return
        broken = true
        IslandLog.log("scene", "liquid merge off: shader failed ($reason), bubbles scale in plainly")
    }

    const val AGSL = """
uniform float4 uPill;
uniform float2 uPillRadii;
uniform float4 uBubble;
uniform float uReach;
uniform float uHair;
uniform float uStrength;
uniform float3 uLine;

float box(float2 p, float4 r, float top, float bottom) {
    float2 centre = (r.xy + r.zw) * 0.5;
    float2 ext = (r.zw - r.xy) * 0.5;
    float2 q = p - centre;
    float radius = min(q.y < 0.0 ? top : bottom, min(ext.x, ext.y));
    float2 d = abs(q) - ext + float2(radius);
    return min(max(d.x, d.y), 0.0) + length(max(d, float2(0.0))) - radius;
}

half4 main(float2 xy) {
    float a = box(xy, uPill, uPillRadii.x, uPillRadii.y);
    float ends = (uBubble.w - uBubble.y) * 0.5;
    float b = box(xy, uBubble, ends, ends);
    float h = max(uReach - abs(a - b), 0.0) / max(uReach, 0.001);
    float moved = h * h * uReach * 0.25;
    float d = min(a, b) - moved;
    float inside = clamp(0.5 - d, 0.0, 1.0);
    float takeOver = clamp(moved / 0.75, 0.0, 1.0);
    float line = clamp(d + uHair + 0.5, 0.0, 1.0);
    float alpha = inside * takeOver * uStrength;
    return half4(half3(uLine * line * alpha), half(alpha));
}
"""
}

/**
 * The shader of [LiquidMerge] and the paint that draws with it. Only ever touched on Android 13
 * and newer, and anything it throws turns the effect off for good rather than reaching the scene.
 */
@androidx.annotation.RequiresApi(33)
internal class LiquidMergePaint {
    private val shader = android.graphics.RuntimeShader(LiquidMerge.AGSL)
    private val paint = android.graphics.Paint()

    fun draw(
        canvas: android.graphics.Canvas,
        origin: Offset,
        pill: BodyShape,
        bubble: RectPx,
        reach: Float,
        hairline: Float,
        strength: Float,
        line: androidx.compose.ui.graphics.Color,
    ) {
        val ox = origin.x
        val oy = origin.y
        shader.setFloatUniform("uPill", pill.rect.left - ox, pill.rect.top - oy, pill.rect.right - ox, pill.rect.bottom - oy)
        shader.setFloatUniform("uPillRadii", pill.topRadius, pill.bottomRadius)
        shader.setFloatUniform("uBubble", bubble.left - ox, bubble.top - oy, bubble.right - ox, bubble.bottom - oy)
        shader.setFloatUniform("uReach", reach)
        shader.setFloatUniform("uHair", hairline)
        shader.setFloatUniform("uStrength", strength)
        // The hairline as it looks on the black it is drawn over.
        shader.setFloatUniform("uLine", line.red * line.alpha, line.green * line.alpha, line.blue * line.alpha)
        paint.shader = shader
        // Only where the two can reach each other: around the gap between them.
        val facing = min(pill.rect.right, bubble.right)
        val faced = max(pill.rect.left, bubble.left)
        val left = min(facing, faced) - reach
        val right = max(facing, faced) + reach
        val top = min(pill.rect.top, bubble.top)
        val bottom = max(pill.rect.bottom, bubble.bottom)
        canvas.drawRect(left - ox, top - oy, right - ox, bottom - oy, paint)
    }
}
