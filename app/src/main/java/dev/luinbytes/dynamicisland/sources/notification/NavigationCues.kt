package dev.luinbytes.dynamicisland.sources.notification

import android.annotation.SuppressLint
import android.app.Notification

/**
 * What a navigation app's notification says, read apart. Each part is null when the
 * notification does not say it.
 *
 * @property instruction what to do next, such as "Turn left onto Main St"
 * @property distance how far away that is, as the app wrote it, such as "200 m"
 * @property meters [distance] in metres, or null when it is not a distance [NavigationCues.meters] can read
 * @property eta when the trip ends, as the app wrote it
 */
data class NavigationCue(
    val instruction: String?,
    val distance: String?,
    val meters: Double?,
    val eta: String?,
)

/**
 * Recognises and reads directions. Android has no field for a turn, so this goes by what Google
 * Maps posts: one of the title and the text is the distance and the other the instruction, the
 * sub text is the time of arrival, and on Android 16 the short critical text is the distance as
 * well. The rules follow the open source Essentials app. Pure, no platform calls.
 *
 * The category name is a plain string compiled into this class, so it is safe on any Android version.
 */
@SuppressLint("InlinedApi")
object NavigationCues {

    /** The Island opens for a turn once it is this close. */
    const val TURN_THRESHOLD_M = 200.0

    /** Further away than this many thresholds, the same instruction counts as a turn still to come. */
    const val REARM_FACTOR = 1.5

    private val UNIT_METERS = mapOf(
        "km" to 1000.0, "m" to 1.0, "mi" to 1609.344, "ft" to 0.3048, "yd" to 0.9144,
        "км" to 1000.0, "м" to 1.0,
        "公里" to 1000.0, "千米" to 1000.0, "公尺" to 1.0, "米" to 1.0,
    )

    // A number with its unit. Thousands may be grouped with commas or with spaces, as many
    // languages write "1 200 m", and many put a no-break space before the unit. A number is
    // read whole or not at all, and a unit followed by another letter is a word ("5 min" is
    // not five metres).
    private const val NUMBER = """(\d{1,3}(?:[,\u0020\u00A0\u202F]\d{3})+(?![\d.,])|\d+(?:[.,]\d+)?)"""
    private val UNIT = UNIT_METERS.keys.sortedByDescending { it.length }.joinToString("|")
    private val DISTANCE = Regex(
        """(?<![\d.,])$NUMBER[\s\u00A0\u202F]?($UNIT)(?!\p{L})""",
        RegexOption.IGNORE_CASE,
    )

    // A line that is nothing but a distance, such as "200 m". "Turn left in 100 m" is an instruction.
    private val DISTANCE_LINE = Regex("""\s*${DISTANCE.pattern}\s*""", RegexOption.IGNORE_CASE)
    private val GROUPED = Regex("""\d{1,3}(?:[,\u0020\u00A0\u202F]\d{3})+""")
    private val GROUP_SEPARATORS = Regex("""[,\u0020\u00A0\u202F]""")

    /**
     * Directions: the navigation category, or an ongoing notification on a channel named for
     * navigation. Google Maps posts on `navigation_notification_channel` and
     * `primary_navigation_channel_v1` and `_v2`, often with no category at all.
     */
    fun isNavigation(facts: NotificationFacts): Boolean =
        facts.category == Notification.CATEGORY_NAVIGATION ||
            (facts.isOngoing && facts.channelId?.contains("navigation", ignoreCase = true) == true)

    /**
     * Whichever of the title and the text is a distance is the distance, and the other is the
     * instruction. The short critical text is the distance whenever there is one. The sub text
     * is the time of arrival, and when neither line is a distance the text stands in for it.
     */
    fun parse(facts: NotificationFacts): NavigationCue {
        val title = facts.title.orNullIfBlank()
        val text = facts.text.orNullIfBlank()
        val titleIsDistance = isDistance(title)
        val textIsDistance = !titleIsDistance && isDistance(text)
        val distance = facts.shortCriticalText.orNullIfBlank() ?: when {
            titleIsDistance -> title
            textIsDistance -> text
            else -> null
        }
        return NavigationCue(
            instruction = when {
                titleIsDistance -> text
                textIsDistance -> title
                else -> title ?: text
            },
            distance = distance,
            meters = meters(distance),
            eta = facts.subText.orNullIfBlank() ?: text.takeIf { title != null && !titleIsDistance && !textIsDistance },
        )
    }

    /**
     * The first distance in [text], in metres: "1.2 km", "1,2 km", "0.3 mi", "1,200 ft".
     * A comma before exactly three digits groups thousands; any other comma is a decimal point.
     */
    fun meters(text: String?): Double? {
        val match = DISTANCE.find(text ?: return null) ?: return null
        val (number, unit) = match.destructured
        val perUnit = UNIT_METERS[unit.lowercase()] ?: return null
        val plain = if (GROUPED.matches(number)) number.replace(GROUP_SEPARATORS, "") else number.replace(',', '.')
        return plain.toDoubleOrNull()?.times(perUnit)
    }

    private fun isDistance(line: String?): Boolean = line != null && DISTANCE_LINE.matches(line)

    /** Which instruction the Island last opened for, as a hash, and whether it did. No text. */
    data class TurnMemory(val instructionHash: Int, val opened: Boolean)

    /** [open] says whether the Island opens for this post. [memory] is what to remember for the next one. */
    data class TurnStep(val open: Boolean, val memory: TurnMemory)

    /**
     * Opens the Island once per instruction, when the turn is [thresholdMeters] away or closer.
     * A new instruction is a new turn. The same instruction seen again from further than
     * [REARM_FACTOR] thresholds away is a new turn too: a roundabout taken twice, or a route
     * that says "Turn right" at two corners in a row.
     *
     * @param previous what the last post under this key left behind, or null when it is the first
     */
    fun approach(previous: TurnMemory?, cue: NavigationCue, thresholdMeters: Double = TURN_THRESHOLD_M): TurnStep {
        val instruction = cue.instruction.hashCode()
        val meters = cue.meters
        val done = previous != null &&
            previous.opened &&
            previous.instructionHash == instruction &&
            (meters == null || meters <= thresholdMeters * REARM_FACTOR)
        val open = !done && meters != null && meters <= thresholdMeters
        return TurnStep(open, TurnMemory(instruction, opened = done || open))
    }
}
