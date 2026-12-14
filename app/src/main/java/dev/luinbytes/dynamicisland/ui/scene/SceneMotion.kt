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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlinx.coroutines.coroutineScope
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
 */
@Stable
internal class BodyMotion(initial: BodyGoal) {
    private val rect = Animatable(initial.rect, RectConverter, RectThreshold)
    private val radii = Animatable(Offset(initial.topRadius, initial.bottomRadius), RadiiConverter)
    private val presenceAnim = Animatable(initial.presence)

    /** The furthest the body may reach while it overshoots, so it stays inside the host window. */
    private var limit: RectPx = initial.rect

    val presence: Float get() = presenceAnim.value

    /** True while the top corners are square, which is when the body hangs from the display edge. */
    val squareTop: Boolean get() = radii.value.x <= 0.5f

    /** The body rectangle right now, in display pixels. */
    fun current(): RectPx {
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
        val top = (radii.value.x - inset).coerceIn(0f, cap)
        val bottom = (radii.value.y - inset).coerceIn(0f, cap)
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
        }
    }
}
