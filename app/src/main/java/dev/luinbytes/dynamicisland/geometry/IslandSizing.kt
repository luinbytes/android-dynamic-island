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
    const val SCREEN_MARGIN_DP = 4f
    const val CARD_MARGIN_DP = 10f
    const val CARD_MAX_WIDTH_DP = 400f

    /** A pop up is exactly as wide as the card it opens into. */
    const val ALERT_MAX_WIDTH_DP = CARD_MAX_WIDTH_DP

    /** Card corner radius where the display does not report its own corners. */
    const val CARD_RADIUS_DP = 34f
    const val MIN_CARD_RADIUS_DP = 24f
    const val MAX_CARD_RADIUS_DP = 44f

    /** Black either side of the card content. */
    const val CARD_PAD_DP = 14f

    /** The same, in a card whose corners are round enough to crowd content at 14 dp. */
    const val ROUND_CARD_PAD_DP = 18f
    const val ROUND_CARD_RADIUS_DP = 32f

    /** Black either side of the content of a card on this display. */
    fun cardPadDp(display: DisplaySpec): Float =
        if (cardRadiusDp(display) > ROUND_CARD_RADIUS_DP) ROUND_CARD_PAD_DP else CARD_PAD_DP

    /** Black between a pulled in card and the far side of the camera it reaches out to. */
    const val CARD_SENSOR_PAD_DP = 8f

    /** Black under the last thing drawn in a card. */
    const val CARD_BOTTOM_PAD_DP = 12f

    /** How far under the sensor the card content starts. */
    const val BODY_DROP_DP = 6f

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

    /** The widest trailing element a pill carries. Longer text is scaled down to fit. */
    const val MAX_ACCESSORY_DP = 96f

    /** The widest name a widened pill spells out before it is cut short. */
    const val MAX_WING_LABEL_DP = 150f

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

    /** Card corners that run parallel to the display's own, where the display reports them. */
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

    /**
     * Width of the compact trailing element.
     *
     * @param nowElapsedRealtime lets a clock take only the room its current reading needs.
     */
    fun accessoryWidthDp(
        accessory: IslandAccessory,
        fontScale: Float = 1f,
        nowElapsedRealtime: Long? = null,
    ): Float = when (accessory) {
        IslandAccessory.None -> 0f
        is IslandAccessory.Label ->
            (textWidthDp(accessory.text, COMPACT_SP, fontScale, medium = true) + 1f).coerceIn(14f, MAX_ACCESSORY_DP)
        // A countdown only ever gets shorter, so what fits now fits until it ends.
        is IslandAccessory.Countdown -> clockWidthDp(
            nowElapsedRealtime?.let { (accessory.endElapsedRealtime - it + 999L) / 1000L },
            fontScale,
        )
        // A stopwatch grows, so it gets room for ten minutes from the start.
        is IslandAccessory.Stopwatch -> clockWidthDp(
            nowElapsedRealtime?.let { max(600L, (it - accessory.startElapsedRealtime) / 1000L + 60L) },
            fontScale,
        )
        is IslandAccessory.Frozen ->
            (textWidthDp(accessory.text, COMPACT_SP, fontScale, medium = true) + 1f).coerceIn(MIN_REGION_DP, MAX_ACCESSORY_DP)
        is IslandAccessory.Ring -> ICON_DP
        is IslandAccessory.Waveform -> 23f
        is IslandAccessory.Glyph -> ICON_DP
    }

    /** Width of a widened pill's leading side: the icon and the name beside it. */
    fun wingLeadingDp(label: String, fontScale: Float = 1f): Float {
        if (label.isBlank()) return ICON_DP
        val text = (textWidthDp(label, COMPACT_SP, fontScale, medium = true) + 1f).coerceAtMost(MAX_WING_LABEL_DP)
        return ICON_DP + WING_ICON_GAP_DP + text
    }

    const val WING_ICON_GAP_DP = 6f

    /** Width of a widened pill's trailing side: the value, then the button when there is one. */
    fun wingTrailingDp(plan: CardPlan, fontScale: Float = 1f, nowElapsedRealtime: Long? = null): Float {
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
    ): LayoutRequest = when (mode) {
        IslandPresentation.IDLE -> LayoutRequest(mode)
        IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> LayoutRequest(
            mode = mode,
            leadingDp = ICON_DP,
            trailingDp = content?.let { accessoryWidthDp(it.accessory, fontScale, nowElapsedRealtime) } ?: 0f,
            bubbleCount = bubbleCount.coerceIn(0, 2),
        )
        IslandPresentation.EXPANDED, IslandPresentation.ALERT -> {
            val plan = content?.let { IslandCards.plan(it, mode, bodyWidthDp, fontScale, redacted, opened, headerWidthDp, headerValueWidthDp) }
            when {
                plan == null -> LayoutRequest(mode)
                // Nothing to put under the camera row: the pill just widens.
                plan.isWing -> LayoutRequest(
                    mode = mode,
                    leadingDp = wingLeadingDp(plan.label, fontScale),
                    trailingDp = wingTrailingDp(plan, fontScale, nowElapsedRealtime),
                )
                else -> LayoutRequest(mode, bodyHeightDp = plan.bodyHeightDp, bottomPadDp = plan.bottomPadDp)
            }
        }
    }
}
