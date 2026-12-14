package dev.luinbytes.dynamicisland.geometry

import android.graphics.Bitmap
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandTemplate
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** What one row of a card holds. The renderer draws each kind; the plan only sizes it. */
enum class CardRowKind {
    /** Artwork with the track and the artist beside it. */
    MEDIA,

    /** Elapsed time, the seek bar and the time left. */
    SEEK,

    /** Previous, play or pause, next. */
    TRANSPORT,

    /** Round controls and the large clock. */
    TIMER,

    /** The caller, with answer and hang up beside the name. */
    CALL,

    /** Title and text, with a photo before them or a picture after them when there is one. */
    TEXT,

    /** The progress bar. */
    PROGRESS,

    /** Up to three text buttons. */
    ACTIONS,
}

/** One row of a card. It starts [gapBeforeDp] under the row above, or under the top of the body. */
data class CardRow(val kind: CardRowKind, val heightDp: Float, val gapBeforeDp: Float)

/**
 * Everything a card or a pop up shows, decided once so the geometry and the renderer cannot
 * disagree: the camera row is the header, with [icon], [label] and [note] on its leading side and
 * [value] on its trailing side, and [rows] stack under it at exactly the height they need.
 *
 * A plan without rows is a wing: the pill simply widens to carry the header and nothing drops
 * below the camera.
 */
data class CardPlan(
    /** Small and monochrome where the app has such an icon; never a photo. */
    val icon: IslandIcon,
    /** The app's name, or the title where the Island itself is the app. Blank for none. */
    val label: String,
    /** A short extra after the label, such as an account name. */
    val note: String?,
    /** The one live detail: a clock, a percentage, a state. */
    val value: IslandAccessory,
    /** The title line of the body, or null when the header already says it. */
    val title: String?,
    /** The text under the title. */
    val text: String?,
    /** How many lines [text] gets. */
    val textLines: Int,
    /** A photo that leads the text: the sender, the caller. */
    val avatar: IslandIcon.Image?,
    /** The notification's picture, after the text. */
    val picture: Bitmap?,
    val rows: List<CardRow>,
    /** Black under the last row. Less than the usual padding when that row ends in touch slack. */
    val bottomPadDp: Float,
) {
    val isWing: Boolean get() = rows.isEmpty()

    /** Height of the content under the camera row. */
    val bodyHeightDp: Float get() = rows.fold(0f) { sum, row -> sum + row.gapBeforeDp + row.heightDp }
}

/** Decides what goes where in a card. No platform calls, no state. */
object IslandCards {
    /** Height of a row that holds buttons: what a finger needs, not what the eye sees. */
    const val TOUCH_ROW_DP = 48f
    const val ROUND_BUTTON_DP = 40f
    const val PILL_BUTTON_DP = 36f
    const val AVATAR_DP = 40f
    const val ARTWORK_DP = 48f
    const val AVATAR_GAP_DP = 12f
    const val SEEK_ROW_DP = 28f
    const val SEEK_VISIBLE_DP = 14f
    const val BAR_DP = 6f
    const val SLIM_BAR_DP = 4f

    /** A bar with a tracker or end icons is as tall as those. */
    const val ICON_BAR_DP = 24f

    /** A bar with points leaves room for the dots, which are wider than the bar. */
    const val POINT_BAR_DP = 10f

    /** A status this short reads better beside the camera than on a line of its own. */
    private const val MAX_STATUS_VALUE_DP = 92f

    /** The most lines of text a pop up shows once it has been pulled open. */
    const val OPENED_TEXT_LINES = 4

    const val NEW_LABEL = "1 new"
    const val LOCKED_LABEL = "Locked"

    private class Rows(private val bottomPad: Float) {
        val list = ArrayList<CardRow>()
        private var lastSlack = 0f

        /** [slackDp] is the part of the height, top and bottom, that only exists for the finger. */
        fun add(kind: CardRowKind, heightDp: Float, slackDp: Float = 0f) {
            val gap = if (list.isEmpty()) 0f else max(0f, IslandSizing.ROW_GAP_DP - lastSlack - slackDp)
            list += CardRow(kind, heightDp, gap)
            lastSlack = slackDp
        }

        val bottomPadDp: Float get() = max(bottomPad / 2f, bottomPad - lastSlack)
    }

    /**
     * @param content what is drawn, already redacted when [redacted]
     * @param bodyWidthDp the width the rows get, which decides how many lines the text needs
     * @param opened true for a pop up the user pulled open, which gives its text up to
     * [OPENED_TEXT_LINES] lines
     */
    fun plan(
        content: IslandContent,
        mode: IslandPresentation,
        bodyWidthDp: Float,
        fontScale: Float = 1f,
        redacted: Boolean = false,
        opened: Boolean = false,
    ): CardPlan {
        val icon = headerIcon(content)
        if (redacted) {
            // Who it is from, and that there is something to unlock for. Never an empty card.
            val state = if (mode == IslandPresentation.ALERT) NEW_LABEL else LOCKED_LABEL
            val value = content.accessory.takeUnless { it == IslandAccessory.None } ?: IslandAccessory.Label(state)
            return CardPlan(icon, content.title, null, value, null, null, 0, null, null, emptyList(), 0f)
        }

        val scale = IslandSizing.fontScale(fontScale)
        val template = content.template
        val details = content.details
        val appLabel = content.appLabel?.trim().orEmpty()
        // A song and a caller are the point of their card, so they never move up into the header.
        val titleStays = template == IslandTemplate.MEDIA || template == IslandTemplate.CALL
        val label = when {
            appLabel.isNotEmpty() -> appLabel
            titleStays -> ""
            else -> content.title.trim()
        }
        var title = content.title.trim().takeIf { it.isNotEmpty() && !it.equals(label, ignoreCase = true) }
        val longText = details?.longText?.trim()?.takeIf { it.isNotEmpty() && template != IslandTemplate.MEDIA }
        var text = (longText ?: content.subtitle?.trim())?.takeIf { it.isNotEmpty() && !it.equals(title, ignoreCase = true) }
        var note = details?.headerText?.trim()?.takeIf { it.isNotEmpty() }
        val hasBar = content.progress != null && template != IslandTemplate.MEDIA &&
            template != IslandTemplate.TIMER && template != IslandTemplate.CALL
        var value = headerValue(content, hasBar)

        if (template == IslandTemplate.TIMER) {
            // The large clock is the card; the name rides in the header.
            note = title ?: note
            title = null
            text = null
        }

        // Nothing is said twice.
        val said = (value as? IslandAccessory.Label)?.text?.trim()
        if (said != null) {
            when {
                text != null && text.equals(said, ignoreCase = true) -> text = null
                listOfNotNull(label, title, text, note).any { it.contains(said, ignoreCase = true) } ->
                    value = IslandAccessory.None
            }
        }
        if (note != null && listOfNotNull(label, title, text).any { it.equals(note, ignoreCase = true) }) note = null

        // A one word status under a title that already sits in the header belongs up there too.
        val plain = template == IslandTemplate.STATUS || template == IslandTemplate.MESSAGE || template == IslandTemplate.PROGRESS
        if (plain && title == null && value == IslandAccessory.None && text != null && longText == null &&
            '\n' !in text && IslandSizing.textWidthDp(text, IslandSizing.COMPACT_SP, scale, medium = true) <= MAX_STATUS_VALUE_DP
        ) {
            value = IslandAccessory.Label(text)
            text = null
        }

        val titleLine = IslandSizing.TITLE_LINE_SP * scale
        val textLine = IslandSizing.TEXT_LINE_SP * scale
        val avatar = (content.icon as? IslandIcon.Image)?.takeIf { template != IslandTemplate.MEDIA && details?.appIcon !== content.icon }
        val picture = details?.largeIcon?.takeIf { plain }
        var textLines = if (text != null) 1 else 0
        val rows = Rows(IslandSizing.CARD_BOTTOM_PAD_DP)

        when (template) {
            IslandTemplate.MEDIA -> {
                val lines = (if (title != null) titleLine else 0f) + (if (text != null) textLine else 0f)
                rows.add(CardRowKind.MEDIA, if (content.artwork != null) max(ARTWORK_DP, lines) else max(lines, textLine))
                when (content.progress) {
                    null -> Unit
                    is IslandProgress.Playback -> rows.add(CardRowKind.SEEK, SEEK_ROW_DP, (SEEK_ROW_DP - SEEK_VISIBLE_DP) / 2f)
                    else -> rows.add(CardRowKind.PROGRESS, SLIM_BAR_DP)
                }
                if (content.actions.isNotEmpty()) rows.add(CardRowKind.TRANSPORT, TOUCH_ROW_DP, (TOUCH_ROW_DP - ROUND_BUTTON_DP) / 2f)
            }

            IslandTemplate.TIMER -> rows.add(CardRowKind.TIMER, TOUCH_ROW_DP, (TOUCH_ROW_DP - ROUND_BUTTON_DP) / 2f)

            IslandTemplate.CALL -> rows.add(CardRowKind.CALL, TOUCH_ROW_DP, (TOUCH_ROW_DP - ROUND_BUTTON_DP) / 2f)

            IslandTemplate.PROGRESS, IslandTemplate.STATUS, IslandTemplate.MESSAGE -> {
                if (title != null || text != null) {
                    val beside = (if (avatar != null) AVATAR_DP + AVATAR_GAP_DP else 0f) +
                        (if (picture != null) AVATAR_DP + AVATAR_GAP_DP else 0f)
                    // A pop up is a glance; the card has room for a message to run on.
                    val allowed = when {
                        text == null -> 0
                        opened -> OPENED_TEXT_LINES
                        longText != null -> 2
                        template == IslandTemplate.MESSAGE && mode == IslandPresentation.EXPANDED -> 2
                        else -> 1
                    }
                    textLines = if (text != null) linesOf(text, bodyWidthDp - beside, scale, allowed) else 0
                    val lines = (if (title != null) titleLine else 0f) + textLines * textLine
                    rows.add(CardRowKind.TEXT, if (avatar != null || picture != null) max(AVATAR_DP, lines) else lines)
                }
                if (hasBar) rows.add(CardRowKind.PROGRESS, barHeightDp(content))
                if (content.actions.isNotEmpty()) rows.add(CardRowKind.ACTIONS, TOUCH_ROW_DP, (TOUCH_ROW_DP - PILL_BUTTON_DP) / 2f)
            }
        }
        return CardPlan(icon, label, note, value, title, text, textLines, avatar, picture, rows.list, rows.bottomPadDp)
    }

    /** The percentage a determinate progress stands at, as the header shows it. */
    fun percentLabel(fraction: Float): String =
        "${((if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)) * 100f).roundToInt()}%"

    private fun headerIcon(content: IslandContent): IslandIcon =
        content.details?.appIcon?.takeUnless { it is IslandIcon.Image }
            ?: content.icon.takeUnless { it is IslandIcon.Image }
            ?: IslandIcon.Glyph(
                when (content.template) {
                    IslandTemplate.MEDIA -> IslandGlyph.MUSIC
                    IslandTemplate.TIMER -> IslandGlyph.TIMER
                    IslandTemplate.CALL -> IslandGlyph.PHONE
                    IslandTemplate.MESSAGE -> IslandGlyph.MESSAGE
                    IslandTemplate.PROGRESS, IslandTemplate.STATUS -> IslandGlyph.APP
                },
            )

    private fun headerValue(content: IslandContent, hasBar: Boolean): IslandAccessory {
        val accessory = content.accessory
        return when {
            content.template == IslandTemplate.TIMER -> IslandAccessory.None
            // The bar under the text already draws the ring's progress; the number is what is left to say.
            accessory is IslandAccessory.Ring && hasBar ->
                (accessory.progress as? IslandProgress.Fraction)?.let { IslandAccessory.Label(percentLabel(it.value)) }
                    ?: IslandAccessory.None
            accessory is IslandAccessory.Glyph && (content.icon as? IslandIcon.Glyph)?.glyph == accessory.glyph ->
                IslandAccessory.None
            accessory == IslandAccessory.None -> content.details?.chronometer?.let {
                if (it.countsDown) IslandAccessory.Countdown(it.baseElapsedRealtime) else IslandAccessory.Stopwatch(it.baseElapsedRealtime)
            } ?: IslandAccessory.None
            else -> accessory
        }
    }

    private fun barHeightDp(content: IslandContent): Float {
        val bar = content.details?.segmentedProgress ?: return BAR_DP
        return when {
            bar.trackerIcon != null || bar.startIcon != null || bar.endIcon != null -> ICON_BAR_DP
            bar.points.isNotEmpty() -> POINT_BAR_DP
            else -> BAR_DP
        }
    }

    /**
     * How many of the [allowed] lines the text needs. In doubt it takes fewer: a few letters cut
     * short are better than an empty line under the text.
     */
    private fun linesOf(text: String, widthDp: Float, fontScale: Float, allowed: Int): Int {
        if (allowed <= 1) return allowed.coerceAtLeast(0)
        var lines = 0
        for (paragraph in text.split('\n')) {
            val width = IslandSizing.textWidthDp(paragraph, IslandSizing.TEXT_SP, fontScale)
            lines += if (width > widthDp * 1.04f && widthDp > 0f) ceil(width / widthDp).toInt().coerceAtMost(allowed) else 1
            if (lines >= allowed) return allowed
        }
        return lines
    }
}
