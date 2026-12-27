package dev.luinbytes.dynamicisland.statusbar

import dev.luinbytes.dynamicisland.geometry.IslandSizing

/**
 * The phone's state right of the camera, in drawing order. [rank] says who stays when
 * there is not room for all: the lowest number stays longest.
 */
enum class BarItem(val rank: Int) {
    ALARM(10),
    DO_NOT_DISTURB(8),
    BLUETOOTH(9),
    RINGER(7),
    DATA_SAVER(12),
    VPN(11),
    HOTSPOT(6),
    AIRPLANE(1),
    WIFI(2),
    NETWORK(5),
    ROAMING(4),
    SIGNAL(3),
    BATTERY(0),
}

/** What shows left of the camera: the clock, then [faces] overlapping app icons, then "+[more]". */
data class StatusStart(val faces: Int, val more: Int, val widthDp: Float)

/** What shows right of the camera. */
data class StatusEnd(val items: List<BarItem>, val widthDp: Float)

/** What the Island could carry on its two sides, the fullest first. The layout takes the first of each that fits. */
data class StatusRequest(val starts: List<StatusStart>, val ends: List<StatusEnd>)

/** Which parts of the status bar the Island carries, and how wide they are. No Android types. */
internal object StatusBarPlan {
    const val FACE_DP = 19f

    /** Each app icon after the first: the rest of it lies over the one before. */
    const val FACE_STEP_DP = 12f
    const val CLOCK_GAP_DP = 6f
    const val MORE_GAP_DP = 3f
    const val ITEM_GAP_DP = 5f
    const val GLYPH_DP = 15f
    const val SIGNAL_DP = 16f
    const val WIFI_DP = 17f
    const val BATTERY_DP = 24f
    const val BOLT_DP = 7f

    /** What a phone's own bar writes beside the signal abroad. */
    const val ROAMING = "R"

    private val BESIDE_ACTIVITY = setOf(BarItem.BATTERY, BarItem.AIRPLANE, BarItem.WIFI, BarItem.NETWORK)

    /** The most app icons at rest. More apps than this give the last place to the count. */
    private const val RESTING_FACES = 3

    /**
     * Beside an [activity] there is the clock, one app, the connection and the battery, so the
     * capsules stay small. At rest they hold everything there is room for, or only the
     * clock and the battery when no app has a notification.
     */
    fun request(facts: BarFacts, activity: Boolean, fontScale: Float): StatusRequest {
        val count = facts.apps.size
        val most = when {
            activity -> minOf(count, 1)
            count <= RESTING_FACES -> count
            else -> RESTING_FACES - 1
        }
        val starts = (most downTo 0).map { start(facts.time, it, if (it == 0) 0 else count - it, fontScale) }
        val ranked = facts.items.sortedBy(BarItem::rank)
        val wanted = when {
            activity -> ranked.filter { it in BESIDE_ACTIVITY }.take(2)
            count == 0 -> ranked.filter { it == BarItem.BATTERY }
            else -> ranked
        }
        val ends = (wanted.size downTo 1).map { size ->
            val items = wanted.take(size).sorted()
            StatusEnd(items, items.map { widthDp(it, facts, fontScale) }.sum() + (size - 1) * ITEM_GAP_DP)
        }
        return StatusRequest(starts, ends)
    }

    private fun start(time: String, faces: Int, more: Int, fontScale: Float): StatusStart {
        var width = text(time, fontScale)
        if (faces > 0) width += CLOCK_GAP_DP + FACE_DP + (faces - 1) * FACE_STEP_DP
        if (more > 0) width += MORE_GAP_DP + text("+$more", fontScale)
        return StatusStart(faces, more, width)
    }

    fun widthDp(item: BarItem, facts: BarFacts, fontScale: Float): Float = when (item) {
        BarItem.NETWORK -> text(facts.network, fontScale)
        BarItem.ROAMING -> text(ROAMING, fontScale)
        BarItem.SIGNAL -> SIGNAL_DP
        BarItem.WIFI -> WIFI_DP
        BarItem.BATTERY -> BATTERY_DP + if (facts.battery?.charging == true) BOLT_DP else 0f
        else -> GLYPH_DP
    }

    private fun text(value: String, fontScale: Float) =
        IslandSizing.textWidthDp(value, IslandSizing.COMPACT_SP, fontScale, medium = true) + 1f
}

/** When the pill takes over from the phone's status bar. */
internal object StatusBarRule {
    /**
     * Only on an unlocked, upright phone. The lock screen has a status bar of its own that the
     * hiding would also empty, and in fullscreen apps the phone's bar must be whole for when it
     * is swiped into view.
     */
    fun replaces(on: Boolean, available: Boolean, screenOn: Boolean, locked: Boolean, landscape: Boolean, barHidden: Boolean): Boolean =
        on && available && screenOn && !locked && !landscape && !barHidden
}
