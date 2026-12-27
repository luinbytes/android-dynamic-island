package dev.luinbytes.dynamicisland.geometry

import android.graphics.Bitmap
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.IslandUnread
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What one row of a card holds. The renderer draws each kind; the plan only sizes it. */
enum class CardRowKind {
    /** The app's icon and name and the live detail, where the camera leaves no room for the name beside it. */
    LABEL,

    /** A picture with the title and text beside it: a song's cover, or a screenshot. See [IslandCards.pictured]. */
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

    /** Up to three text buttons. One on its own hugs its label at the left edge. */
    ACTIONS,

    /**
     * A level to drag: the volume of the speaker a player casts to, under the seek bar, or the
     * brightness of the flashlight with its Turn off button at the end.
     */
    LEVEL,

    /** Up to three ready answers under a message that was pulled open, see [CardPlan.chips]. */
    CHIPS,

    /**
     * The field an answer is typed into, with its close or send button at the end. It stands
     * where [ACTIONS] stood and is exactly as tall, so the card keeps its size when the buttons
     * turn into the field and back.
     */
    REPLY,

    /**
     * One conversation of the unread stack: its face, its name and its last line, the whole
     * row a target that opens it. [CardRow.item] says which of [IslandContent.unread] it is.
     */
    UNREAD,

    /**
     * The list on the notifications card, [CardPlan.listDp] of [CardPlan.notes] at a time, and under it
     * how many more there are and Clear all. The list scrolls, so all of it is one row to the plan.
     * [CardRow.item] is how many whole cards show before it is scrolled.
     */
    NOTIFICATIONS,

    /** A headset's battery, large: its ring with the percentage beside it. See [IslandAccessory.Battery]. */
    BATTERY,

    /** The glance's date, over the next event with a calendar before it. See [CardPlan.glance]. */
    DAY,

    /** A hairline across the card. */
    RULE,

    /** The glance's batteries side by side, each a small drawing of the device and its percentage. */
    BATTERIES,

    /** One line of the status card, [CardRow.item] of [IslandGlance.lines]. */
    STATUS_LINE,

    /** The round switches of the status card. */
    SWITCHES,
}

/**
 * One row of a card. It starts [gapBeforeDp] under the row above, or under the top of the body.
 * [item] tells rows of the same kind apart, counted from 0 in the order they are drawn.
 */
data class CardRow(val kind: CardRowKind, val heightDp: Float, val gapBeforeDp: Float, val item: Int = 0)

/**
 * Everything a card or a pop up shows, decided once so the geometry and the renderer cannot
 * disagree: the camera row is the header, with [icon], [label] and [note] on its leading side and
 * [value] on its trailing side, and [rows] stack under it at exactly the height they need.
 *
 * A plan without rows is a wing: the pill simply widens to carry the header and nothing drops
 * below the camera. A wing with a [title] is the song peek: [icon] is the cover, and the title
 * stands over [text] on the trailing side.
 */
data class CardPlan(
    /** Small and monochrome where the app has such an icon; never a photo, but for the cover of a song peek. */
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
    /** The one button of a status with nothing else to say. It rides at the trailing end of a wing. */
    val chip: IslandAction? = null,
    /**
     * True when [label] is drawn by a [CardRowKind.LABEL] row and not beside the camera. The
     * whole header goes with it: [note] after the name and [value] at the end of that row.
     */
    val labelInBody: Boolean = false,
    /** When a message arrived, as wall clock time, for a card with no other live detail. */
    val postedAtMillis: Long? = null,
    /**
     * True when the trailing end of the header says how long ago this arrived, because the card
     * has no other live detail to put there. Without a [postedAtMillis] it arrived just now.
     */
    val ago: Boolean = false,
    /** True for a pop up whose text is cut short: pulling it open shows the rest. */
    val hasMore: Boolean = false,
    /**
     * The ready answers the [CardRowKind.CHIPS] row shows, in order: the ones of the content's
     * reply that fit the row side by side. Empty when the plan has no such row.
     */
    val chips: List<String> = emptyList(),
    /**
     * True when [note] is the only place the card says which one it is, such as the name of a
     * timer. Where the header has no room for it, it is shown in place of the app's name.
     */
    val noteNames: Boolean = false,
    /**
     * Set for the pull down glance. Its camera row stays empty, [title] is the date and [text]
     * the next event, and its batteries are drawn from here. The status card has the date in its
     * camera row, with the next alarm at the end, and its lines are drawn from here.
     */
    val glance: IslandGlance? = null,
    /** True when the trailing end of the header tells the time, as the pill did before the card opened. */
    val clock: Boolean = false,
    /** Every card of the notifications list, in order. */
    val notes: List<NoteCard> = emptyList(),
    /** How much of the height of [notes] shows at a time. */
    val listDp: Float = 0f,
) {
    val isWing: Boolean get() = rows.isEmpty()

    /** Height of the content under the camera row. */
    val bodyHeightDp: Float get() = rows.fold(0f) { sum, row -> sum + row.gapBeforeDp + row.heightDp }
}

/**
 * One notification, or several of one app, as a card of its own in the notifications list.
 *
 * @param app the app's name for the line over the title, or null where the title already says it
 * @param note what the app adds to its name on that line, such as which account this is for. Only on an expanded card
 * @param titleLines how many lines the title gets
 * @param text what it says: one line of it, and [textLines] on an expanded card
 * @param topDp the picture, the text and the arrow of the card before it is expanded. The picture
 * and the arrow stay there when it is
 * @param chips the ready answers that fit side by side under the text of an expanded card
 * @param composing true when the reply field stands where the buttons of an expanded card were
 * @param heightDp all of it, with the edges of the cards tucked under a [stacked] one
 */
data class NoteCard(
    val row: IslandUnread,
    val app: String?,
    val note: String?,
    val titleLines: Int,
    val text: String?,
    val textLines: Int,
    val topDp: Float,
    val chips: List<String> = emptyList(),
    val composing: Boolean = false,
    val heightDp: Float = 0f,
) {
    val buttons: List<IslandAction> get() = row.content.actions
    val stacked: Boolean get() = row.count > 1
    val postedAtMillis: Long? get() = row.content.details?.postedAtMillis

    /** True when there is a line over the title. */
    val headed: Boolean get() = app != null || postedAtMillis != null || stacked
}

/**
 * What a pop up needs across, in dp, so it can be narrower than a card.
 *
 * @property bodyDp the widest row under the camera row
 * @property leadingDp the icon, name and note of the header
 * @property trailingDp the live detail of the header
 */
data class CardHug(val bodyDp: Float, val leadingDp: Float, val trailingDp: Float)

/** How wide one line of text is, in dp. [display] picks the face of a title over the face of running text. */
fun interface TextWidth {
    fun widthDp(text: String, sizeSp: Float, fontScale: Float, medium: Boolean, display: Boolean): Float

    companion object {
        /** No measuring: the typical glyph widths [IslandSizing.textWidthDp] adds up. */
        val Estimate = TextWidth { text, sizeSp, fontScale, medium, _ -> IslandSizing.textWidthDp(text, sizeSp, fontScale, medium) }
    }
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

    /** How tall a [pictured] card draws its picture, which stands upright at [PICTURE_ASPECT]. */
    const val PICTURE_DP = 64f

    /** Width over height of the picture of a [pictured] pop up or card: upright, the way a phone screen is held. */
    const val PICTURE_ASPECT = 5f / 7f

    /**
     * True when [content] is about a picture, such as a screenshot just taken. Its pop up shows
     * the picture beside the camera, and opened, the picture leads the title as a cover does.
     */
    fun pictured(content: IslandContent): Boolean = content.template == IslandTemplate.STATUS && content.artwork != null

    /** The ring of a [CardRowKind.BATTERY] row, across: the place a photo has in other cards. */
    const val BATTERY_RING_DP = AVATAR_DP

    const val SEEK_ROW_DP = 28f
    const val SEEK_VISIBLE_DP = 14f
    const val BAR_DP = 6f
    const val SLIM_BAR_DP = 4f

    /** The sound output button at the end of the music card's title row, to the eye. */
    const val OUTPUT_BUTTON_DP = 32f

    /** The least height of a row that carries that button, so a finger has enough of it. */
    const val OUTPUT_ROW_DP = 40f

    /** The icons at the two ends of a bar, and so the height of a bar that has them. */
    const val ICON_BAR_DP = 16f

    /** The icon that rides along a bar, and so the height of a bar that has one. */
    const val TRACKER_BAR_DP = 14f

    /** A bar with points leaves room for the dots, which are wider than the bar. */
    const val POINT_BAR_DP = 8f

    /** Between a progress bar and the buttons under it, to the eye. */
    const val BAR_TO_BUTTONS_DP = 10f

    /** Between the app's name and the first row, where the name sits in the body. */
    const val LABEL_GAP_DP = 4f

    /**
     * The button at the end of a wing, to the eye: as tall as its row allows up to this. To the
     * finger it is the whole row, and never less than [CHIP_TOUCH_DP].
     */
    const val CHIP_DP = 32f

    /** The shortest that button gets to the eye. */
    const val CHIP_MIN_DP = 24f

    /** The least black above and below that button, so it never looks as if it touches the rim. */
    const val CHIP_CLEAR_DP = 4f

    /** How tall a row has to be to carry that button: a shorter one grows to this. */
    const val CHIP_ROW_DP = CHIP_MIN_DP + 2f * CHIP_CLEAR_DP
    const val CHIP_TOUCH_DP = 40f
    const val CHIP_PAD_DP = 12f
    const val CHIP_GAP_DP = 8f
    private const val CHIP_GLYPH_DP = 20f

    /**
     * How tall the button of a wing is to the eye in a row [rowDp] tall: [CHIP_CLEAR_DP] of black
     * above and below it, between [CHIP_MIN_DP] and [CHIP_DP].
     */
    fun chipHeightDp(rowDp: Float): Float = (rowDp - 2f * CHIP_CLEAR_DP).coerceIn(CHIP_MIN_DP, CHIP_DP)

    /**
     * The height of the row the button of a wing sits in, in pixels: the band its content is
     * centred in and the black between that band and the rim.
     */
    fun chipRowPx(layout: IslandLayout): Float {
        val reach = kotlin.math.min(CHIP_CLEAR_DP * layout.density, (layout.pill.bottom - layout.trailing.bottom).coerceAtLeast(0f))
        return layout.trailing.height + 2f * reach
    }

    /** A button on its own under the text hugs its label, and is never narrower than this. */
    const val LONE_BUTTON_MIN_DP = 72f

    /** Black either side of the label of a button on its own. */
    const val LONE_BUTTON_PAD_DP = 24f

    /** Between the name in a [CardRowKind.LABEL] row and the live detail at the end of it. */
    const val LABEL_VALUE_GAP_DP = 8f

    /** A status this short reads better beside the camera than on a line of its own. */
    private const val MAX_STATUS_VALUE_DP = 92f

    /** The most lines of text a pop up shows once it has been pulled open. */
    const val OPENED_TEXT_LINES = 4

    /** One line less where ready answers follow the text, so the opened pop up does not grow into a slab. */
    const val OPENED_TEXT_LINES_WITH_CHIPS = 3

    /** A ready answer under a message, to the eye. To the finger it is its whole row, [REPLY_CHIP_ROW_DP]. */
    const val REPLY_CHIP_DP = 32f

    /** The row of ready answers: the least a finger needs, so text, answers and buttons stay close. */
    const val REPLY_CHIP_ROW_DP = CHIP_TOUCH_DP

    /** Black either side of the words of a ready answer. */
    const val REPLY_CHIP_PAD_DP = 14f

    /** Between two ready answers. */
    const val REPLY_CHIP_GAP_DP = 6f

    /** The size of a ready answer's words, in sp. */
    const val REPLY_CHIP_SP = 13f

    /** Between the reply field and the round button after it. */
    const val REPLY_FIELD_GAP_DP = 8f

    /** Black either side of the words in the reply field: the same as in a text button. */
    const val REPLY_FIELD_PAD_DP = 14f

    /**
     * The tallest body any plan asks for: a pulled open message with its name in the body, a
     * title, three lines, ready answers and buttons, at the largest text size. The Island's
     * window is made large enough for it ahead of time.
     */
    const val MAX_BODY_DP = 204f

    /** The face before each conversation of the unread stack's card. */
    const val UNREAD_FACE_DP = 28f

    /** Between a face on that card, or on one of the notifications list, and the name beside it. */
    const val UNREAD_FACE_GAP_DP = 10f

    /**
     * The least height of a conversation's row on the unread stack's card: the target a finger
     * gets, a little less than a button's so three rows and the buttons fit [MAX_BODY_DP].
     */
    const val UNREAD_ROW_DP = 40f

    /** Between the faces of two conversations on that card, to the eye. */
    const val UNREAD_ROW_GAP_DP = 4f

    /**
     * The most of the notifications list that shows at a time. As many whole cards show as fit in
     * it. With them the Island is taller than [MAX_BODY_DP], which costs the window a resize as it
     * opens and is worth it: the window would otherwise be that large all day.
     */
    const val NOTES_DP = 320f

    /** Between two cards of that list. */
    const val NOTE_GAP_DP = 6f
    const val NOTE_PAD_X_DP = 12f
    const val NOTE_PAD_Y_DP = 10f
    const val NOTE_FACE_DP = 36f

    /** What shows of the two cards tucked under one that stands for several. */
    const val NOTE_STACK_DP = 8f
    const val NOTE_TITLE_SP = 14f
    const val NOTE_TITLE_LINE_SP = 18f

    /** Where the text of such a card starts, from its left edge. */
    const val NOTE_TEXT_START_DP = NOTE_PAD_X_DP + NOTE_FACE_DP + UNREAD_FACE_GAP_DP

    /** The most lines of its text an expanded card shows. */
    const val NOTE_OPEN_LINES = 8

    /** Between the text of an expanded card and what is under it. Those rows have slack for the finger, which counts. */
    const val NOTE_ROW_GAP_DP = 4f

    /** Under the last line of such a card, less where that is the row of buttons, which has slack of its own. */
    fun notePadBottomDp(buttons: Boolean): Float = if (buttons) NOTE_PAD_Y_DP - (TOUCH_ROW_DP - PILL_BUTTON_DP) / 2f else NOTE_PAD_Y_DP

    /**
     * An expanded card needs no more than [roomDp]: its text gives up lines for that, and then its
     * ready answers go, so that its buttons are never out of reach.
     */
    private fun noteCard(row: IslandUnread, widthDp: Float, scale: Float, measure: TextWidth, composing: Boolean, roomDp: Float): NoteCard {
        val content = row.content
        val title = content.title.trim()
        val room = widthDp - NOTE_TEXT_START_DP - CHIP_TOUCH_DP
        val said = content.subtitle?.trim()?.takeIf(String::isNotEmpty)
        val whole = content.details?.longText?.trim()?.takeIf(String::isNotEmpty) ?: said
        val card = NoteCard(
            row = row,
            app = content.appLabel?.trim()?.takeUnless { it.isEmpty() || it.equals(title, ignoreCase = true) },
            // Never without a time beside it: the line over the title is there before the card grows or not at all.
            note = content.details?.takeIf { row.open && it.postedAtMillis != null }?.headerText?.trim()
                ?.takeIf { it.isNotEmpty() && listOf(content.appLabel?.trim(), title, whole).none { said -> it.equals(said, ignoreCase = true) } },
            titleLines = if (measure.widthDp(title, NOTE_TITLE_SP, scale, true, false) > room * LINE_SLACK) 2 else 1,
            text = if (row.open) whole else said,
            textLines = 1,
            topDp = 0f,
            composing = composing && row.open && content.reply?.freeForm == true,
        )
        val above = (card.titleLines * NOTE_TITLE_LINE_SP + if (card.headed) IslandSizing.HEADER_LINE_SP else 0f) * scale
        val line = IslandSizing.TEXT_LINE_SP * scale
        val top = max(NOTE_FACE_DP, above + if (said != null) line else 0f)
        fun sized(lines: Int, chips: List<String>): NoteCard {
            // Under the first line the text only adds: the title stays where it was.
            val words = (top - above - if (said != null) line else 0f) / 2f + above + if (card.text != null) lines * line else 0f
            return card.copy(
                textLines = if (card.text != null) lines else 0,
                topDp = top,
                chips = chips,
                heightDp = NOTE_PAD_Y_DP + max(top, words) + notePadBottomDp(row.open && content.actions.isNotEmpty()) +
                    (if (chips.isNotEmpty()) NOTE_ROW_GAP_DP + REPLY_CHIP_ROW_DP else 0f) +
                    (if (row.open && content.actions.isNotEmpty()) NOTE_ROW_GAP_DP + TOUCH_ROW_DP else 0f) +
                    if (card.stacked) NOTE_STACK_DP else 0f,
            )
        }
        if (!row.open) return sized(1, emptyList())
        val lines = whole?.let { linesOf(it, room, scale, NOTE_OPEN_LINES, measure) } ?: 1
        val chips = replyChipsThatFit(content.reply?.suggestions.orEmpty(), widthDp - 2f * NOTE_PAD_X_DP, scale, measure)
        return (lines downTo 1).map { sized(it, chips) }.firstOrNull { it.heightDp <= roomDp }
            ?: (lines downTo 1).map { sized(it, emptyList()) }.let { bare -> bare.firstOrNull { it.heightDp <= roomDp } ?: bare.last() }
    }

    /** How tall [notes] are, one under the other. */
    fun notesDp(notes: List<NoteCard>): Float = notes.fold(0f) { sum, note -> sum + note.heightDp } + (notes.size - 1).coerceAtLeast(0) * NOTE_GAP_DP

    /** How many notifications are on cards that end below [endDp] of the list: "+3 more". */
    fun notesBelow(notes: List<NoteCard>, endDp: Float): Int =
        notes.indices.filter { notesDp(notes.take(it + 1)) > endDp + 1f }.sumOf { notes[it].row.count }

    /** How tall a row of the unread stack's card is. */
    fun unreadRowDp(fontScale: Float): Float =
        max(UNREAD_ROW_DP, (IslandSizing.TEXT_LINE_SP + IslandSizing.HEADER_LINE_SP) * IslandSizing.fontScale(fontScale))

    /** How wide one ready answer is drawn, in dp. */
    fun replyChipWidthDp(text: String, fontScale: Float = 1f, measure: TextWidth = TextWidth.Estimate): Float =
        2f * REPLY_CHIP_PAD_DP + measure.widthDp(text, REPLY_CHIP_SP, IslandSizing.fontScale(fontScale), true, false) + MEASURE_SLACK_DP

    /**
     * The ready answers of [suggestions] that fit side by side in a row [widthDp] wide, in
     * their order. One that does not fit is left out whole, never cut short: half an answer
     * is not something to send. A shorter one after it may still fit.
     */
    fun replyChipsThatFit(suggestions: List<String>, widthDp: Float, fontScale: Float = 1f, measure: TextWidth = TextWidth.Estimate): List<String> {
        val fit = ArrayList<String>(suggestions.size)
        var used = 0f
        for (text in suggestions) {
            val width = replyChipWidthDp(text, fontScale, measure) + if (fit.isEmpty()) 0f else REPLY_CHIP_GAP_DP
            // Half a pixel of give, so a card hugged to exactly this row plans the same row again.
            if (used + width <= widthDp + 0.5f) {
                fit += text
                used += width
            }
        }
        return fit
    }

    const val NEW_LABEL = "1 new"

    private class Rows(private val bottomPad: Float) {
        val list = ArrayList<CardRow>()
        private var lastSlack = 0f
        private var firstSlack = 0f

        /**
         * [slackDp] is the part of the height, top and bottom, that only exists for the finger.
         * [gapDp] is the black the eye sees above the row.
         */
        fun add(kind: CardRowKind, heightDp: Float, slackDp: Float = 0f, gapDp: Float = IslandSizing.ROW_GAP_DP, item: Int = 0) {
            if (list.isEmpty()) firstSlack = slackDp
            val gap = if (list.isEmpty()) 0f else max(0f, gapDp - lastSlack - slackDp)
            list += CardRow(kind, heightDp, gap, item)
            lastSlack = slackDp
        }

        /** Puts the app's name above everything else. */
        fun lead(heightDp: Float) {
            if (list.isEmpty()) return
            list[0] = list[0].copy(gapBeforeDp = max(0f, LABEL_GAP_DP - firstSlack))
            list.add(0, CardRow(CardRowKind.LABEL, heightDp, 0f))
        }

        val heightDp: Float get() = list.fold(0f) { sum, row -> sum + row.gapBeforeDp + row.heightDp }

        val bottomPadDp: Float get() = max(bottomPad / 2f, bottomPad - lastSlack)
    }

    /**
     * True when [line] already says [value] in whole words: "Charging" says "Charging" and
     * "62% of 1 GB" says "62%", but "Location" does not say "On" just because it ends in it.
     * A value with no letter or digit in it is said by nothing.
     */
    internal fun saysAlready(line: String, value: String): Boolean {
        val wanted = words(value)
        if (wanted.isEmpty()) return false
        val have = words(line)
        return (0..have.size - wanted.size).any { at -> wanted.indices.all { have[at + it] == wanted[it] } }
    }

    /** The words of [text], lower case. A word is a run of letters and digits; "%" stays with its number. */
    private fun words(text: String): List<String> {
        val out = ArrayList<String>(4)
        val word = StringBuilder()
        for (c in text) {
            if (c.isLetterOrDigit() || (c == '%' && word.isNotEmpty())) {
                word.append(c.lowercaseChar())
            } else if (word.isNotEmpty()) {
                out += word.toString()
                word.setLength(0)
            }
        }
        if (word.isNotEmpty()) out += word.toString()
        return out
    }

    /**
     * @param content what is drawn, already redacted when [redacted]
     * @param bodyWidthDp the width the rows get, which decides how many lines the text needs
     * @param opened true for a pop up the user pulled open, which gives its text up to
     * [OPENED_TEXT_LINES] lines
     * @param headerWidthDp the room the camera row has for the app's icon and name. A name that
     * does not fit there leads the body instead. See [IslandGeometry.cardHeaderWidthDp].
     * @param headerValueWidthDp the room the camera row has for the live detail. See
     * [IslandGeometry.cardHeaderValueWidthDp].
     * @param measure how wide a line of text really is. It decides how many lines a text needs
     * and whether the name fits beside the camera, so it has to be the measure [hug] is given.
     * @param composing true while the reply field of a pulled open pop up, or of an expanded
     * notification, is open. Its buttons then give their row to the field, see [CardRowKind.REPLY]
     * and [NoteCard.composing].
     * @param bodyRoomDp the height the rows can take on this display. The notifications list shows
     * fewer cards where that is short, and the status card with a switch's controls open fewer lines. See [IslandGeometry.cardBodyRoomDp].
     */
    fun plan(
        content: IslandContent,
        mode: IslandPresentation,
        bodyWidthDp: Float,
        fontScale: Float = 1f,
        redacted: Boolean = false,
        opened: Boolean = false,
        headerWidthDp: Float = Float.MAX_VALUE,
        headerValueWidthDp: Float = Float.MAX_VALUE,
        measure: TextWidth = TextWidth.Estimate,
        composing: Boolean = false,
        bodyRoomDp: Float = Float.MAX_VALUE,
    ): CardPlan {
        val icon = headerIcon(content)
        // Nothing of the glance is private but a private event's title, and forDisplay took that.
        content.glance?.let { glance ->
            val scale = IslandSizing.fontScale(fontScale)
            return if (glance.status == null) glanceCard(glance, icon, scale) else statusCard(content, glance, icon, scale, bodyWidthDp, headerWidthDp, measure, bodyRoomDp)
        }
        // A call keeps its card for the buttons: forDisplay already took the caller out of it.
        if (redacted && (content.template != IslandTemplate.CALL || content.actions.isEmpty())) {
            // Who it is from, and that there is something to unlock for. Never an empty card.
            // A message is counted; anything else only shows that it is locked.
            val counted = mode == IslandPresentation.ALERT || content.template == IslandTemplate.MESSAGE
            val state = if (counted) IslandAccessory.Label(NEW_LABEL) else IslandAccessory.Glyph(IslandGlyph.LOCK)
            val value = content.accessory.takeUnless { it == IslandAccessory.None } ?: state
            return CardPlan(icon, content.title, null, value, null, null, 0, null, null, emptyList(), 0f)
        }

        // A pop up about what is playing is the song peek: the music pill widens to name the new
        // track, and nothing drops below the camera.
        if (content.template == IslandTemplate.MEDIA && mode == IslandPresentation.ALERT) return peek(content, icon)
        // A pop up about a picture is a glance at it: the picture, and on the far side what happened.
        val pictured = pictured(content)
        if (pictured && mode == IslandPresentation.ALERT && !opened) return glance(content)

        val scale = IslandSizing.fontScale(fontScale)
        val template = content.template
        val details = content.details
        val appLabel = content.appLabel?.trim().orEmpty()
        // A song, a caller and a picture are the point of their card, so they never move up into the header.
        val titleStays = template == IslandTemplate.MEDIA || template == IslandTemplate.CALL || pictured
        val label = when {
            // The picture and its title say what this is; the camera row keeps the icon and the time.
            pictured -> ""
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
        // Opened, a battery grows into a row of its own and the camera row says the state.
        val battery = (content.accessory as? IslandAccessory.Battery)
            ?.takeIf { (mode == IslandPresentation.EXPANDED || opened) && template == IslandTemplate.STATUS }
        var value = if (battery != null) IslandAccessory.None else headerValue(content, hasBar)

        var noteNames = false
        if (template == IslandTemplate.TIMER) {
            // The large clock is the card; the name rides in the header.
            noteNames = title != null
            note = title ?: note
            title = null
            text = null
        }

        // Nothing is said twice.
        val said = (value as? IslandAccessory.Label)?.takeUnless { it.keep }?.text?.trim()
        // The percentage of the bar belongs beside the camera, so a text that opens with it gives it up.
        val percent = hasBar && content.accessory is IslandAccessory.Ring
        if (said != null) {
            when {
                text != null && text.equals(said, ignoreCase = true) -> text = null
                percent && text != null && text.startsWith(said) ->
                    text = text.removePrefix(said).trimStart().removePrefix("of ").trimStart(' ', ',', ':', '\u00B7').takeIf { it.isNotEmpty() }
                listOfNotNull(label, title, text, note).any { saysAlready(it, said) } ->
                    value = IslandAccessory.None
            }
        }
        if (note != null && listOfNotNull(label, title, text).any { it.equals(note, ignoreCase = true) }) note = null
        if (note == null) noteNames = false

        // A one word status under a title that already sits in the header belongs up there too.
        val plain = template == IslandTemplate.STATUS || template == IslandTemplate.MESSAGE || template == IslandTemplate.PROGRESS
        // So does the state of a call, where the camera leaves room for it: the caller is the card.
        val call = template == IslandTemplate.CALL
        val statusWidth = text?.let { IslandSizing.textWidthDp(it, IslandSizing.COMPACT_SP, scale, medium = true) } ?: 0f
        if (((plain && title == null) || (call && statusWidth <= headerValueWidthDp)) &&
            value == IslandAccessory.None && text != null && longText == null && '\n' !in text && statusWidth <= MAX_STATUS_VALUE_DP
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
        // One button and nothing else to say: the button rides in the camera row.
        // A status with a level and nothing else to say, opened: one row, the bar with the button at its end.
        val levelRow = template == IslandTemplate.STATUS && content.level != null && mode == IslandPresentation.EXPANDED &&
            title == null && text == null && !hasBar
        // The field to type an answer in: only on a pop up that was pulled open, whose app takes typed text.
        val replyField = composing && opened && mode == IslandPresentation.ALERT && plain && content.reply?.freeForm == true
        val chip = content.actions.singleOrNull()
            ?.takeIf { plain && title == null && text == null && !hasBar && !levelRow && !replyField }
        var hasMore = false
        var chips = emptyList<String>()
        var notes = emptyList<NoteCard>()
        var listDp = 0f
        // The bar shows the level and the camera row says it as a number.
        if (levelRow && value == IslandAccessory.None) content.level?.let { value = IslandAccessory.Label(levelPercentLabel(it)) }

        // The same rule for every card: a name the camera leaves no room for leads the body.
        val leads = label.isNotBlank() && headerNameDp(label, scale, measure) > headerWidthDp

        when (template) {
            IslandTemplate.MEDIA -> {
                val lines = (if (title != null) titleLine else 0f) + (if (text != null) textLine else 0f)
                val titles = if (content.artwork != null) max(ARTWORK_DP, lines) else max(lines, textLine)
                rows.add(CardRowKind.MEDIA, if (content.output != null) max(titles, OUTPUT_ROW_DP) else titles)
                when (content.progress) {
                    null -> Unit
                    is IslandProgress.Playback -> rows.add(CardRowKind.SEEK, SEEK_ROW_DP, (SEEK_ROW_DP - SEEK_VISIBLE_DP) / 2f)
                    else -> rows.add(CardRowKind.PROGRESS, SLIM_BAR_DP)
                }
                // The same slim bar as the seek bar over it, so the two share their edges.
                if (content.level != null) rows.add(CardRowKind.LEVEL, SEEK_ROW_DP, (SEEK_ROW_DP - SEEK_VISIBLE_DP) / 2f)
                if (content.actions.isNotEmpty()) rows.add(CardRowKind.TRANSPORT, TOUCH_ROW_DP, (TOUCH_ROW_DP - ROUND_BUTTON_DP) / 2f)
            }

            IslandTemplate.TIMER -> rows.add(CardRowKind.TIMER, TOUCH_ROW_DP, (TOUCH_ROW_DP - ROUND_BUTTON_DP) / 2f)

            IslandTemplate.CALL -> rows.add(CardRowKind.CALL, TOUCH_ROW_DP, (TOUCH_ROW_DP - ROUND_BUTTON_DP) / 2f)

            IslandTemplate.UNREAD -> {
                // A name over its last line, as many as the pill shows faces of. The header
                // says how many there are in all.
                val lines = (IslandSizing.TEXT_LINE_SP + IslandSizing.HEADER_LINE_SP) * scale
                val height = unreadRowDp(fontScale)
                val slack = (height - max(UNREAD_FACE_DP, lines)) / 2f
                repeat(content.unread.size.coerceAtMost(IslandSizing.UNREAD_SHOWN)) { item ->
                    rows.add(CardRowKind.UNREAD, height, slack, UNREAD_ROW_GAP_DP, item)
                }
                if (content.actions.isNotEmpty()) {
                    rows.add(CardRowKind.ACTIONS, TOUCH_ROW_DP, (TOUCH_ROW_DP - PILL_BUTTON_DP) / 2f)
                }
            }

            IslandTemplate.NOTIFICATIONS -> {
                val above = HAIRLINE_DP + IslandSizing.ROW_GAP_DP + if (leads) IslandSizing.HEADER_LINE_SP * scale + LABEL_GAP_DP else 0f
                val underAll = if (content.actions.isNotEmpty()) TOUCH_ROW_DP else 0f
                // Half a dp of give, so a card laid out for exactly these plans the same ones again.
                val openRoom = bodyRoomDp + 0.5f - above - underAll
                notes = content.unread.map { noteCard(it, bodyWidthDp, scale, measure, composing, openRoom) }
                val opened = notes.firstOrNull { it.row.open }
                val total = notesDp(notes)
                val shown: Int
                if (opened == null) {
                    shown = (1..notes.size).lastOrNull { cards ->
                        val list = notesDp(notes.take(cards))
                        list <= NOTES_DP && above + list + (if (notes.size > cards) TOUCH_ROW_DP else underAll) <= bodyRoomDp + 0.5f
                    } ?: 1
                    listDp = notesDp(notes.take(shown))
                } else {
                    // The list keeps its height as one card in it grows, also where that cuts the last
                    // one that shows, and grows with it only as far as there is room. A cut that would
                    // leave no more than a sliver of a card is made above it.
                    val most = max(NOTES_DP, opened.heightDp)
                    val alone = min(most, bodyRoomDp - above - underAll)
                    val list = if (total <= alone + 0.5f) total else max(min(most, bodyRoomDp - above - TOUCH_ROW_DP), NOTE_FACE_DP)
                    shown = notes.indices.count { notesDp(notes.take(it + 1)) <= list + 0.5f }
                    val whole = notesDp(notes.take(shown))
                    listDp = if (shown > notes.indexOf(opened) && list - whole < NOTE_FACE_DP) whole else list
                }
                val footer = underAll > 0f || total > listDp + 0.5f
                val slack = if (footer) (TOUCH_ROW_DP - PILL_BUTTON_DP) / 2f else 0f
                rows.add(CardRowKind.RULE, HAIRLINE_DP)
                if (notes.isNotEmpty() || footer) rows.add(
                    CardRowKind.NOTIFICATIONS,
                    listDp + if (footer) TOUCH_ROW_DP else 0f,
                    slack,
                    // The slack is under the list alone. Its first card fills the row to the top.
                    gapDp = IslandSizing.ROW_GAP_DP + slack,
                    item = shown,
                )
            }

            IslandTemplate.PROGRESS, IslandTemplate.STATUS, IslandTemplate.MESSAGE -> {
                // Ready answers only under a message the user pulled open, and only the ones that fit.
                val offered = content.reply?.suggestions.orEmpty()
                if (opened && mode == IslandPresentation.ALERT && offered.isNotEmpty()) {
                    chips = replyChipsThatFit(offered, bodyWidthDp, scale, measure)
                }
                if (pictured) {
                    val lines = (if (title != null) titleLine else 0f) + (if (text != null) textLine else 0f)
                    rows.add(CardRowKind.MEDIA, max(PICTURE_DP, lines))
                } else if (title != null || text != null) {
                    val beside = (if (avatar != null) AVATAR_DP + AVATAR_GAP_DP else 0f) +
                        (if (picture != null) AVATAR_DP + AVATAR_GAP_DP else 0f)
                    // A pop up is a glance; the card has room for a message to run on.
                    val allowed = when {
                        text == null -> 0
                        opened -> if (chips.isEmpty()) OPENED_TEXT_LINES else OPENED_TEXT_LINES_WITH_CHIPS
                        longText != null -> 2
                        template == IslandTemplate.MESSAGE && mode == IslandPresentation.EXPANDED -> 2
                        else -> 1
                    }
                    textLines = if (text != null) linesOf(text, bodyWidthDp - beside, scale, allowed, measure) else 0
                    hasMore = text != null && mode == IslandPresentation.ALERT && !opened &&
                        linesOf(text, bodyWidthDp - beside, scale, OPENED_TEXT_LINES, measure) > textLines
                    val lines = (if (title != null) titleLine else 0f) + textLines * textLine
                    rows.add(CardRowKind.TEXT, if (avatar != null || picture != null) max(AVATAR_DP, lines) else lines)
                }
                if (battery != null) rows.add(CardRowKind.BATTERY, BATTERY_RING_DP)
                if (hasBar) rows.add(CardRowKind.PROGRESS, barHeightDp(content))
                if (chips.isNotEmpty()) {
                    rows.add(
                        CardRowKind.CHIPS,
                        REPLY_CHIP_ROW_DP,
                        (REPLY_CHIP_ROW_DP - REPLY_CHIP_DP) / 2f,
                        if (hasBar) BAR_TO_BUTTONS_DP else IslandSizing.ROW_GAP_DP,
                    )
                }
                if (replyField) {
                    // In the buttons' place and at their height: the card does not change size.
                    rows.add(
                        CardRowKind.REPLY,
                        TOUCH_ROW_DP,
                        (TOUCH_ROW_DP - PILL_BUTTON_DP) / 2f,
                        if (hasBar) BAR_TO_BUTTONS_DP else IslandSizing.ROW_GAP_DP,
                    )
                } else if (levelRow) {
                    rows.add(CardRowKind.LEVEL, TOUCH_ROW_DP, (TOUCH_ROW_DP - PILL_BUTTON_DP) / 2f)
                } else if (content.actions.isNotEmpty() && chip == null) {
                    rows.add(
                        CardRowKind.ACTIONS,
                        TOUCH_ROW_DP,
                        (TOUCH_ROW_DP - PILL_BUTTON_DP) / 2f,
                        if (hasBar) BAR_TO_BUTTONS_DP else IslandSizing.ROW_GAP_DP,
                    )
                }
            }
        }
        val labelInBody = leads && rows.list.isNotEmpty()
        if (labelInBody) rows.lead(IslandSizing.HEADER_LINE_SP * scale)
        // The far side of the camera is never left empty on a pop up: with nothing else to say
        // there, it says how long ago this arrived, the way a notification does.
        val known = details?.postedAtMillis?.takeIf { it > 0L }
        val popUp = plain && mode == IslandPresentation.ALERT && rows.list.isNotEmpty()
        val ago = value == IslandAccessory.None && (popUp || (template == IslandTemplate.MESSAGE && known != null))
        return CardPlan(
            icon, label, note, value, title, text, textLines, avatar, picture, rows.list, rows.bottomPadDp,
            chip = chip, labelInBody = labelInBody, postedAtMillis = known.takeIf { ago }, ago = ago, hasMore = hasMore,
            chips = chips,
            noteNames = noteNames,
            clock = template == IslandTemplate.NOTIFICATIONS,
            notes = notes,
            listDp = listDp,
        )
    }

    /** The glance at a [pictured] pop up: the picture beside the camera, and what happened to it, such as "Saved", on the far side. */
    private fun glance(content: IslandContent): CardPlan = CardPlan(
        icon = IslandIcon.Image(content.artwork!!),
        label = "",
        note = null,
        value = content.accessory,
        title = null,
        text = null,
        textLines = 0,
        avatar = null,
        picture = null,
        rows = emptyList(),
        bottomPadDp = 0f,
    )

    /** The song peek: the cover, then the title over the artist on the far side of the camera. */
    private fun peek(content: IslandContent, icon: IslandIcon): CardPlan {
        val title = content.title.trim()
        val artist = content.subtitle?.trim()?.takeIf { it.isNotEmpty() && !it.equals(title, ignoreCase = true) }
        return CardPlan(
            // The one photo a header may lead with: the peek stands in for the pill, which shows the cover.
            icon = content.artwork?.let { IslandIcon.Image(it) } ?: icon,
            label = "",
            note = null,
            value = IslandAccessory.None,
            title = title,
            text = artist,
            textLines = if (artist != null) 1 else 0,
            avatar = null,
            picture = null,
            rows = emptyList(),
            bottomPadDp = 0f,
        )
    }

    /** The glance's small drawings: the calendar before the event, the device before its percentage. */
    const val GLANCE_GLYPH_DP = 14f

    /** Between the calendar and the event. */
    const val GLANCE_EVENT_GAP_DP = 8f

    /** Between a device and its percentage. */
    const val GLANCE_BATTERY_GAP_DP = 4f

    /** The least between two batteries, which otherwise spread across the card. */
    const val GLANCE_BATTERIES_GAP_DP = 16f

    /** Between the date and the event under it. */
    const val GLANCE_LINE_GAP_DP = 4f

    /** Above and below the hairline over the batteries. */
    const val GLANCE_RULE_GAP_DP = 10f
    const val HAIRLINE_DP = 1f

    /** The glance is never narrower than this, so a short date and one battery still make a card. */
    const val GLANCE_MIN_BODY_DP = 188f

    /** What the glance says of its next event, such as "Standup at 10:30". */
    fun eventLine(event: IslandGlance.Event): String = "${event.title.trim()} at ${event.time.trim()}"

    /** The pull down glance: the date and the next event, then the batteries under a hairline. */
    private fun glanceCard(glance: IslandGlance, icon: IslandIcon, scale: Float): CardPlan {
        val event = glance.event?.let(::eventLine)
        val rows = Rows(IslandSizing.CARD_BOTTOM_PAD_DP)
        val day = IslandSizing.TITLE_LINE_SP * scale +
            if (event != null) GLANCE_LINE_GAP_DP + IslandSizing.TEXT_LINE_SP * scale else 0f
        rows.add(CardRowKind.DAY, day)
        if (glance.batteries.isNotEmpty()) {
            rows.add(CardRowKind.RULE, HAIRLINE_DP, gapDp = GLANCE_RULE_GAP_DP)
            rows.add(CardRowKind.BATTERIES, max(GLANCE_GLYPH_DP, IslandSizing.TEXT_LINE_SP * scale), gapDp = GLANCE_RULE_GAP_DP)
        }
        return CardPlan(
            icon = icon,
            label = "",
            note = null,
            value = IslandAccessory.None,
            title = glance.date,
            text = event,
            textLines = if (event != null) 1 else 0,
            avatar = null,
            picture = null,
            rows = rows.list,
            bottomPadDp = rows.bottomPadDp,
            glance = glance,
        )
    }

    /** Between two lines of the status card. */
    const val STATUS_LINE_GAP_DP = 10f

    /** The width every drawing before a line gets: the charging battery's, which is the widest. */
    const val STATUS_MARK_DP = 32f
    const val STATUS_MARK_GAP_DP = 10f

    /** A switch of the status card, across. On a narrow card it gives a little, never less than a finger needs. */
    const val SWITCH_DP = 52f
    private const val SWITCH_MIN_DP = 44f
    private const val SWITCHES = 6
    private const val SWITCH_GAP_DP = 8f

    fun switchDp(bodyWidthDp: Float): Float =
        ((bodyWidthDp - (SWITCHES - 1) * SWITCH_GAP_DP) / SWITCHES).coerceIn(SWITCH_MIN_DP, SWITCH_DP)

    /** From the start of one switch to the start of the next, so that all of them fill the row. */
    fun switchPitchDp(bodyWidthDp: Float): Float = (bodyWidthDp - switchDp(bodyWidthDp)) / (SWITCHES - 1)

    /**
     * The glance while Island stands in for the status bar: the date and the next alarm beside the
     * camera, a line each for what the phone is doing, and the switches. It is as wide as a card.
     * With an event and large text it can be a little taller than [MAX_BODY_DP], which costs the
     * window a resize as it opens.
     *
     * With the controls of a switch open it may need more than [bodyRoomDp]. Lines then give way until
     * it fits, the event first and then the others from the bottom up. The date, the switches and
     * the controls stay.
     */
    private fun statusCard(
        content: IslandContent,
        glance: IslandGlance,
        icon: IslandIcon,
        scale: Float,
        bodyWidthDp: Float,
        headerWidthDp: Float,
        measure: TextWidth,
        bodyRoomDp: Float,
    ): CardPlan {
        val labelInBody = headerNameDp(glance.date, scale, measure) > headerWidthDp
        val lines = glance.lines
        fun rowsWithout(dropped: Set<Int>): Rows {
            val rows = Rows(IslandSizing.CARD_BOTTOM_PAD_DP)
            rows.add(CardRowKind.RULE, HAIRLINE_DP)
            for (item in lines.indices - dropped) {
                rows.add(CardRowKind.STATUS_LINE, IslandSizing.TEXT_LINE_SP * scale, gapDp = STATUS_LINE_GAP_DP, item = item)
            }
            if (content.actions.isNotEmpty()) {
                // With every line gone the line over them is the one over the switches.
                if (dropped.isEmpty() || lines.indices.any { it !in dropped && lines[it].kind != IslandGlance.LineKind.PANEL }) {
                    rows.add(CardRowKind.RULE, HAIRLINE_DP, gapDp = STATUS_LINE_GAP_DP)
                }
                rows.add(CardRowKind.SWITCHES, switchDp(bodyWidthDp), gapDp = STATUS_LINE_GAP_DP)
            }
            if (labelInBody) rows.lead(IslandSizing.HEADER_LINE_SP * scale)
            return rows
        }
        val (events, others) = lines.indices.filter { lines[it].kind != IslandGlance.LineKind.PANEL }
            .partition { lines[it].kind == IslandGlance.LineKind.EVENT }
        val giveWay = if (glance.status?.panel == null) emptyList() else events + others.reversed()
        // Half a dp of give, as for the notifications: the height this takes plans the same rows again.
        val rows = (0..giveWay.size).map { rowsWithout(giveWay.take(it).toSet()) }.let { fewer ->
            fewer.firstOrNull { it.heightDp <= bodyRoomDp + 0.5f } ?: fewer.last()
        }
        return CardPlan(
            icon = icon,
            label = glance.date,
            note = null,
            value = IslandAccessory.None,
            title = null,
            text = null,
            textLines = 0,
            avatar = null,
            picture = null,
            rows = rows.list,
            bottomPadDp = rows.bottomPadDp,
            labelInBody = labelInBody,
            glance = glance,
        )
    }

    /** How much of the camera row the icon and [label] take. */
    private fun headerNameDp(label: String, scale: Float, measure: TextWidth): Float =
        IslandSizing.HEADER_ICON_DP + HEADER_ICON_GAP_DP + measure.widthDp(label, IslandSizing.HEADER_SP, scale, true, false)

    const val HEADER_ICON_GAP_DP = 6f

    /** The least width the caller's name keeps on the card of a call, whatever buttons want the room. */
    const val CALL_NAME_MIN_DP = 96f

    /** Between the caller's name and the first round button. */
    const val CALL_BUTTONS_GAP_DP = 8f

    /**
     * How many round buttons the row of a call card shows, of the [wanted] it has. Each takes
     * [TOUCH_ROW_DP] of the row and the name keeps at least [CALL_NAME_MIN_DP]. The buttons are
     * given up from the front, where the phone app's extras are: the last [required], which
     * hang up or answer, are never given up, however narrow the card is.
     *
     * @param bodyWidthDp the width of the row
     * @param hasAvatar whether the caller's photo stands before the name
     */
    fun callButtonCount(bodyWidthDp: Float, hasAvatar: Boolean, wanted: Int, required: Int = 1): Int {
        if (wanted <= 0) return 0
        val taken = (if (hasAvatar) AVATAR_DP + AVATAR_GAP_DP else 0f) + CALL_NAME_MIN_DP + CALL_BUTTONS_GAP_DP
        // The last circle reaches the card's right edge, so its target hangs over by the slack.
        val slack = (TOUCH_ROW_DP - ROUND_BUTTON_DP) / 2f
        val room = ((bodyWidthDp - taken + slack) / TOUCH_ROW_DP).toInt()
        return room.coerceIn(required.coerceIn(0, wanted), wanted)
    }

    /** A bar on its own still needs this much width to read as a bar. */
    private const val MIN_BAR_DP = 120f

    /** [linesOf] lets a line run this far over before it counts as two. */
    private const val LINE_SLACK = 1.04f

    /** How long ago a message came, at its widest: "now", "59m". */
    const val AGO_DP = 24f

    /**
     * How narrow a pop up showing [plan] can be: the width its longest row needs, and what the
     * two halves of its header need beside the camera. Null when it needs the whole card: a text
     * that wraps or is cut short, or a row that has no width of its own.
     *
     * Text is measured with [measure], which has to be the measure [plan] was given: the plan
     * then comes out the same when it is made again for the narrower card, and the card ends
     * the same distance after its longest line as it starts before it.
     */
    fun hug(
        plan: CardPlan,
        content: IslandContent,
        fontScale: Float = 1f,
        measure: TextWidth = TextWidth.Estimate,
        nowElapsedRealtime: Long? = null,
    ): CardHug? {
        if (plan.isWing || plan.hasMore || plan.textLines > 1 || plan.text?.contains('\n') == true) return null
        val scale = IslandSizing.fontScale(fontScale)
        fun measured(text: String, sizeSp: Float, medium: Boolean, display: Boolean = false): Float =
            measure.widthDp(text, sizeSp, scale, medium, display) + MEASURE_SLACK_DP

        plan.glance?.let { glance ->
            // Its switches are laid out for the whole card.
            if (glance.status != null) return null
            // The camera row holds nothing: the card is as wide as its longest line, or its least.
            val date = plan.title?.let { measured(it, IslandSizing.TITLE_SP, medium = true, display = true) } ?: 0f
            val event = plan.text?.let { GLANCE_GLYPH_DP + GLANCE_EVENT_GAP_DP + measured(it, IslandSizing.TEXT_SP, medium = false) } ?: 0f
            val batteries = glance.batteries.sumOf { battery ->
                (GLANCE_GLYPH_DP + GLANCE_BATTERY_GAP_DP + measured("${battery.percent}%", IslandSizing.COMPACT_SP, medium = true)).toDouble()
            }.toFloat() + (glance.batteries.size - 1).coerceAtLeast(0) * GLANCE_BATTERIES_GAP_DP
            return CardHug(maxOf(GLANCE_MIN_BODY_DP, date, event, batteries), 0f, 0f)
        }

        val name = if (plan.label.isBlank()) {
            IslandSizing.HEADER_ICON_DP
        } else {
            IslandSizing.HEADER_ICON_DP + HEADER_ICON_GAP_DP + measured(plan.label, IslandSizing.HEADER_SP, medium = true)
        }
        val named = name + (plan.note?.let { measured("  \u00B7  $it", IslandSizing.HEADER_SP, medium = true) } ?: 0f)

        val value = when {
            plan.value != IslandAccessory.None -> IslandSizing.accessoryWidthDp(plan.value, fontScale, nowElapsedRealtime)
            plan.ago -> AGO_DP * scale
            else -> 0f
        }
        var body = 0f
        for (row in plan.rows) {
            val width = when (row.kind) {
                // The live detail rides at the end of the name's own row.
                CardRowKind.LABEL -> named + if (value > 0f) LABEL_VALUE_GAP_DP + value else 0f
                CardRowKind.TEXT -> {
                    val beside = (if (plan.avatar != null) AVATAR_DP + AVATAR_GAP_DP else 0f) +
                        (if (plan.picture != null) AVATAR_DP + AVATAR_GAP_DP else 0f)
                    val title = plan.title?.let { measured(it, IslandSizing.TITLE_SP, medium = true, display = true) } ?: 0f
                    val text = plan.text?.let { measured(it, IslandSizing.TEXT_SP, medium = false) } ?: 0f
                    beside + max(title, text)
                }
                CardRowKind.PROGRESS -> MIN_BAR_DP
                CardRowKind.ACTIONS -> {
                    val shown = content.actions.take(3)
                    fun label(action: IslandAction) = (if (action.glyph != null) 24f else 0f) + measured(action.label, BUTTON_SP, medium = true)
                    when (shown.size) {
                        0 -> 0f
                        1 -> max(LONE_BUTTON_MIN_DP, label(shown[0]) + 2f * LONE_BUTTON_PAD_DP)
                        else -> shown.size * (shown.maxOf(::label) + 24f) + (shown.size - 1) * 8f
                    }
                }
                CardRowKind.CHIPS -> plan.chips.sumOf { replyChipWidthDp(it, fontScale, measure).toDouble() }.toFloat() +
                    (plan.chips.size - 1).coerceAtLeast(0) * REPLY_CHIP_GAP_DP
                // Players, clocks and calls are laid out for the whole card.
                else -> return null
            }
            body = max(body, width)
        }
        // A name that leads the body takes the live detail with it: the camera row holds nothing.
        return if (plan.labelInBody) CardHug(body, 0f, 0f) else CardHug(bodyDp = body, leadingDp = named, trailingDp = value)
    }

    /** Added to every measured line, so a width rounded to whole pixels still holds it. */
    const val MEASURE_SLACK_DP = 1f

    /** The size of a button's label, in sp. */
    const val BUTTON_SP = 14f

    /** Width of the button at the end of a wing. */
    fun chipWidthDp(action: IslandAction, fontScale: Float = 1f): Float =
        2f * CHIP_PAD_DP + (if (action.glyph != null) CHIP_GLYPH_DP else 0f) +
            IslandSizing.textWidthDp(action.label, IslandSizing.COMPACT_SP, fontScale, medium = true) + 1f

    /** How long ago something happened, the way a notification says it: "now", "5m", "2h", "3d". */
    fun agoLabel(elapsedMillis: Long): String {
        val minutes = elapsedMillis.coerceAtLeast(0L) / 60_000L
        return when {
            minutes < 1L -> "now"
            minutes < 60L -> "${minutes}m"
            minutes < 24L * 60L -> "${minutes / 60L}h"
            else -> "${minutes / (24L * 60L)}d"
        }
    }

    /**
     * A level as the header says it. Never "0%" for a level above nothing: a flashlight at its
     * faintest is still on.
     */
    fun levelPercentLabel(level: IslandLevel): String {
        val percent = (level.fraction * 100f).roundToInt()
        return "${if (level.value > 0) percent.coerceAtLeast(1) else percent}%"
    }

    /**
     * The level under a finger at [fraction] of the bar, from [min] to [max]. The bar runs from
     * nothing to [max], so its left end is below [min] and gives [min].
     */
    fun levelAt(fraction: Float, min: Int, max: Int): Int {
        if (max <= min) return max
        val f = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
        return (f * max).roundToInt().coerceIn(min, max)
    }

    /** The percentage a determinate progress stands at, as the header shows it. */
    fun percentLabel(fraction: Float): String =
        "${((if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)) * 100f).roundToInt()}%"

    private fun headerIcon(content: IslandContent): IslandIcon =
        content.details?.appIcon?.takeUnless { it is IslandIcon.Image }
            // The unread stack's card can list several apps, and each row carries its own logo.
            ?: content.icon.takeUnless { it is IslandIcon.Image || content.template == IslandTemplate.UNREAD }
            ?: IslandIcon.Glyph(
                when (content.template) {
                    IslandTemplate.MEDIA -> IslandGlyph.MUSIC
                    IslandTemplate.TIMER -> IslandGlyph.TIMER
                    IslandTemplate.CALL -> IslandGlyph.PHONE
                    IslandTemplate.MESSAGE, IslandTemplate.UNREAD -> IslandGlyph.MESSAGE
                    IslandTemplate.PROGRESS, IslandTemplate.STATUS -> IslandGlyph.APP
                    IslandTemplate.NOTIFICATIONS -> IslandGlyph.BELL
                },
            )

    private fun headerValue(content: IslandContent, hasBar: Boolean): IslandAccessory {
        val accessory = content.accessory
        return when {
            content.template == IslandTemplate.TIMER -> IslandAccessory.None
            // The bar under the text already draws the ring's progress; the number is what is left
            // to say. An unknown amount has no number, so it keeps its spinner.
            accessory is IslandAccessory.Ring && hasBar -> when (val progress = accessory.progress) {
                is IslandProgress.Fraction -> IslandAccessory.Label(percentLabel(progress.value))
                IslandProgress.Indeterminate -> accessory
                else -> IslandAccessory.None
            }
            // The words after a ring are the pill's short form of what the card's text says in full.
            accessory is IslandAccessory.Ring && accessory.label != null -> accessory.copy(label = null)
            accessory is IslandAccessory.Glyph && (content.icon as? IslandIcon.Glyph)?.glyph == accessory.glyph ->
                IslandAccessory.None
            // The sound output button of the card already shows this drawing, right under the camera row.
            accessory is IslandAccessory.Glyph && content.output?.glyph == accessory.glyph -> IslandAccessory.None
            accessory == IslandAccessory.None -> content.details?.chronometer?.let {
                if (it.countsDown) IslandAccessory.Countdown(it.baseElapsedRealtime) else IslandAccessory.Stopwatch(it.baseElapsedRealtime)
            } ?: IslandAccessory.None
            else -> accessory
        }
    }

    private fun barHeightDp(content: IslandContent): Float {
        val bar = content.details?.segmentedProgress ?: return BAR_DP
        return when {
            bar.startIcon != null || bar.endIcon != null -> ICON_BAR_DP
            bar.trackerIcon != null -> TRACKER_BAR_DP
            bar.points.isNotEmpty() -> POINT_BAR_DP
            else -> BAR_DP
        }
    }

    /**
     * How many of the [allowed] lines the text needs. In doubt it takes fewer: a few letters cut
     * short are better than an empty line under the text.
     */
    private fun linesOf(text: String, widthDp: Float, fontScale: Float, allowed: Int, measure: TextWidth): Int {
        if (allowed <= 1) return allowed.coerceAtLeast(0)
        var lines = 0
        for (paragraph in text.split('\n')) {
            val width = measure.widthDp(paragraph, IslandSizing.TEXT_SP, fontScale, false, false)
            lines += if (width > widthDp * LINE_SLACK && widthDp > 0f) ceil(width / widthDp).toInt().coerceAtMost(allowed) else 1
            if (lines >= allowed) return allowed
        }
        return lines
    }
}
