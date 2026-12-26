package dev.luinbytes.dynamicisland.statusbar

import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.max
import kotlin.math.min

/**
 * What can stand right of the Island, in drawing order. [rank] says who stays when there is not
 * room for all: the lowest number stays longest.
 */
internal enum class BarItem(val rank: Int) {
    ALARM(8),
    DO_NOT_DISTURB(6),
    BLUETOOTH(7),
    RINGER(5),
    VPN(9),
    AIRPLANE(1),
    WIFI(2),
    NETWORK(4),
    SIGNAL(3),
    BATTERY(0),
}

/** A stretch of the status bar that nothing else occupies, in display pixels. */
internal data class BarZone(val left: Float, val right: Float) {
    val width: Float get() = max(0f, right - left)
}

/** What is drawn left of the Island: the clock, then [icons] notification icons, then a dot for the rest. */
internal data class LeftPlan(val clock: Boolean, val icons: Int, val dot: Boolean)

/** Where the status bar's own content goes, around whatever the Island is doing. No Android types. */
internal object StatusBarPlan {
    /**
     * The free stretch on each side of [obstacles]: the Island with its bubbles, and the camera.
     * [dot] is Android's camera and microphone dot at one end of the bar, which that side stops
     * short of. With the camera in a corner, or nothing in the way, the free part is shared out between
     * the two sides.
     */
    fun zones(
        widthPx: Float,
        barHeightPx: Float,
        padPx: Float,
        gapPx: Float,
        obstacles: List<RectPx>,
        dot: RectPx? = null,
    ): Pair<BarZone, BarZone> {
        val dotAtEnd = dot != null && dot.centerX > widthPx / 2f
        val start = if (dot != null && !dotAtEnd) max(padPx, dot.right + gapPx) else padPx
        val end = if (dot != null && dotAtEnd) min(widthPx - padPx, dot.left - gapPx) else widthPx - padPx
        val inBar = obstacles.filter { !it.isEmpty && it.top < barHeightPx && it.bottom > 0f }
        if (inBar.isEmpty()) return split(start, end, gapPx)
        val left = BarZone(start, inBar.minOf { it.left } - gapPx)
        val right = BarZone(inBar.maxOf { it.right } + gapPx, end)
        return when {
            left.width < widthPx * CORNER && right.width > widthPx / 2f -> split(max(start, right.left), end, gapPx)
            right.width < widthPx * CORNER && left.width > widthPx / 2f -> split(start, min(end, left.right), gapPx)
            else -> left to right
        }
    }

    private fun split(start: Float, end: Float, gapPx: Float): Pair<BarZone, BarZone> {
        val middle = (start + end) / 2f
        return BarZone(start, middle - gapPx / 2f) to BarZone(middle + gapPx / 2f, end)
    }

    /** The clock first, then as many of [count] icons as fit, giving one up for the dot when some do not. */
    fun left(zone: BarZone, clockPx: Float, iconPx: Float, gapPx: Float, dotPx: Float, count: Int): LeftPlan {
        if (clockPx > zone.width) return LeftPlan(clock = false, icons = 0, dot = false)
        val room = zone.width - clockPx
        val all = count * (gapPx + iconPx)
        if (all <= room) return LeftPlan(clock = true, icons = count, dot = false)
        val forIcons = room - gapPx - dotPx
        if (forIcons < 0f) return LeftPlan(clock = true, icons = 0, dot = false)
        return LeftPlan(clock = true, icons = (forIcons / (gapPx + iconPx)).toInt(), dot = true)
    }

    /** The left edge of every item that fits in [zone], packed against its right end. */
    fun right(zone: BarZone, widths: Map<BarItem, Float>, gapPx: Float): Map<BarItem, Float> {
        val kept = mutableSetOf<BarItem>()
        var used = 0f
        for (item in widths.keys.sortedBy(BarItem::rank)) {
            val next = used + widths.getValue(item) + if (kept.isEmpty()) 0f else gapPx
            // Stops at the first that does not fit, so a small unimportant icon never outlives a bigger important one.
            if (next > zone.width) break
            kept += item
            used = next
        }
        var x = zone.right
        val placed = LinkedHashMap<BarItem, Float>()
        for (item in BarItem.entries.reversed()) {
            if (item !in kept) continue
            x -= widths.getValue(item)
            placed[item] = x
            x -= gapPx
        }
        return placed
    }

    /** A side this much narrower than the screen has the camera in its corner. */
    private const val CORNER = 0.15f
}

/** When Island's own bar takes the place of the phone's. */
internal object StatusBarRule {
    /**
     * Only on an unlocked, upright phone. The lock screen has a status bar of its own that the
     * hiding would also empty, and in fullscreen apps the phone's bar must be whole for when it
     * is swiped into view.
     */
    fun replaces(on: Boolean, available: Boolean, screenOn: Boolean, locked: Boolean, landscape: Boolean, barHidden: Boolean): Boolean =
        on && available && screenOn && !locked && !landscape && !barHidden
}
