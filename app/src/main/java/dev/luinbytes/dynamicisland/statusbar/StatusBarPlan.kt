package dev.luinbytes.dynamicisland.statusbar

import dev.luinbytes.dynamicisland.geometry.IslandSizing

/**
 * The phone's state right of the camera, in drawing order. [rank] says who stays when
 * there is not room for all: the lowest number stays longest.
 */
enum class BarItem(val rank: Int, /** What the settings call it, or null when the user cannot take it off the bar. */ val optional: String? = null) {
    ALARM(10, "Alarm"),
    DO_NOT_DISTURB(8, "Do Not Disturb"),
    BLUETOOTH(9, "Bluetooth"),
    RINGER(7, "Vibrate and silent"),
    DATA_SAVER(12, "Data Saver"),
    VPN(11, "VPN"),
    HOTSPOT(6, "Hotspot"),
    AIRPLANE(1),
    WIFI(2),
    NETWORK(5, "5G and 4G"),
    ROAMING(4),
    SIGNAL(3),
    BATTERY(0),
    ;

    companion object {
        /** The items [names] name. A name from another version of Island names none. */
        fun named(names: Set<String>): Set<BarItem> = if (names.isEmpty()) emptySet() else entries.filterTo(HashSet()) { it.optional != null && it.name in names }
    }
}

/** What the pill around the camera carries at rest. */
sealed interface RestingContent

/** The apps with notifications: [faces] overlapping icons, then "+[more]". */
data class AppStack(val faces: Int, val more: Int, val widthDp: Float) : RestingContent

/** With no app icon to show, the clock left of the camera and right of it the [extras]: see [BarFacts.connection]. */
data class RestingClock(val widthDp: Float, val extras: StatusEnd?) : RestingContent

/** The bubble of the clock. Beside an activity it carries the [apps] as well. */
data class StatusStart(val apps: AppStack?, val widthDp: Float)

/** Status icons in a row: the bubble of the connection and the battery, or the [RestingClock.extras]. */
data class StatusEnd(val items: List<BarItem>, val widthDp: Float)

/**
 * What the Island could carry of the status bar, the fullest first. The layout takes the first of
 * each that fits. [resting] is for the pill between the two bubbles, which is free at rest. Beside
 * a [RestingClock] there is no bubble of the clock, and the other takes one of [besideClock].
 */
data class StatusRequest(
    val starts: List<StatusStart>,
    val ends: List<StatusEnd>,
    val resting: List<RestingContent> = emptyList(),
    val besideClock: List<StatusEnd> = emptyList(),
)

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

    /** What a phone's own bar writes beside the signal abroad. */
    const val ROAMING = "R"

    private val BESIDE_ACTIVITY = setOf(BarItem.BATTERY, BarItem.AIRPLANE, BarItem.WIFI, BarItem.NETWORK)

    /** The most app icons at rest. More apps than this give the last place to the count. */
    private const val RESTING_FACES = 3

    /**
     * Beside an [activity] there is the clock with one app, the connection and the battery, so
     * the bubbles stay small. At rest the clock has its bubble to itself, the apps go around the
     * camera, and the other bubble holds everything there is room for. Without an app to show there,
     * the clock goes around the camera too, with all but the connection in use and the battery.
     */
    fun request(facts: BarFacts, activity: Boolean, fontScale: Float): StatusRequest {
        val count = facts.apps.size
        val most = when {
            !facts.showApps -> 0
            activity -> minOf(count, 1)
            count <= RESTING_FACES -> count
            else -> RESTING_FACES - 1
        }
        val stacks = (most downTo 1).map { stack(it, count - it, fontScale) }
        val clock = text(facts.time, fontScale)
        val alone = StatusStart(null, clock)
        val starts = if (activity) stacks.map { StatusStart(it, clock + CLOCK_GAP_DP + it.widthDp) } + alone else listOf(alone)
        val ranked = facts.items.sortedBy(BarItem::rank)
        val wanted = if (activity) ranked.filter { it in BESIDE_ACTIVITY }.take(2) else ranked
        val ends = rows(wanted, facts, fontScale)
        if (activity) return StatusRequest(starts, ends)
        if (stacks.isNotEmpty()) return StatusRequest(starts, ends, stacks)
        val (extras, kept) = ranked.partition { it in facts.extras }
        val clocks = (rows(extras, facts, fontScale) + null).map { RestingClock(clock, it) }
        // Never the battery without the connection: there the clock keeps its bubble instead.
        val besideClock = rows(kept, facts, fontScale).filter { facts.connection.isEmpty() || it.items.any(facts.connection::contains) }
        return StatusRequest(starts, ends, clocks, besideClock)
    }

    /** The [ranked] items in one row, then without the last of them, down to the first alone. */
    private fun rows(ranked: List<BarItem>, facts: BarFacts, fontScale: Float) = (ranked.size downTo 1).map { size ->
        val items = ranked.take(size).sorted()
        StatusEnd(items, items.map { widthDp(it, facts, fontScale) }.sum() + (size - 1) * ITEM_GAP_DP)
    }

    private fun stack(faces: Int, more: Int, fontScale: Float) = AppStack(
        faces,
        more,
        FACE_DP + (faces - 1) * FACE_STEP_DP + if (more > 0) MORE_GAP_DP + text("+$more", fontScale) else 0f,
    )

    fun widthDp(item: BarItem, facts: BarFacts, fontScale: Float): Float = when (item) {
        BarItem.NETWORK -> text(facts.network, fontScale)
        BarItem.ROAMING -> text(ROAMING, fontScale)
        BarItem.SIGNAL -> SIGNAL_DP
        BarItem.WIFI -> WIFI_DP
        BarItem.BATTERY -> facts.battery?.let { BatteryShape.widthDp(it, fontScale) } ?: 0f
        else -> GLYPH_DP
    }

    private fun text(value: String, fontScale: Float) =
        IslandSizing.textWidthDp(value, IslandSizing.COMPACT_SP, fontScale, medium = true) + 1f
}

/** When the pill takes over from the phone's status bar. */
internal object StatusBarRule {
    /**
     * Only on an upright phone, and only where the Island is [drawable]. The hiding empties the
     * lock screen's bar too, so where the Island may not draw over the lock screen the phone's own
     * must stay whole. So it must in fullscreen apps, for when it is swiped into view.
     */
    fun replaces(on: Boolean, available: Boolean, drawable: Boolean, screenOn: Boolean, landscape: Boolean, barHidden: Boolean): Boolean =
        on && available && drawable && screenOn && !landscape && !barHidden
}
