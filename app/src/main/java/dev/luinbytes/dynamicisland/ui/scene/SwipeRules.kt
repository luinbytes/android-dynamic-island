package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandSwipe
import kotlin.math.abs
import kotlin.math.sign

/**
 * What a moving finger on the Island means, in pixels. Kept apart from the pointer plumbing so
 * the thresholds can be tested without a device.
 *
 * A sideways swipe usually switches activity and fires after [swipeX]. When it would hide the
 * only activity instead (`deliberate`), it needs [deliberateX] of travel, or a fling of at least
 * [flingX] per second in the same direction once past [swipeX]. That way a sloppy tap or the
 * start of a pull down never hides it by accident.
 */
internal class SwipeRules(
    private val swipeX: Float,
    private val swipeY: Float,
    private val deliberateX: Float,
    private val flingX: Float,
) {
    /** While the finger is down: the swipe it has become, or null while it is still undecided. */
    fun onMove(dx: Float, dy: Float, deliberate: Boolean): IslandSwipe? {
        val needX = if (deliberate) deliberateX else swipeX
        return when {
            abs(dx) >= needX && abs(dx) > abs(dy) -> horizontal(dx)
            abs(dy) >= swipeY && abs(dy) >= abs(dx) -> if (dy < 0f) IslandSwipe.UP else IslandSwipe.DOWN
            else -> null
        }
    }

    /** As the finger lifts: a fling that completes a deliberate sideways swipe, or null. */
    fun onLift(dx: Float, dy: Float, velocityX: Float, deliberate: Boolean): IslandSwipe? {
        if (!deliberate) return null
        val sideways = abs(dx) >= swipeX && abs(dx) > abs(dy)
        val flung = abs(velocityX) >= flingX && sign(velocityX) == sign(dx)
        return if (sideways && flung) horizontal(dx) else null
    }

    /** True while the finger has stayed close enough to its start for lifting it to be a tap. */
    fun isTap(dx: Float, dy: Float): Boolean = abs(dx) < swipeX && abs(dy) < swipeY

    private fun horizontal(dx: Float) = if (dx < 0f) IslandSwipe.LEFT else IslandSwipe.RIGHT

    companion object {
        const val SWIPE_X_DP = 24f
        const val SWIPE_Y_DP = 20f
        const val DELIBERATE_X_DP = 56f
        const val FLING_X_DP_PER_S = 800f
    }
}
