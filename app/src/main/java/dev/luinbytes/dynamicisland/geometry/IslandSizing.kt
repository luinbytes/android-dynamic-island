package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandPresentation
import kotlin.math.max

/** Size hints shared by the geometry and the renderer so both agree without measuring. */
object IslandSizing {
    const val ICON_DP = 20f
    const val MIN_PILL_HEIGHT_DP = 30f
    const val MAX_PILL_HEIGHT_DP = 44f
    const val SENSOR_PAD_DP = 5f

    /** Black between the end of the pill and its content. */
    const val END_PAD_DP = 8f

    /** Black between the sensor and the content beside it in the pill. */
    const val SENSOR_GAP_DP = 4f

    /** Between leading and trailing content where no sensor separates them. */
    const val CONTENT_GAP_DP = 8f
    const val BUBBLE_GAP_DP = 6f

    /** The icon of a bubble. Smaller than the pill's, so a round bubble keeps black around it. */
    const val BUBBLE_ICON_DP = 16f

    /** Between the icon and the reading of a bubble that carries one. */
    const val BUBBLE_TEXT_GAP_DP = 4f

    /** The ring of a [IslandAccessory.Battery] in the pill, across, and the black before its number. */
    const val BATTERY_RING_DP = 18f
    const val BATTERY_GAP_DP = 5f

    /**
     * The widest a bubble gets when it spells out what its activity is doing. What needs more
     * stays a circle: a row of side shapes wider than the pill they belong to reads as chunky.
     */
    const val MAX_BUBBLE_CAPSULE_DP = 72f

    /**
     * Beside a centred camera, a widened bubble ends at least this far from the nearer side of
     * the screen. That is where the phone draws its clock and its status icons, and a circle is
     * all that may reach in there.
     */
    const val STATUS_KEEP_OUT_DP = 72f

    /** A bubble spells out a label of at most this many characters. Android's own status chip has the same rule. */
    const val BUBBLE_LABEL_MAX_CHARS = 6
    const val SCREEN_MARGIN_DP = 4f

    /** Black at the round ends of a status bar capsule beside the pill, outside its text. */
    const val STATUS_CAPSULE_PAD_DP = 11f

    /** The least of it, where the clock or the battery would not fit beside a wide notch otherwise. */
    const val STATUS_CAPSULE_MIN_PAD_DP = 4f

    /**
     * The most of the screen's width the Island takes with a status bar capsule on each side, at
     * rest and beside an activity. At rest the bare pill is wide for what it holds, and the
     * capsules carry more.
     */
    const val STATUS_REST_SHARE = 0.84f
    const val STATUS_BESIDE_SHARE = 0.76f

    /**
     * The same where the resting pill carries the clock, measured evenly around the camera. Only
     * its one long side comes near it, and that ends about where a phone's own battery does.
     */
    const val STATUS_CLOCK_SHARE = 0.92f

    /** What each side of a wide notch may still take, the gap included: Wi-Fi and the battery fit. */
    const val STATUS_NOTCH_SIDE_DP = 80f

    /** With "Balanced sides" off, the share of the difference between a pill's two sides that its shorter side gains. */
    const val SOFT_PAD_SHARE = 0.5f

    /** Sides that differ by less than this read as even and are left alone. As much as [CONTENT_GAP_DP]. */
    const val SOFT_PAD_MIN_DIFFERENCE_DP = CONTENT_GAP_DP

    /** Soft padding makes no pill wider than this share of the screen, or than this much either side of a wide notch. */
    const val SOFT_PAD_MAX_SHARE = 0.64f
    const val SOFT_PAD_MIN_SIDE_DP = 72f
    const val CARD_MARGIN_DP = 10f
    const val CARD_MAX_WIDTH_DP = 400f

    /** A pop up is never wider than the card it opens into, and only as wide as its longest line needs. */
    const val ALERT_MAX_WIDTH_DP = CARD_MAX_WIDTH_DP

    /**
     * The roundest a card's corners get, and their radius where the display does not report its
     * own corners. A card is a card, not a pill: display sized corners on a short card would
     * turn its ends into half circles.
     */
    const val MAX_CARD_RADIUS_DP = 28f
    const val CARD_RADIUS_DP = MAX_CARD_RADIUS_DP
    const val MIN_CARD_RADIUS_DP = 24f

    /**
     * A card's corners never take more than this share of its height, so more than a third of
     * each end stays straight and a two row pop up reads as a small card. Only a pill is a stadium.
     */
    const val CARD_RADIUS_HEIGHT_SHARE = 0.32f

    /** The least black either side of the card content. */
    const val CARD_PAD_DP = 16f

    /** The side padding as a share of the corner radius, so content never sits in the curve's shoulder. */
    const val CARD_PAD_RADIUS_SHARE = 0.55f

    /**
     * Black either side of the content of a card on this display. Every row of the card, the
     * header included, starts and ends at this distance from the card's edges.
     */
    fun cardPadDp(display: DisplaySpec): Float = max(CARD_PAD_DP, CARD_PAD_RADIUS_SHARE * cardRadiusDp(display))

    /** Black between a pulled in card and the far side of the camera it reaches out to. */
    const val CARD_SENSOR_PAD_DP = 8f

    /** Black under the last thing drawn in a card: the side padding less 2 dp, which reads as the same. */
    const val CARD_BOTTOM_PAD_DP = CARD_PAD_DP - 2f

    /**
     * Black above the header of a card on a display with no camera in the row. Nothing sets the
     * header's line there, so the top follows the same rhythm as the bottom.
     */
    const val CARD_TOP_PAD_DP = CARD_BOTTOM_PAD_DP

    /** The least black between the sensor and the card content under it. */
    const val BODY_DROP_DP = 2f

    /** Between the header line and the first line under it, where the sensor does not ask for more. */
    const val HEADER_TO_BODY_DP = 4f

    /** The least room either half of a card's header gets: an icon and a few letters, or a clock. */
    const val HEADER_SIDE_DP = 36f

    /** Between two rows of a card. */
    const val ROW_GAP_DP = 8f

    /** Black between the sensor and the header content beside it in a card. */
    const val HEADER_GAP_DP = 8f
    const val HEADER_ICON_DP = 16f

    /** Room for the header icon and a name such as "Messages" beside the sensor. */
    const val HEADER_LABEL_DP = 84f

    /** The header row of a card whose sensor leaves no room beside it. */
    const val HANGING_HEADER_DP = 24f
    const val IDLE_MIN_WIDTH_DP = 86f
    const val MIN_REGION_DP = 20f
    const val ATTACHED_RADIUS_DP = 20f

    /** How many faces of the unread stack a pill shows, and how many rows its card lists. */
    const val UNREAD_SHOWN = 3

    /** Each face after the first of the unread stack on a pill: the rest of it hides under the next. */
    const val FACE_STEP_DP = 13f

    /** An app's logo standing in for a face without a photo, as a share of the face. */
    const val FACE_LOGO = 0.65f

    /** The black disc on the edge of a photo that holds its app's logo, as a share of the face. */
    const val FACE_BADGE = 0.6f

    /** The logo on that disc, as a share of the disc. */
    const val BADGE_LOGO = 0.75f

    /** Between the last face and the count of the conversations that got no face. */
    const val FACE_COUNT_GAP_DP = 3f

    /** Between an activity's own reading and the unread faces riding after it. */
    const val FACES_GAP_DP = 6f

    /**
     * Width of the unread stack's faces on a pill: up to [UNREAD_SHOWN] overlapping circles of
     * [ICON_DP], then "+N" for the rest. Zero for none.
     */
    fun unreadFacesDp(count: Int, fontScale: Float = 1f): Float {
        if (count <= 0) return 0f
        val faces = count.coerceAtMost(UNREAD_SHOWN)
        val stack = ICON_DP + (faces - 1) * FACE_STEP_DP
        val more = count - faces
        if (more <= 0) return stack
        return stack + FACE_COUNT_GAP_DP + textWidthDp("+$more", COMPACT_SP, fontScale, medium = true) + 1f
    }

    /** The widest trailing element a pill carries. Longer text is scaled down to fit. */
    const val MAX_ACCESSORY_DP = 96f

    /** A ring with words after it, as on the pill of a Do Not Disturb Island turned on: smaller, so the words lead. */
    const val LABELLED_RING_DP = 16f
    const val LABELLED_RING_GAP_DP = 5f

    /** The widest name a widened pill spells out before it is cut short. */
    const val MAX_WING_LABEL_DP = 150f

    /**
     * The widest name a pill on its own spells out after its icon, such as "Design standup",
     * before it is cut short. Narrower than a wing's, because the pill stays up for a while.
     */
    const val MAX_PILL_LABEL_DP = 96f

    /** The widest the title and artist of a song peek get before they are cut short. */
    const val MAX_PEEK_TEXT_DP = 120f

    // The song peek's two lines beside the camera: the title over the artist.
    const val PEEK_TITLE_SP = 12f
    const val PEEK_TITLE_LINE_SP = 14f
    const val PEEK_TEXT_SP = 11f
    const val PEEK_TEXT_LINE_SP = 13f

    /** Black above and below the two lines of a song peek, at the least. */
    private const val PEEK_PAD_DP = 4f

    // The type scale, in sp. Line heights are what a card reserves for one line of each.
    const val TITLE_SP = 15f
    const val TITLE_LINE_SP = 20f
    const val TEXT_SP = 13f
    const val TEXT_LINE_SP = 18f
    const val HEADER_SP = 12f
    const val HEADER_LINE_SP = 16f
    const val COMPACT_SP = 13f

    /** The system text scales the Island follows; beyond them the cards would no longer fit. */
    const val MIN_FONT_SCALE = 0.85f
    const val MAX_FONT_SCALE = 1.15f

    fun fontScale(system: Float): Float =
        if (system.isNaN()) 1f else system.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)

    /**
     * Card corners that run parallel to the display's own, where the display reports them, but
     * never rounder than [MAX_CARD_RADIUS_DP]. [IslandGeometry.layout] also keeps the radius
     * under [CARD_RADIUS_HEIGHT_SHARE] of the height of the card it lays out.
     */
    fun cardRadiusDp(display: DisplaySpec): Float {
        val corner = display.cornerRadiusPx ?: return CARD_RADIUS_DP
        return (corner / display.density - CARD_MARGIN_DP).coerceIn(MIN_CARD_RADIUS_DP, MAX_CARD_RADIUS_DP)
    }

    /**
     * About how wide one line of [text] is, in dp. The geometry cannot measure text, so this adds
     * up typical glyph widths of the platform's sans; it lands within a few percent for Latin
     * text and leans wide for everything else.
     */
    fun textWidthDp(text: String, sizeSp: Float, fontScale: Float = 1f, medium: Boolean = false): Float {
        var em = 0f
        for (char in text) em += glyphEm(char)
        return em * sizeSp * fontScale(fontScale) * if (medium) 1.03f else 1f
    }

    private fun glyphEm(char: Char): Float = when (char) {
        in '0'..'9' -> 0.57f
        ' ', '.', ',', ':', ';', '\'', '|', '!', 'i', 'j', 'l', 'I' -> 0.26f
        'f', 'r', 't', '-', '(', ')', '[', ']', '/', '"', '*' -> 0.36f
        'm', 'w' -> 0.82f
        'M', 'W' -> 0.89f
        '%', '&' -> 0.74f
        '@' -> 0.9f
        in 'a'..'z' -> 0.55f
        in 'A'..'Z' -> 0.64f
        else -> if (char.code < 0x250) 0.58f else 1f
    }

    /** Width of a running clock that shows [seconds], or of "00:00" when that is not known. */
    private fun clockWidthDp(seconds: Long?, fontScale: Float): Float {
        val text = when {
            seconds == null -> "00:00"
            seconds < 600L -> "0:00"
            seconds < 3_600L -> "00:00"
            seconds < 36_000L -> "0:00:00"
            else -> "00:00:00"
        }
        return textWidthDp(text, COMPACT_SP, fontScale, medium = true) + 1f
    }

    /** Width of a [MinuteClock] reading of up to [minutes], or of "00 min" when that is not known. */
    private fun minuteClockWidthDp(minutes: Long?, fontScale: Float): Float {
        val text = when {
            minutes == null -> "00 min"
            minutes < 10L -> "0 min"
            minutes < 60L -> "00 min"
            minutes < 600L -> "0 h 00 min"
            else -> "00 h 00 min"
        }
        return textWidthDp(text, COMPACT_SP, fontScale, medium = true) + 1f
    }

    /**
     * Width of the compact trailing element.
     *
     * @param nowElapsedRealtime lets a clock take only the room its current reading needs.
     * @param minutes true where a clock reads to the minute, as on the pill of a still Island: see [MinuteClock].
     */
    fun accessoryWidthDp(
        accessory: IslandAccessory,
        fontScale: Float = 1f,
        nowElapsedRealtime: Long? = null,
        minutes: Boolean = false,
    ): Float = when (accessory) {
        IslandAccessory.None -> 0f
        is IslandAccessory.Label ->
            (textWidthDp(accessory.text, COMPACT_SP, fontScale, medium = true) + 1f).coerceIn(14f, MAX_ACCESSORY_DP)
        // A countdown only ever gets shorter, so what fits now fits until it ends.
        is IslandAccessory.Countdown -> if (minutes) {
            minuteClockWidthDp(nowElapsedRealtime?.let { MinuteClock.minutesLeft(accessory.endElapsedRealtime - it) }, fontScale)
        } else {
            clockWidthDp(nowElapsedRealtime?.let { (accessory.endElapsedRealtime - it + 999L) / 1000L }, fontScale)
        }
        // A stopwatch grows, so it gets room for ten minutes from the start.
        is IslandAccessory.Stopwatch -> if (minutes) {
            minuteClockWidthDp(
                nowElapsedRealtime?.let { max(10L, MinuteClock.minutesSince(it - accessory.startElapsedRealtime) + 1L) },
                fontScale,
            )
        } else {
            clockWidthDp(nowElapsedRealtime?.let { max(600L, (it - accessory.startElapsedRealtime) / 1000L + 60L) }, fontScale)
        }
        is IslandAccessory.Frozen ->
            (textWidthDp(accessory.text, COMPACT_SP, fontScale, medium = true) + 1f).coerceIn(MIN_REGION_DP, MAX_ACCESSORY_DP)
        is IslandAccessory.Ring -> accessory.label?.let {
            (LABELLED_RING_DP + LABELLED_RING_GAP_DP + textWidthDp(it, COMPACT_SP, fontScale, medium = true) + 1f)
                .coerceAtMost(MAX_ACCESSORY_DP)
        } ?: ICON_DP
        is IslandAccessory.Waveform -> 23f
        is IslandAccessory.Glyph -> ICON_DP
        is IslandAccessory.Battery -> BATTERY_RING_DP + BATTERY_GAP_DP +
            textWidthDp(IslandCards.percentLabel(accessory.fraction), COMPACT_SP, fontScale, medium = true) + 1f
    }

    /**
     * How wide the first bubble is when it shows [accessory] beside its icon, or zero when it
     * stays a circle: for anything that is not a clock or a short label, and for a reading that
     * would need more than [MAX_BUBBLE_CAPSULE_DP]. The black at both ends is the pill's own.
     */
    fun bubbleCapsuleWidthDp(
        accessory: IslandAccessory,
        fontScale: Float = 1f,
        nowElapsedRealtime: Long? = null,
        minutes: Boolean = false,
    ): Float {
        val spelled = when (accessory) {
            is IslandAccessory.Countdown, is IslandAccessory.Stopwatch -> true
            is IslandAccessory.Frozen -> accessory.text.isNotBlank()
            is IslandAccessory.Label -> accessory.text.isNotBlank() && accessory.text.length <= BUBBLE_LABEL_MAX_CHARS
            else -> false
        }
        if (!spelled) return 0f
        val width = END_PAD_DP + BUBBLE_ICON_DP + BUBBLE_TEXT_GAP_DP +
            accessoryWidthDp(accessory, fontScale, nowElapsedRealtime, minutes) + END_PAD_DP
        return if (width <= MAX_BUBBLE_CAPSULE_DP) width else 0f
    }

    /** The far side of a pill: its own reading, then the unread faces, with a gap where there are both. */
    fun compactTrailingDp(readingDp: Float, facesDp: Float): Float =
        if (readingDp > 0f && facesDp > 0f) readingDp + FACES_GAP_DP + facesDp else readingDp + facesDp

    /** Width of a widened pill's leading side: the icon and the name beside it, cut at [maxLabelDp]. */
    fun wingLeadingDp(label: String, fontScale: Float = 1f, maxLabelDp: Float = MAX_WING_LABEL_DP): Float {
        if (label.isBlank()) return ICON_DP
        val text = (textWidthDp(label, COMPACT_SP, fontScale, medium = true) + 1f).coerceAtMost(maxLabelDp)
        return ICON_DP + WING_ICON_GAP_DP + text
    }

    /**
     * The name a pill in [mode] shows after its icon, or null for the icon alone. Only a pill on
     * its own has one: beside bubbles the room goes to them. See [IslandContent.pillLabel].
     */
    fun pillLabel(mode: IslandPresentation, content: IslandContent?): String? =
        content?.pillLabel?.trim()?.takeIf { it.isNotEmpty() && mode == IslandPresentation.COMPACT }

    const val WING_ICON_GAP_DP = 6f

    /** How tall a row has to be to carry the lines of a song peek. */
    fun peekRowDp(plan: CardPlan, fontScale: Float = 1f): Float {
        val lines = PEEK_TITLE_LINE_SP + if (plan.text != null) PEEK_TEXT_LINE_SP else 0f
        return lines * fontScale(fontScale) + 2f * PEEK_PAD_DP
    }

    /**
     * Width of a widened pill's trailing side: the value, then the button when there is one, or
     * the two lines of a song peek.
     */
    fun wingTrailingDp(
        plan: CardPlan,
        fontScale: Float = 1f,
        nowElapsedRealtime: Long? = null,
        measure: TextWidth = TextWidth.Estimate,
    ): Float {
        plan.title?.let { title ->
            val titleDp = measure.widthDp(title, PEEK_TITLE_SP, fontScale, true, false)
            val textDp = plan.text?.let { measure.widthDp(it, PEEK_TEXT_SP, fontScale, false, false) } ?: 0f
            return (max(titleDp, textDp) + IslandCards.MEASURE_SLACK_DP).coerceAtMost(MAX_PEEK_TEXT_DP)
        }
        val value = accessoryWidthDp(plan.value, fontScale, nowElapsedRealtime)
        val chip = plan.chip?.let { IslandCards.chipWidthDp(it, fontScale) } ?: return value
        return if (value > 0f) value + IslandCards.CHIP_GAP_DP + chip else chip
    }

    /**
     * The layout request for a snapshot's current presentation.
     *
     * @param content what is drawn, already redacted when [redacted]
     * @param bodyWidthDp the width a card's content gets on this display, which decides how its
     * text wraps. See [IslandGeometry.cardBodyWidthDp].
     * @param opened true for a pop up the user pulled open. See [IslandCards.plan].
     * @param headerWidthDp the room beside the camera for a card's icon and name. See
     * [IslandGeometry.cardHeaderWidthDp].
     * @param bodyRoomDp the height a card's content can take. See [IslandGeometry.cardBodyRoomDp].
     * @param measure how wide a line of text really is, which decides how narrow a pop up can
     * be. Without one the estimate of [textWidthDp] stands in.
     * @param firstBubbleWidthDp how wide the first bubble would like to be, from
     * [bubbleCapsuleWidthDp]. Zero for a circle.
     * @param composing true while the reply field of a pulled open pop up is open. See [IslandCards.plan].
     * @param minutes true when the pill's clock reads to the minute, on a still Island. Cards keep the seconds.
     * @param unreadFaces how many conversations of the unread stack the pill carries on its far
     * side, after its own reading. See [unreadFacesDp].
     */
    fun request(
        mode: IslandPresentation,
        content: IslandContent?,
        bubbleCount: Int,
        bodyWidthDp: Float = CARD_MAX_WIDTH_DP - 2f * CARD_PAD_DP,
        fontScale: Float = 1f,
        redacted: Boolean = false,
        nowElapsedRealtime: Long? = null,
        opened: Boolean = false,
        headerWidthDp: Float = Float.MAX_VALUE,
        headerValueWidthDp: Float = Float.MAX_VALUE,
        measure: TextWidth = TextWidth.Estimate,
        firstBubbleWidthDp: Float = 0f,
        composing: Boolean = false,
        minutes: Boolean = false,
        unreadFaces: Int = 0,
        bodyRoomDp: Float = Float.MAX_VALUE,
    ): LayoutRequest = when (mode) {
        IslandPresentation.IDLE -> LayoutRequest(mode)
        IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> LayoutRequest(
            mode = mode,
            leadingDp = wingLeadingDp(pillLabel(mode, content).orEmpty(), fontScale, MAX_PILL_LABEL_DP),
            trailingDp = compactTrailingDp(
                content?.let { accessoryWidthDp(it.accessory, fontScale, nowElapsedRealtime, minutes) } ?: 0f,
                unreadFacesDp(unreadFaces, fontScale),
            ),
            bubbleCount = bubbleCount.coerceIn(0, 2),
            firstBubbleWidthDp = if (bubbleCount > 0) firstBubbleWidthDp else 0f,
        )
        IslandPresentation.EXPANDED, IslandPresentation.ALERT -> {
            val plan = content?.let {
                IslandCards.plan(it, mode, bodyWidthDp, fontScale, redacted, opened, headerWidthDp, headerValueWidthDp, measure, composing, bodyRoomDp)
            }
            when {
                plan == null -> LayoutRequest(mode)
                // Nothing to put under the camera row: the pill just widens.
                plan.isWing -> LayoutRequest(
                    mode = mode,
                    leadingDp = wingLeadingDp(plan.label, fontScale),
                    trailingDp = wingTrailingDp(plan, fontScale, nowElapsedRealtime, measure),
                    // A button needs black above and below it, and so do two lines; a row too short for that grows.
                    minRowDp = when {
                        plan.chip != null -> IslandCards.CHIP_ROW_DP
                        plan.title != null -> peekRowDp(plan, fontScale)
                        else -> 0f
                    },
                )
                else -> {
                    // A pop up is a glance: only as wide as its longest line. Pulled open it is a
                    // card. The pull down glance is as small as a pop up, open as it is.
                    val hug = if ((mode == IslandPresentation.ALERT && !opened) || plan.glance != null) {
                        IslandCards.hug(plan, content, fontScale, measure, nowElapsedRealtime)
                    } else {
                        null
                    }
                    LayoutRequest(
                        mode = mode,
                        leadingDp = hug?.leadingDp ?: ICON_DP,
                        trailingDp = hug?.trailingDp ?: ICON_DP,
                        bodyHeightDp = plan.bodyHeightDp,
                        bottomPadDp = plan.bottomPadDp,
                        hugWidthDp = hug?.bodyDp ?: 0f,
                    )
                }
            }
        }
    }
}
