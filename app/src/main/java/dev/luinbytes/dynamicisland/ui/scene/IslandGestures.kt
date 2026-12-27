package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.ui.geometry.Offset
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.geometry.StatusSlots
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/** What the finger landed on. Each answers the same movements in its own way; see [IslandGesture]. */
internal enum class GestureSurface {
    /** The compact pill of the selected activity. */
    PILL,

    /** An open card. */
    CARD,

    /** A pop up, whether it is a card or only a widened pill. */
    POP_UP,

    /**
     * The Island at rest that still answers a finger: the resting pill that stands in for
     * everything the user swiped away, or the camera with a glance to pull open, whether a
     * resting pill is drawn there or not. A pull brings back or opens; a hold opens the glance.
     */
    REST,

    /**
     * The phone's status bar: the resting pill that carries it, and the bubbles of the clock and
     * the battery beside any pill. A tap, a pull down and a swipe sideways are each complete
     * without the body following the finger, and each opens the Island, as a hold does. None
     * opens the phone's own shade.
     */
    STATUS_BAR,

    /**
     * The slim upright capsule beside a side camera. It answers a tap and nothing else: it sits
     * in the strip where a sideways drag is the phone's own Back gesture, so no drag, swipe or
     * hold on it is ever the Island's.
     */
    SLIM,
}

/**
 * Everything the decision needs to know about the thing under the finger, in pixels.
 *
 * @property pullTravel how far the bottom edge moves when the surface is pulled fully open. Zero
 * when a pull down leads nowhere: the body then only stretches and springs back.
 * @property pushTravel how far a swipe up has to go to shrink the surface away completely.
 * @property loneActivity true when a sideways swipe on the pill would hide the only activity
 * there is, rather than switch to another, and so has to be meant.
 * @property holdOpens true when a touch and hold opens something. Where it does not, staying down
 * is not a gesture and the touch stays live, so a finger that rests and then drags is still followed.
 */
internal data class GestureContext(
    val surface: GestureSurface,
    val pullTravel: Float = 0f,
    val pushTravel: Float = 0f,
    val loneActivity: Boolean = false,
    val holdOpens: Boolean = false,
)

/**
 * The distances and speeds that separate one gesture from another, in pixels and pixels per
 * second. Kept apart from the pointer plumbing so they can be tested without a device.
 */
internal data class GestureRules(
    /** Travel before a touch stops being a tap in the making and the body starts to follow it. */
    val slop: Float,
    /**
     * Sideways travel that switches activity, the most a tap may wander sideways, and the least a
     * sideways fling has to have covered before it takes anything away.
     */
    val swipeX: Float,
    /** The most a tap may wander up or down, and the pull that commits where there is no travel to measure. */
    val swipeY: Float,
    /** Sideways travel that takes something away: the only activity, or a pop up. */
    val deliberateX: Float,
    val flingX: Float,
    val flingY: Float,
    /** The most a body stretches past where it can go. */
    val band: Float,
    /**
     * How far a drag that has passed its commit point has to come back before it is called off.
     * Without it a finger resting at the commit point would cross it with every tremble.
     */
    val hysteresis: Float,
    /** The share of the travel past which letting go completes a pull or a push. */
    val commitFraction: Float = COMMIT_FRACTION,
    /**
     * The longest pull that is ever needed to open something. A tall card has a long way to
     * grow, and a share of that way alone would ask more of the finger the taller the card is.
     */
    val commitPull: Float = Float.MAX_VALUE,
) {
    /** The furthest a pop up follows a sideways drag from where it sits. */
    val maxSlide: Float get() = deliberateX + band

    /**
     * Resistance past the end of the travel: [over] pixels of finger move the body less and less,
     * and never more than [band] in all.
     */
    fun rubberBand(over: Float): Float {
        if (over <= 0f || band <= 0f) return 0f
        return band * (1f - 1f / (over * RUBBER_PULL / band + 1f))
    }

    companion object {
        const val SLOP_DP = 8f
        const val SWIPE_X_DP = 24f
        const val SWIPE_Y_DP = 20f
        const val DELIBERATE_X_DP = 56f
        const val FLING_X_DP_PER_S = 800f
        const val FLING_Y_DP_PER_S = 600f
        const val BAND_DP = 48f
        const val HYSTERESIS_DP = 8f
        const val COMMIT_FRACTION = 0.4f
        const val COMMIT_PULL_DP = 40f

        /** A swipe up always has at least this much travel, so a small pill is not hidden by a twitch. */
        const val MIN_PUSH_TRAVEL_DP = 50f

        /** Travel given to a pull that opens something no taller than what is there. */
        const val MIN_PULL_TRAVEL_DP = 40f

        /** How far the touch target reaches past the visible pill. */
        const val HIT_SLOP_DP = 8f

        /** The least height of the pill's touch target. */
        const val MIN_TARGET_DP = 48f

        /** Taps are ignored for this long after a card has finished opening under a finger. */
        const val TAP_GUARD_MS = 250L

        private const val RUBBER_PULL = 0.55f

        /** The rules at [density] pixels per dp. */
        fun of(density: Float) = GestureRules(
            slop = SLOP_DP * density,
            swipeX = SWIPE_X_DP * density,
            swipeY = SWIPE_Y_DP * density,
            deliberateX = DELIBERATE_X_DP * density,
            flingX = FLING_X_DP_PER_S * density,
            flingY = FLING_Y_DP_PER_S * density,
            band = BAND_DP * density,
            hysteresis = HYSTERESIS_DP * density,
            commitPull = COMMIT_PULL_DP * density,
        )
    }
}

internal enum class DragKind {
    /** Downwards: the body grows towards what a pull opens. */
    PULL,

    /** Upwards: the body shrinks towards where it goes when closed or taken away. */
    PUSH,

    /** Sideways, for a pop up: the body moves with the finger. */
    SLIDE,
}

/**
 * How far a drag has taken the body, for the renderer to draw. The finger is still down.
 *
 * @property progress 0 at rest, 1 where the drag ends: fully open, fully closed, or far enough
 * sideways to go
 * @property stretch extra pixels of rubber band. For a pull it is added under the body; for a
 * slide it is the whole signed sideways offset
 * @property armed true while letting go would complete the gesture. It becomes true at the commit
 * point and stays true until the finger has come back [GestureRules.hysteresis] behind it
 */
internal data class Drag(val kind: DragKind, val progress: Float, val stretch: Float, val armed: Boolean)

/** What one movement of the finger led to. */
internal data class GestureStep(
    /** A swipe that is complete before the finger lifts: the gesture is over and the rest of the touch is ignored. */
    val swipe: IslandSwipe? = null,
    /** True at the moment the drag becomes [Drag.armed], which is when the commit tick is felt. */
    val tick: Boolean = false,
)

/** What a touch amounted to once the finger lifted. */
internal sealed interface GestureEnd {
    data object None : GestureEnd
    data object Tap : GestureEnd
    data class Swipe(val direction: IslandSwipe) : GestureEnd
}

/**
 * Decides what one finger on the Island means, from where it has moved since it landed. One
 * instance per touch; feed it every movement, the hold timeout and the lift.
 *
 * Which gesture wins:
 * - Until the finger has travelled [GestureRules.slop] it is a tap or a touch and hold in the
 *   making. Lifting inside the tap area is a tap; staying down is a hold, but only on a pill, a
 *   pop up or the resting camera that a hold opens ([GestureContext.holdOpens]). Anywhere else a finger may rest for as
 *   long as it likes and still drag or tap afterwards.
 * - The first axis to pass its threshold takes the touch and keeps it. Mostly vertical travel
 *   becomes a tracked [DragKind.PULL] or [DragKind.PUSH], and a drag that has started never turns
 *   into a sideways swipe or a tap, however the finger wanders afterwards.
 * - Sideways on a pill or a card is a switch, complete with the finger still down: on a pill at
 *   [GestureRules.swipeX]; on a card, whose buttons and seek bar invite sideways wander, at
 *   [GestureRules.deliberateX]. When it would hide the only activity it needs
 *   [GestureRules.deliberateX], or a fling once past [GestureRules.swipeX], and until then the
 *   finger is free to turn the touch into a pull down, so a sloppy tap or the start of a pull
 *   never hides anything.
 * - Sideways on a pop up is a tracked [DragKind.SLIDE] that dismisses.
 *
 * Commit or cancel, decided when the finger lifts:
 * - A pull or a push completes past [GestureRules.commitFraction] of its travel, or on a fling in
 *   its direction. A fling up also needs [GestureRules.swipeY] of travel: it takes something
 *   away, and the twitch of a finger leaving the glass must not. A pull with nowhere to go ([GestureContext.pullTravel] of zero) never
 *   completes; on [GestureSurface.REST], where there is nothing to measure, it completes
 *   after [GestureRules.swipeY].
 * - A slide completes past [GestureRules.deliberateX] or on a fling in its direction. Like the
 *   fling up, the fling sideways needs travel, [GestureRules.swipeX] of it: a pop up starts to
 *   follow the finger at [GestureRules.slop], and the sideways flick of a finger leaving the
 *   glass after that little must not dismiss it.
 * - Anything else springs back and does nothing.
 * - On [GestureSurface.STATUS_BAR] a pull past [GestureRules.swipeY] and a sideways swipe past
 *   [GestureRules.swipeX] are complete with the finger still down, and a push up is nothing.
 * - On [GestureSurface.SLIM] nothing is ever dragged, swiped or held: a lift inside the tap area
 *   is a tap, and every other touch is nothing.
 * - A touch the system takes away ([onCancel]) never completes anything, however far it had got.
 */
internal class IslandGesture(private val rules: GestureRules, private val context: GestureContext) {
    private enum class Axis { UNDECIDED, PULL, PUSH, SLIDE }

    private var axis = Axis.UNDECIDED
    private var over = false
    private var withinTap = true
    private var armed = false

    /** The drag in progress, or null while the touch is still undecided or after it is over. */
    var drag: Drag? = null
        private set

    /** True while staying down long enough would still be a touch and hold. */
    val canHold: Boolean
        get() = !over && axis == Axis.UNDECIDED && withinTap && context.holdOpens &&
            (context.surface == GestureSurface.PILL || context.surface == GestureSurface.POP_UP || context.surface == GestureSurface.REST ||
                context.surface == GestureSurface.STATUS_BAR)
    // GestureSurface.SLIM is in neither list, so a hold on it is nothing whatever the context says.

    private val canPull: Boolean
        get() = context.pullTravel > 0f || context.surface == GestureSurface.REST

    private val canPush: Boolean get() = context.surface != GestureSurface.REST

    /** The finger moved to ([dx], [dy]) from where it landed. */
    fun onMove(dx: Float, dy: Float): GestureStep {
        if (over) return GestureStep()
        if (context.surface == GestureSurface.SLIM) {
            // Never an axis: a finger that wanders off has left, and a drag there is not ours.
            if (!isTap(dx, dy)) withinTap = false
            return GestureStep()
        }
        if (axis == Axis.UNDECIDED) {
            if (!isTap(dx, dy)) withinTap = false
            val surface = context.surface
            val sideways = abs(dx) > abs(dy)
            if (surface == GestureSurface.STATUS_BAR) {
                val swipe = when {
                    sideways && abs(dx) >= rules.swipeX -> horizontal(dx)
                    !sideways && dy >= rules.swipeY -> IslandSwipe.DOWN
                    else -> return GestureStep()
                }
                over = true
                return GestureStep(swipe = swipe)
            }
            when {
                surface == GestureSurface.POP_UP && sideways && abs(dx) >= rules.slop -> axis = Axis.SLIDE
                surface != GestureSurface.POP_UP && surface != GestureSurface.REST && sideways && abs(dx) >= switchTravel() -> {
                    over = true
                    return GestureStep(swipe = horizontal(dx))
                }
                !sideways && abs(dy) >= rules.slop -> axis = if (dy > 0f) Axis.PULL else Axis.PUSH
                else -> return GestureStep()
            }
        }
        val wasArmed = drag?.armed == true
        val next = when (axis) {
            Axis.PULL -> pull(dy)
            Axis.PUSH -> push(dy)
            Axis.SLIDE -> slide(dx)
            Axis.UNDECIDED -> null
        }
        drag = next
        return GestureStep(tick = next?.armed == true && !wasArmed)
    }

    /** The hold timeout ran out. True when this touch is a touch and hold, which ends it. */
    fun onHold(): Boolean {
        if (!canHold) return false
        over = true
        return true
    }

    /**
     * True when a touch on the status bar that Android takes away at ([dx], [dy]) was already a
     * pull down. The pull then still opens the Island.
     */
    fun wasPull(dx: Float, dy: Float): Boolean =
        !over && context.surface == GestureSurface.STATUS_BAR && dy >= rules.slop && dy > abs(dx)

    /** The touch was taken away: screen off, a system gesture, the window gone. Nothing happens. */
    fun onCancel() {
        over = true
        armed = false
        drag = null
    }

    /** The finger lifted at ([dx], [dy]) moving at ([velocityX], [velocityY]) pixels per second. */
    fun onLift(dx: Float, dy: Float, velocityX: Float, velocityY: Float): GestureEnd {
        if (over) return GestureEnd.None
        over = true
        val armed = drag?.armed == true
        drag = null
        return when (axis) {
            Axis.PULL ->
                if (canPull && (armed || (velocityY >= rules.flingY && dy > rules.slop))) GestureEnd.Swipe(IslandSwipe.DOWN) else GestureEnd.None
            Axis.PUSH ->
                if (canPush && (armed || (velocityY <= -rules.flingY && -dy >= rules.swipeY))) GestureEnd.Swipe(IslandSwipe.UP) else GestureEnd.None
            Axis.SLIDE ->
                if (armed || (abs(dx) >= rules.swipeX && flungSideways(dx, velocityX))) GestureEnd.Swipe(horizontal(dx)) else GestureEnd.None
            Axis.UNDECIDED -> when {
                // Not far enough to hide the only activity by travel alone, but flung that way.
                context.surface == GestureSurface.PILL && context.loneActivity &&
                    abs(dx) >= rules.swipeX && abs(dx) > abs(dy) && flungSideways(dx, velocityX) ->
                    GestureEnd.Swipe(horizontal(dx))
                withinTap && isTap(dx, dy) -> GestureEnd.Tap
                else -> GestureEnd.None
            }
        }
    }

    private fun pull(dy: Float): Drag {
        val travelled = max(0f, dy - rules.slop)
        val travel = context.pullTravel
        return if (travel > 0f) {
            val progress = travelled / travel
            Drag(DragKind.PULL, min(progress, 1f), rules.rubberBand(travelled - travel), arm(progress, min(rules.commitFraction, rules.commitPull / travel), rules.hysteresis / travel))
        } else {
            Drag(DragKind.PULL, 0f, rules.rubberBand(travelled), canPull && arm(travelled, rules.swipeY, rules.hysteresis))
        }
    }

    private fun push(dy: Float): Drag {
        val travel = context.pushTravel
        if (!canPush || travel <= 0f) return Drag(DragKind.PUSH, 0f, 0f, false)
        val progress = min(max(0f, -dy - rules.slop) / travel, 1f)
        return Drag(DragKind.PUSH, progress, 0f, arm(progress, rules.commitFraction, rules.hysteresis / travel))
    }

    private fun slide(dx: Float): Drag {
        val travelled = max(0f, abs(dx) - rules.slop)
        val free = min(travelled, rules.deliberateX)
        val offset = free + rules.rubberBand(travelled - free)
        return Drag(DragKind.SLIDE, free / rules.deliberateX, offset * sign(dx), arm(abs(dx), rules.deliberateX, rules.hysteresis))
    }

    /**
     * Whether letting go at [value] completes the drag. It does from [threshold] on, and then
     * keeps doing so until the finger has come back [margin] behind it, so the tick and the
     * preview do not chatter under a finger that rests at the commit point. The margin is never
     * more than half the way back to the start.
     */
    private fun arm(value: Float, threshold: Float, margin: Float): Boolean {
        val release = threshold - min(max(margin, 0f), threshold / 2f)
        armed = value >= if (armed) release else threshold
        return armed
    }

    private fun switchTravel(): Float = when {
        context.surface == GestureSurface.CARD -> rules.deliberateX
        context.surface == GestureSurface.PILL && context.loneActivity -> rules.deliberateX
        else -> rules.swipeX
    }

    private fun flungSideways(dx: Float, velocityX: Float): Boolean =
        abs(velocityX) >= rules.flingX && sign(velocityX) == sign(dx)

    /** True while the finger has stayed close enough to its start for lifting it to be a tap. */
    private fun isTap(dx: Float, dy: Float): Boolean = abs(dx) < rules.swipeX && abs(dy) < rules.swipeY

    private fun horizontal(dx: Float) = if (dx < 0f) IslandSwipe.LEFT else IslandSwipe.RIGHT
}

/** The two bubbles of the status bar beside the pill. */
internal enum class StatusBubble { CLOCK, BATTERY }

/** The bubble at ([x], [y]), or null. A bubble is as short as the pill and answers as far above and below: [slopY]. */
internal fun StatusSlots.bubbleAt(x: Float, y: Float, slopY: Float): StatusBubble? = when {
    startCapsule?.inset(0f, -slopY)?.contains(x, y) == true -> StatusBubble.CLOCK
    endCapsule?.inset(0f, -slopY)?.contains(x, y) == true -> StatusBubble.BATTERY
    else -> null
}

/**
 * How far past its edges the body answers a touch. A pill is small and sits against the top edge,
 * so its target reaches [GestureRules.HIT_SLOP_DP] past it and is at least
 * [GestureRules.MIN_TARGET_DP] tall. The host keeps the same margin around a resting Island inside
 * its window, so the slop is never a place where a touch is swallowed without an answer.
 *
 * Between a pill and the bubbles of the status bar the gap is narrower than that, and a touch in
 * it belongs to what is underneath: such a pill answers up to its sides and no further. So does a card.
 */
internal fun IslandLayout.touchSlop(): Offset {
    // The slim capsule is narrow where a pill is short: the same slop, turned.
    if (isVertical) return slimHitSlop(pill, density)
    val slop = if (body.isEmpty) GestureRules.HIT_SLOP_DP * density else 0f
    return Offset(if (status == null) slop else 0f, max(slop, (GestureRules.MIN_TARGET_DP * density - pill.height) / 2f))
}

/** Where a finger landed inside the scene. */
internal enum class TouchPlace {
    /** On the body, or within its touch slop: the start of a gesture. */
    BODY,

    /** On a bubble, or where the body is still on its way to. Not the body's to answer, and not outside either. */
    OTHER,

    /** On nothing at all: the same as a touch outside the Island's window. */
    OUTSIDE,
}

/**
 * Sorts a touch at ([x], [y]) by what is under it. [body] is the body as it is drawn right now
 * and [target] where it will come to rest; both answer [slopX] and [slopY] past their edges.
 */
internal fun touchPlace(
    x: Float,
    y: Float,
    body: RectPx,
    target: RectPx,
    bubbles: List<RectPx>,
    slopX: Float,
    slopY: Float,
): TouchPlace = when {
    body.inset(-slopX, -slopY).contains(x, y) -> TouchPlace.BODY
    target.inset(-slopX, -slopY).contains(x, y) || bubbles.any { it.contains(x, y) } -> TouchPlace.OTHER
    else -> TouchPlace.OUTSIDE
}

/** True when what the body shows has just grown from a pill or a pop up into something with buttons. */
internal fun opensIntoCard(from: Stage?, fromOpened: Boolean, to: Stage?, toOpened: Boolean, fromRest: Boolean = false): Boolean = when {
    to == null -> false
    // The Island at rest, the status bar included, puts no stage up, yet a card it opens arrives under the finger all the same.
    from == null -> fromRest && to.family == StageFamily.EXPANDED
    to.family == StageFamily.EXPANDED -> from.family != StageFamily.EXPANDED
    to.family == StageFamily.ALERT -> toOpened && !(fromOpened && from.family == StageFamily.ALERT && from.id == to.id)
    else -> false
}

/**
 * Keeps a card that has just opened under a finger from being pressed by that same finger: the
 * pull, the hold or the tap ends where the card's buttons are about to be, and a button such as
 * "Decline" or "Cancel" must not take the tail end of the gesture, or the second tap of a double
 * tap, for a press.
 *
 * Taps are refused from the moment the expansion is committed until [quietMs] after the card has
 * come to rest. Times are any one monotonic clock, in milliseconds.
 */
internal class TapGuard(private val quietMs: Long = GestureRules.TAP_GUARD_MS) {
    private var openingSince = Long.MIN_VALUE
    private var quietUntil = Long.MIN_VALUE

    /** A card has just been told to open, by a pull, a hold, a tap or a screen reader. */
    fun onExpanding(now: Long) {
        openingSince = now
    }

    /** The body has come to rest. */
    fun onSettled(now: Long) {
        if (openingSince == Long.MIN_VALUE) return
        openingSince = Long.MIN_VALUE
        quietUntil = now + quietMs
    }

    fun allows(now: Long): Boolean {
        // An expansion that never reports back, because nothing opened after all, must not block for ever.
        if (openingSince != Long.MIN_VALUE && now - openingSince < MAX_OPENING_MS) return false
        return now >= quietUntil
    }

    private companion object {
        const val MAX_OPENING_MS = 1_200L
    }
}
