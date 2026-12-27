package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.max
import kotlin.math.min

private const val ENTER_MS = 150
private const val ENTER_DELAY_MS = 40
private const val EXIT_MS = 90
private const val LINGER_MS = 160
private const val CALM_ENTER_MS = 160

/**
 * Hands the body over from one thing it shows to the next, told apart by [keyOf]. The fades are
 * all that runs on a clock of its own: where the old and the new stand, and how large, is read
 * off the body frame by frame, so they arrive, turn round and overshoot together with it.
 */
@Composable
internal fun <T : Any> Handover(
    shown: T?,
    keyOf: (T) -> Any,
    layoutOf: (T) -> IslandLayout,
    motion: BodyMotion,
    origin: Offset,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val calm = LocalMotion.current.calm
    AnimatedContent(
        targetState = shown,
        modifier = modifier.fillMaxSize(),
        contentKey = { it?.let(keyOf) },
        contentAlignment = Alignment.TopStart,
        transitionSpec = {
            val enter = if (calm) tween<Float>(CALM_ENTER_MS) else tween(ENTER_MS, ENTER_DELAY_MS)
            fadeIn(enter) togetherWith fadeOut(tween(EXIT_MS)) using null
        },
        label = "handover",
    ) { state ->
        if (state == null) {
            Box(Modifier.fillMaxSize())
            return@AnimatedContent
        }
        val layout = layoutOf(state)
        // What arrives or leaves is zoomed with the body. What only changes in place keeps its
        // size, and its outer edges stretch with the body instead.
        val first = remember { layout.pill }
        var settled by remember { mutableStateOf(false) }
        if (layout.pill != first) settled = true
        val zooms = !settled || transition.targetState != EnterExitState.Visible
        val stretch: () -> Float = { if (calm || zooms || layout.isVertical) 0f else (motion.current().width - layout.pill.width) / 2f }
        CompositionLocalProvider(LocalStretch provides stretch) {
            Box(
                Modifier.fillMaxSize().graphicsLayer { if (!calm) follow(motion.current(), layout, origin, zooms) },
            ) { content(state) }
        }
    }
}

/**
 * Something that comes and goes within what the body shows. On its way out it is drawn as it last
 * was but takes no room along [axis], so the rest stands where it will stay while the body closes
 * over what is leaving.
 */
@Composable
internal fun <T : Any> Lingering(value: T?, axis: Orientation, enter: EnterTransition = EnterTransition.None, content: @Composable (T) -> Unit) {
    val calm = LocalMotion.current.calm
    var last by remember { mutableStateOf(value) }
    val shown = value ?: last
    SideEffect { last = shown }
    val room = remember { arrayOfNulls<Constraints>(1) }
    AnimatedVisibility(
        value != null,
        Modifier.layout { measurable, constraints ->
            if (value != null) room[0] = constraints.copy(minWidth = 0, minHeight = 0)
            val placeable = measurable.measure(room[0] ?: constraints)
            val width = if (value == null && axis == Orientation.Horizontal) 0 else placeable.width
            val height = if (value == null && axis == Orientation.Vertical) 0 else placeable.height
            layout(width, height) { placeable.place(0, 0) }
        },
        enter = if (calm) EnterTransition.None else enter,
        exit = if (calm) ExitTransition.None else fadeOut(tween(LINGER_MS)),
        label = "lingering",
    ) { shown?.let { content(it) } }
}

/** How much further out each side of the body is than the layout of what it shows, in pixels. Read it as you lay out. */
internal val LocalStretch = staticCompositionLocalOf<() -> Float> { { 0f } }

/** [placeAt] for a [rect] as wide as the body allows: both its ends go along when the sides of the body move. */
@Composable
internal fun Modifier.stretchAt(rect: RectPx, origin: Offset): Modifier {
    val stretch = LocalStretch.current
    return placeAt(origin) { stretch().let { rect.copy(left = rect.left - it, right = max(rect.left - it, rect.right + it)) } }
}

/** Keeps what was laid out for [layout] on [body]: centred on it, hung from its top, and never wider than it. */
private fun GraphicsLayerScope.follow(body: RectPx, layout: IslandLayout, origin: Offset, zooms: Boolean) {
    val pill = layout.pill
    if (pill.isEmpty || size.width <= 0f || size.height <= 0f) return
    val anchorY = if (layout.isVertical) pill.centerY else pill.top
    translationX = body.centerX - pill.centerX
    translationY = (if (layout.isVertical) body.centerY else body.top) - anchorY
    transformOrigin = TransformOrigin((pill.centerX - origin.x) / size.width, (anchorY - origin.y) / size.height)
    if (!zooms) return
    val scale = min(1f, if (layout.isVertical) body.height / pill.height else body.width / pill.width)
    scaleX = scale
    scaleY = scale
}

/**
 * The motion of a bubble beside the body. It comes out of the body like a drop and goes back
 * into it, unless a card is what takes its place: the card then slides over it and off it again,
 * and the bubble itself stands still.
 */
@Stable
internal class BesideMotion(val rest: RectPx, private val scaleState: State<Float>, private val rectState: State<RectPx>) {
    val scale: Float get() = max(scaleState.value, 0f)

    /** Where the bubble is on its way to [rest], at full size. Never narrower than it is tall. */
    val rect: RectPx get() = rectState.value.let { it.copy(right = max(it.right, it.left + it.height)) }
}

/**
 * Null once a bubble without a [rect] has gone or a card lies over all of it, so nothing is
 * composed for it any more and a screen reader doesn't find it.
 */
@Composable
internal fun besideMotion(rect: RectPx?, body: BodyMotion, goal: IslandLayout): BesideMotion? {
    var last by remember { mutableStateOf<RectPx?>(null) }
    SideEffect { if (rect != null) last = rect }
    val rest = rect ?: last
    val covered = rest != null && Snapshot.withoutReadObservation { body.shape().covers(rest) }
    val there = rect != null || (rest != null && goal.visible && BodyShape.of(goal).covers(rest))
    val calm = LocalMotion.current.calm
    val scale = animateFloatAsState(
        targetValue = if (there) 1f else 0f,
        animationSpec = when {
            covered -> snap()
            calm -> tween(CALM_ENTER_MS)
            else -> spring(dampingRatio = 0.82f, stiffness = 420f)
        },
        label = "bubble scale",
    )
    val gone by remember { derivedStateOf { scale.value <= 0.001f } }
    val place = rememberUpdatedState(rest)
    val hidden by remember { derivedStateOf { gone || place.value?.let(body.shape()::covers) == true } }
    val moved = animateValueAsState(
        targetValue = rest ?: RectPx.Zero,
        typeConverter = RectConverter,
        animationSpec = when {
            gone || covered -> snap()
            calm -> tween(CALM_ENTER_MS)
            else -> SlideSpec
        },
        label = "bubble place",
    )
    if (rest == null || (rect == null && hidden)) return null
    return remember(rest) { BesideMotion(rest, scale, moved) }
}

/**
 * A bubble beside the body, moved by [motion] and joined to the body by [liquid] while it comes or
 * goes. It lies under the body, so a card that grows over it hides it and one that shrinks shows it.
 */
@Composable
internal fun Beside(
    motion: BesideMotion,
    pillCenterX: Float,
    origin: Offset,
    liquid: LiquidBody?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current.density
    val joining by remember(motion) { derivedStateOf { LiquidMerge.joining(motion.scale) } }
    Box(
        Modifier
            .zIndex(-1f)
            .placeAt(origin) { motion.rect }
            .graphicsLayer {
                val s = motion.scale
                scaleX = s
                scaleY = s
                // Joined to the body it is as solid as the body. On its own it fades as it scales.
                val joined = liquid != null && joining && LiquidMerge.beside(liquid.shape().rect, motion.rect, density)
                alpha = (if (joined) s * 6f else s).coerceIn(0f, 1f)
                // Grows out of the side of the body it sits next to.
                transformOrigin = TransformOrigin(if (motion.rest.centerX >= pillCenterX) 0f else 1f, 0.5f)
            }
            .drawBehind { capsule(1.dp.toPx()) }
            .then(modifier),
        contentAlignment = Alignment.Center,
        content = content,
    )
    if (liquid != null && joining) LiquidJoint(liquid, motion, pillCenterX, origin)
}

/** How a bubble moves beside the body, and how the icons in it make room for each other. */
internal const val SLIDE_DAMPING = 0.86f
internal const val SLIDE_STIFFNESS = 520f
private val SlideSpec = spring(SLIDE_DAMPING, SLIDE_STIFFNESS, RectThreshold)
