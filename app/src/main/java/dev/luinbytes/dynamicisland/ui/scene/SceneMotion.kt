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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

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
}

/** Animated as left, top, width, height so a bounce in size never drags the position with it. */
private val RectConverter = TwoWayConverter<RectPx, AnimationVector4D>(
    convertToVector = { AnimationVector4D(it.left, it.top, it.width, it.height) },
    convertFromVector = { RectPx(it.v1, it.v2, it.v1 + it.v3, it.v2 + it.v4) },
)

private val RadiiConverter = TwoWayConverter<Offset, AnimationVector2D>(
    convertToVector = { AnimationVector2D(it.x, it.y) },
    convertFromVector = { Offset(it.v1, it.v2) },
)

/** Half a pixel in every animated dimension: the point at which the body counts as at rest. */
private val RectThreshold = RectPx(0.5f, 0.5f, 1f, 1f)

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

    /** True while a finger is moving the body. No spring runs and nothing is reported as settled. */
    var dragging by mutableStateOf(false)
        private set

    val presence: Float get() = presenceAnim.value * (held?.alpha ?: heldAlpha.value)

    /** True while the top corners are square, which is when the body hangs from the display edge. */
    val squareTop: Boolean get() = (held?.topRadius ?: radii.value.x) <= 0.5f

    /** The body as it is right now, for a drag to start from. */
    fun shape(): BodyShape = held ?: BodyShape(current(), radii.value.x, radii.value.y)

    /** Puts the body where the finger has it. */
    fun dragTo(shape: BodyShape) {
        held = shape
        dragging = true
    }

    /** Counts the touches that have ended on the body, so the scene settles again after each one. */
    var releases by mutableIntStateOf(0)
        private set

    /**
     * The finger let go, after a drag or not. A dragged body stays as it was left until
     * [animateTo] takes it from there. When the drag was [committed] the goal is about to change,
     * so [awaitGoal] gives the new one a moment to arrive rather than starting back towards the
     * old one.
     */
    fun release(committed: Boolean) {
        if (dragging) {
            dragging = false
            awaitsGoal = committed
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

    /** Runs until the body has come to rest at [goal]. Cancelling it leaves the motion mid-flight. */
    suspend fun animateTo(goal: BodyGoal, reduceMotion: Boolean, overshootPx: Float) {
        held?.let { left ->
            // Carry on from where the finger left the body.
            rect.snapTo(left.rect)
            radii.snapTo(Offset(left.topRadius, left.bottomRadius))
            heldAlpha.snapTo(left.alpha)
            held = null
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
        coroutineScope {
            launch { rect.animateTo(goal.rect, rectSpec) }
            launch { radii.animateTo(Offset(goal.topRadius, goal.bottomRadius), radiiSpec) }
            launch { presenceAnim.animateTo(goal.presence, presenceSpec) }
            launch { heldAlpha.animateTo(1f, tween(160)) }
        }
    }

    private companion object {
        /** Longer than the host takes to hand the scene the target a committed drag leads to. */
        const val COMMIT_WAIT_MS = 250L
    }
}
