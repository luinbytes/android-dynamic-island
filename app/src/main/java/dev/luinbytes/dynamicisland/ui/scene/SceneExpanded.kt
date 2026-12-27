package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandReply
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.CardPlan
import dev.luinbytes.dynamicisland.geometry.CardRow
import dev.luinbytes.dynamicisland.geometry.CardRowKind
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.NoteCard
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.BarItem
import dev.luinbytes.dynamicisland.statusbar.StatusBarPlan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How far a round button's touch target reaches past the circle the eye sees. */
private val TouchSlack = ((IslandCards.TOUCH_ROW_DP - IslandCards.ROUND_BUTTON_DP) / 2f).dp

/**
 * A card or a pop up with something under the camera row. The row itself is the header: who it
 * is from on the leading side, the one live detail on the trailing side. The rows of the plan
 * stack under it at the heights the geometry reserved for them.
 */
@Composable
internal fun CardContent(
    stage: Stage,
    origin: Offset,
    onAction: (String) -> Unit,
    onSeek: (Long) -> Unit,
    onLevel: (Int) -> Unit = {},
    /**
     * An answer is to be sent: the reply button's ID, the answer's words, and whether it is a
     * ready answer sent as it was offered (true) or was typed into the reply field (false).
     */
    onReply: (String, String, Boolean) -> Unit = { _, _, _ -> },
    /** The reply field changed and holds something (true) or nothing. */
    onReplyTyping: (Boolean) -> Unit = {},
    /** The reply field's close button was pressed. */
    onReplyClose: () -> Unit = {},
    /** A switch of the status card was held, or the one whose controls are open was tapped. */
    onHold: (String) -> Unit = {},
    /** A slider of those controls was set. */
    onSlider: (String, Int) -> Unit = { _, _ -> },
) {
    CompositionLocalProvider(LocalStaleStage provides stage.stale) {
        CardRows(stage, origin, onAction, onSeek, onLevel, onReply, onReplyTyping, onReplyClose, onHold, onSlider)
    }
}

/**
 * The answer being typed on one pop up or expanded notification, and what its reply field reports.
 * [draft] lives in the composition of that pop up or card and nowhere else: it is not in the
 * engine, not in the snapshot and not in the debug report, and it goes when the pop up or card goes.
 */
internal class ReplyDraft(
    val draft: TextFieldValue,
    /** True while the field is on screen. */
    val composing: Boolean,
    val onDraft: (TextFieldValue) -> Unit,
    val onSend: (String, String, Boolean) -> Unit,
    val onClose: () -> Unit,
)

@Composable
private fun CardRows(
    stage: Stage,
    origin: Offset,
    onAction: (String) -> Unit,
    onSeek: (Long) -> Unit,
    onLevel: (Int) -> Unit = {},
    onReply: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onReplyTyping: (Boolean) -> Unit = {},
    onReplyClose: () -> Unit = {},
    onHold: (String) -> Unit = {},
    onSlider: (String, Int) -> Unit = { _, _ -> },
) {
    val plan = stage.plan ?: return
    val content = stage.content
    val accent = Color(content.accent)
    val layout = stage.layout
    // Kept while this pop up or card is on screen, so a field that closed by itself has lost
    // nothing. The notifications card keeps one for each notification that was expanded on it.
    val drafts = remember { mutableStateMapOf<String, TextFieldValue>() }
    var sent by remember { mutableStateOf<String?>(null) }
    val on = plan.notes.firstOrNull { it.row.open }?.row?.id.orEmpty()
    val composing = plan.rows.any { it.kind == CardRowKind.REPLY } || plan.notes.any(NoteCard::composing)
    val typing by rememberUpdatedState(onReplyTyping)
    LaunchedEffect(composing, on) {
        // The host hears whether there is text when the field opens, also one filled by a ready answer.
        if (composing) {
            typing(!drafts[on]?.text.isNullOrBlank())
        } else {
            // A notification that folded as its answer went: the words are gone with it. One that
            // could not be sent stays open and keeps them.
            sent?.takeIf { it != on }?.let(drafts::remove)
            sent = null
        }
    }
    val reply = ReplyDraft(
        draft = drafts[on] ?: TextFieldValue(""),
        composing = composing,
        onDraft = { next ->
            drafts[on] = next
            if (composing) onReplyTyping(next.text.isNotBlank())
        },
        onSend = { actionId, text, fromChoice ->
            if (!fromChoice) sent = on
            onReply(actionId, text, fromChoice)
        },
        onClose = onReplyClose,
    )
    Box(Modifier.fillMaxSize()) {
        // The sound output is named on its own button, so its note in the header is only shown whole.
        CardHeader(plan, layout, origin, accent, essential = content.appLabel.isNullOrBlank(), wholeNote = content.output != null)
        Column(Modifier.placeAt(layout.body, origin)) {
            val bodyWidthDp = layout.body.width / layout.density
            // The plan keeps the room of open controls among the lines, and they are drawn under the switches.
            val (room, rows) = plan.rows.partition { it.kind == CardRowKind.STATUS_LINE && plan.glance?.lines?.getOrNull(it.item)?.kind == IslandGlance.LineKind.PANEL }
            for (row in rows) {
                if (row.gapBeforeDp > 0f) Spacer(Modifier.height(row.gapBeforeDp.dp))
                Box(Modifier.fillMaxWidth().height(row.heightDp.dp), contentAlignment = Alignment.CenterStart) {
                    CardRowContent(row, plan, content, accent, bodyWidthDp, stage.pending, onAction, onSeek, onLevel, reply, onHold)
                }
                val panel = plan.glance?.status?.panel?.takeIf { row.kind == CardRowKind.SWITCHES && room.isNotEmpty() } ?: continue
                val line = room.first()
                Spacer(Modifier.height(line.gapBeforeDp.dp))
                Box(Modifier.fillMaxWidth().height((room.sumOf { (it.gapBeforeDp + it.heightDp).toDouble() } - line.gapBeforeDp).dp)) {
                    SwitchPanel(panel, accent, line.heightDp.dp, line.gapBeforeDp.dp, onAction, onSlider)
                }
            }
        }
        if (plan.hasMore) {
            // There is more to read: the same small handle a sheet has says it can be pulled.
            val d = layout.density
            val pill = layout.pill
            val handle = RectPx(
                pill.centerX - GrabberWidthDp / 2f * d,
                pill.bottom - (GrabberRiseDp + GrabberHeightDp) * d,
                pill.centerX + GrabberWidthDp / 2f * d,
                pill.bottom - GrabberRiseDp * d,
            )
            Box(Modifier.placeAt(handle, origin).background(SceneColors.Ink.copy(alpha = 0.3f), CircleShape))
        }
    }
}

private const val GrabberWidthDp = 24f
private const val GrabberHeightDp = 3f
private const val GrabberRiseDp = 5f

/** Less room than this and a name is cut to a stub that says nothing, so the icon stands alone. */
private val MinLabelRoom = 64.dp
private val HeaderIconGap = IslandCards.HEADER_ICON_GAP_DP.dp

/**
 * The empty edge a small icon keeps inside its own box. The header icon is moved out by this
 * much, so its ink and not its box lines up with the first letter of every line under it.
 */
private val IconEdge = 1.5.dp
private val HeaderValueGap = 8.dp
private val MinValueRoom = 36.dp

/** The first two words of a header note with the mark of a cut, or the note itself when it has no more than two. */
internal fun shortestNote(note: String): String {
    val words = note.trim().split(Regex("\\s+"))
    return if (words.size <= 2) note.trim() else words.take(2).joinToString(" ") + "\u2026"
}

/** True inside the header of a card whose activity stopped updating, see [Stage.stale]. */
private val LocalStaleStage = compositionLocalOf { false }

/** The one live detail of a card, or how long ago it arrived when it has no other. */
@Composable
private fun HeaderValue(plan: CardPlan, accent: Color) {
    val posted = plan.postedAtMillis
    val quiet = SceneType.Header.copy(color = SceneColors.InkSecondary)
    when {
        // An activity that stopped updating keeps its last value, dimmed: it may no longer be true.
        plan.value != IslandAccessory.None && LocalStaleStage.current ->
            Box(Modifier.alpha(STALE_ALPHA)) { AccessoryView(plan.value, accent) }
        plan.value != IslandAccessory.None -> AccessoryView(plan.value, accent)
        plan.clock -> SceneText(LocalBarTime.current, quiet)
        plan.glance?.status?.alarm != null -> Row(
            horizontalArrangement = Arrangement.spacedBy(IslandCards.GLANCE_BATTERY_GAP_DP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusItem(BarItem.ALARM, plan.glance.status.bar)
            SceneText(plan.glance.status.alarm, quiet)
        }
        !plan.ago -> Box(Modifier)
        posted != null -> AgoText(posted, quiet)
        // Nothing says when: a pop up is on screen because it happened just now.
        else -> SceneText(IslandCards.agoLabel(0L), quiet)
    }
}

/**
 * The camera row of a card: the small icon and the app's name at the start, the live detail at
 * the end, and the note wherever the camera leaves room for it. Everything is sized to the room
 * that is really free, so nothing is cut short beside an empty stretch of the row:
 *
 * - With no camera between the two halves the row is one strip. The detail takes what it needs
 *   and the name and note share the rest.
 * - With the camera in the middle, the name stays before it. A note that does not fit there
 *   moves to the far side of the camera instead of being cut short, and ends where the detail
 *   starts: everything past the camera is right aligned to the card's right edge.
 *
 * A name that does not fit beside a wide camera is left out rather than cut to two letters,
 * unless it is [essential]: the only place the card says what it is. The plan moves a name that
 * cannot fit at all into the body, see [CardPlan.labelInBody]. The whole header then goes with
 * it, the detail included, and the camera row stays empty.
 */
@Composable
private fun CardHeader(
    plan: CardPlan,
    layout: IslandLayout,
    origin: Offset,
    accent: Color,
    essential: Boolean,
    wholeNote: Boolean = false,
) {
    val leading = layout.leading
    val trailing = layout.trailing
    // The plain glance keeps the camera row empty, whatever room the display leaves there.
    if (plan.labelInBody || (plan.glance != null && plan.glance.status == null) || leading.isEmpty || trailing.isEmpty) return
    val row = leading.union(trailing)
    val split = trailing.left - leading.right > (IslandSizing.HEADER_GAP_DP + 1f) * layout.density
    val holeStart = (leading.right - row.left).roundToInt()
    val holeEnd = (trailing.left - row.left).roundToInt()
    val quiet = SceneType.Header.copy(color = SceneColors.InkTertiary)
    val named = !plan.labelInBody
    val noteText = plan.note?.takeIf { named }
    Layout(
        content = {
            if (named) IslandIconView(plan.icon, accent, IslandSizing.HEADER_ICON_DP.dp) else Box(Modifier)
            FadingText(if (named) plan.label else "", SceneType.Header, words = true)
            SceneText("  \u00B7  ", quiet)
            WordText(noteText.orEmpty(), quiet)
            HeaderValue(plan, accent)
            // Never placed: how wide the shortest cut of the note worth showing is.
            SceneText(noteText?.let { shortestNote(it) }.orEmpty(), quiet)
            // The note in the name's place, for a card whose note is its name. See below.
            FadingText(noteText?.takeIf { plan.noteNames }.orEmpty(), SceneType.Header, words = true)
        },
        modifier = Modifier.placeAt(row, origin),
    ) { measurables, constraints ->
        val loose = Constraints()
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val icon = measurables[0].measure(loose)
        val value = measurables[4].measure(loose)
        val valueGap = HeaderValueGap.roundToPx()
        val iconGap = if (icon.width > 0) HeaderIconGap.roundToPx() else 0
        // Only at the card's own left edge. After a camera at the start of the row there is no line to meet.
        val edge = if (icon.width > 0 && layout.leading.left <= layout.body.left + 0.5f) IconEdge.roundToPx() else 0

        // The detail first: it is short, and it is the part that changes.
        val valueRoom = if (split) width - holeEnd else max(MinValueRoom.roundToPx(), (width * 0.45f).roundToInt())
        val valueWidth = min(value.width, valueRoom)
        val valueScale = if (value.width > 0) min(1f, min(valueWidth / value.width.toFloat(), height / value.height.toFloat())) else 1f
        val valueShown = (value.width * valueScale).roundToInt()
        val valueLeft = width - valueShown

        val startEnd = if (split) holeStart else valueLeft - if (valueShown > 0) valueGap else 0
        val room = startEnd - icon.width - iconGap + edge
        val wanted = if (!named || plan.label.isBlank()) 0 else measurables[1].maxIntrinsicWidth(height)
        var label = when {
            wanted == 0 || room <= 0 -> null
            wanted <= room || essential || room >= MinLabelRoom.roundToPx() ->
                measurables[1].measure(Constraints(maxWidth = room))
            else -> null
        }

        var note: Placeable? = null
        var separator: Placeable? = null
        var noteX = 0
        var separatorX = 0
        if (noteText != null) {
            val noteWanted = measurables[3].maxIntrinsicWidth(height)
            // A note is shown whole, or cut after its second word at the earliest: one word and
            // a piece of the next is a fragment that says nothing.
            val noteLeast = if (wholeNote) noteWanted else min(noteWanted, measurables[5].maxIntrinsicWidth(height))
            val dot = measurables[2].maxIntrinsicWidth(height)
            val labelWidth = label?.width ?: 0
            val beside = if (label != null) room - labelWidth - dot else 0
            // Past the camera the note ends where the detail starts, with the dot between them.
            val beyondEnd = if (valueShown > 0) valueLeft - dot else width
            val beyond = if (split) beyondEnd - holeEnd else 0
            when {
                label != null && noteWanted <= beside -> {
                    separator = measurables[2].measure(loose)
                    note = measurables[3].measure(Constraints(maxWidth = beside))
                    separatorX = icon.width + iconGap - edge + labelWidth
                    noteX = separatorX + separator.width
                }
                // Past the camera, where the row is empty, before it is cut short on this side.
                beyond >= noteLeast && beyond >= beside -> {
                    val placed = measurables[3].measure(Constraints(maxWidth = beyond))
                    note = placed
                    noteX = beyondEnd - placed.width
                    if (valueShown > 0) {
                        separator = measurables[2].measure(loose)
                        separatorX = beyondEnd
                    }
                }
                label != null && beside >= noteLeast -> {
                    separator = measurables[2].measure(loose)
                    note = measurables[3].measure(Constraints(maxWidth = beside))
                    separatorX = icon.width + iconGap - edge + labelWidth
                    noteX = separatorX + separator.width
                }
                // No room on either side, and the note is the only place the card says which
                // one it is: a timer's name. It takes the place of the app's name, whose icon
                // stays beside it.
                plan.noteNames && room > 0 -> label = measurables[6].measure(Constraints(maxWidth = room))
            }
        }
        layout(width, height) {
            fun centred(placeable: Placeable) = (height - placeable.height) / 2
            if (icon.width > 0) icon.place(-edge, centred(icon))
            label?.let { it.place(icon.width + iconGap - edge, centred(it)) }
            note?.let { placed ->
                separator?.let { it.place(separatorX, centred(it)) }
                placed.place(noteX, centred(placed))
            }
            if (valueShown > 0) {
                value.placeWithLayer(valueLeft, ((height - value.height * valueScale) / 2f).roundToInt()) {
                    scaleX = valueScale
                    scaleY = valueScale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
            }
        }
    }
}

/**
 * The whole header as the first line of the body, where the camera row has no room for the name:
 * the app's icon and name at the left edge, the live detail at the right edge.
 */
@Composable
private fun LabelRow(plan: CardPlan, accent: Color) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            IslandIconView(plan.icon, accent, IslandSizing.HEADER_ICON_DP.dp, Modifier.offset(x = -IconEdge))
            Spacer(Modifier.width(HeaderIconGap - IconEdge))
            FadingText(plan.label, SceneType.Header, Modifier.weight(1f, fill = false), words = true)
            plan.note?.let {
                val quiet = SceneType.Header.copy(color = SceneColors.InkTertiary)
                SceneText("  \u00B7  ", quiet)
                SceneText(it, quiet, Modifier.weight(1f, fill = false))
            }
        }
        if (plan.value != IslandAccessory.None || plan.ago || plan.clock || plan.glance?.status?.alarm != null) {
            Spacer(Modifier.width(IslandCards.LABEL_VALUE_GAP_DP.dp))
            // At its own height: a ring is a little taller than the line and may reach past it.
            Box(Modifier.wrapContentHeight(unbounded = true)) { HeaderValue(plan, accent) }
        }
    }
}

@Composable
private fun CardRowContent(
    row: CardRow,
    plan: CardPlan,
    content: IslandContent,
    accent: Color,
    bodyWidthDp: Float,
    pending: Set<String>,
    onAction: (String) -> Unit,
    onSeek: (Long) -> Unit,
    onLevel: (Int) -> Unit,
    typed: ReplyDraft,
    onHold: (String) -> Unit,
) {
    when (row.kind) {
        CardRowKind.LABEL -> LabelRow(plan, accent)
        CardRowKind.MEDIA -> MediaRow(plan, content, accent, onAction)
        CardRowKind.SEEK -> (content.progress as? IslandProgress.Playback)?.let { SeekRow(it, onSeek) }
        CardRowKind.TRANSPORT -> TransportRow(content.actions, bodyWidthDp, onAction)
        CardRowKind.TIMER -> TimerRow(content, accent, pending, onAction)
        CardRowKind.CALL -> CallRow(plan, content, accent, bodyWidthDp, pending, onAction)
        CardRowKind.TEXT -> TextRow(plan, accent)
        CardRowKind.PROGRESS -> ProgressRow(content, accent, row.heightDp)
        CardRowKind.ACTIONS -> PillButtonRow(content.actions, accent, onAction, pending = pending, widthDp = bodyWidthDp)
        CardRowKind.LEVEL -> content.level?.let { level ->
            if (content.template == IslandTemplate.MEDIA) {
                VolumeRow(level, onLevel)
            } else {
                val button = content.actions.firstOrNull()
                BrightnessRow(level, button, accent, onLevel, onAction, pending = button != null && button.id in pending)
            }
        }
        CardRowKind.CHIPS -> content.reply?.let { reply ->
            ReadyAnswers(plan.chips, reply, typed, onAction)
        }
        CardRowKind.UNREAD -> content.unread.getOrNull(row.item)?.let { unread -> UnreadRow(unread) { onAction(unread.id) } }
        CardRowKind.NOTIFICATIONS -> NotificationList(plan.notes, plan.listDp, content.actions.firstOrNull(), typed, onAction)
        CardRowKind.BATTERY -> (content.accessory as? IslandAccessory.Battery)?.let { battery ->
            BatteryReading(
                battery,
                accent,
                SceneType.Title,
                ring = IslandCards.BATTERY_RING_DP.dp,
                stroke = 4.dp,
                gap = IslandCards.AVATAR_GAP_DP.dp,
            )
        }
        CardRowKind.DAY -> DayRow(plan)
        CardRowKind.RULE -> Box(Modifier.fillMaxSize().background(SceneColors.Keyline))
        CardRowKind.BATTERIES -> plan.glance?.let { BatteriesRow(it.batteries, accent) }
        CardRowKind.STATUS_LINE -> plan.glance?.run { lines.getOrNull(row.item)?.let { line -> status?.let { StatusLine(line, it.bar) } } }
        CardRowKind.SWITCHES -> SwitchRow(content.actions, accent, bodyWidthDp, onAction, plan.glance?.status?.panel?.id, onHold)
        CardRowKind.REPLY -> content.reply?.let { reply -> ReplyField(reply, typed, accent) }
    }
}

/** The ready answers [chips] of [reply] in a row. */
@Composable
internal fun ReadyAnswers(chips: List<String>, reply: IslandReply, typed: ReplyDraft, onAction: (String) -> Unit) =
    ReplyChipRow(chips, spoken = if (reply.editBeforeSend) REPLY_CHIP_EDIT_SPOKEN else REPLY_CHIP_SPOKEN) { text ->
        if (reply.editBeforeSend) {
            // Its app wants this answer looked at first: it goes into the field, cursor at its
            // end, and nothing is sent. The Reply button opens the field, or the app where the
            // Island cannot have a keyboard.
            typed.onDraft(TextFieldValue(text, TextRange(text.length)))
            if (!typed.composing) onAction(reply.actionId)
        } else {
            typed.onSend(reply.actionId, text, true)
        }
    }

/** The field an answer to [reply] is typed into. */
@Composable
internal fun ReplyField(reply: IslandReply, typed: ReplyDraft, accent: Color) = ReplyRow(
    draft = typed.draft,
    onDraft = typed.onDraft,
    hint = reply.hint,
    accent = accent,
    onSend = { text -> typed.onSend(reply.actionId, text, false) },
    onClose = typed.onClose,
)

/** One line of the status card: its drawing as the pill has it, its name, and at the end how it is doing. */
@Composable
private fun StatusLine(line: IslandGlance.Line, bar: BarFacts) = Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.width(IslandCards.STATUS_MARK_DP.dp), Alignment.CenterStart) {
        when (line.kind) {
            IslandGlance.LineKind.EVENT -> GlyphImage(IslandGlyph.CALENDAR, SceneColors.Ink, StatusBarPlan.GLYPH_DP.dp)
            IslandGlance.LineKind.BATTERY -> StatusItem(BarItem.BATTERY, bar)
            IslandGlance.LineKind.WIFI -> StatusItem(BarItem.WIFI, bar)
            IslandGlance.LineKind.MOBILE -> StatusItem(BarItem.SIGNAL, bar)
            IslandGlance.LineKind.AIRPLANE -> StatusItem(BarItem.AIRPLANE, bar)
            IslandGlance.LineKind.HEADPHONES -> GlyphImage(IslandGlyph.HEADPHONES, SceneColors.Ink, StatusBarPlan.GLYPH_DP.dp)
            IslandGlance.LineKind.PANEL -> Unit
        }
    }
    Spacer(Modifier.width(IslandCards.STATUS_MARK_GAP_DP.dp))
    FadingText(line.name, SceneType.Body.copy(color = SceneColors.Ink), Modifier.weight(1f), words = true)
    line.detail?.let {
        Spacer(Modifier.width(IslandCards.LABEL_VALUE_GAP_DP.dp))
        SceneText(it, SceneType.Body)
    }
}

/** The glance's date, and under it the next event with a calendar before it. */
@Composable
private fun DayRow(plan: CardPlan) {
    Column(Modifier.wrapContentHeight(unbounded = true)) {
        plan.title?.let { FadingText(it, SceneType.Title, words = true, minKept = MIN_TITLE_KEPT) }
        plan.text?.let { event ->
            Spacer(Modifier.height(IslandCards.GLANCE_LINE_GAP_DP.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphImage(IslandGlyph.CALENDAR, SceneColors.InkSecondary, IslandCards.GLANCE_GLYPH_DP.dp)
                Spacer(Modifier.width(IslandCards.GLANCE_EVENT_GAP_DP.dp))
                FadingText(event, SceneType.Body, words = true)
            }
        }
    }
}

/**
 * The glance's batteries, spread across the card: a small drawing of each device in the
 * [accent], and its percentage in plain ink. One that is low is amber, drawing and number.
 */
@Composable
private fun BatteriesRow(batteries: List<IslandGlance.Battery>, accent: Color) {
    Row(
        Modifier.fillMaxSize(),
        // The card is hugged wide enough for the least gap between them, see IslandCards.hug.
        horizontalArrangement = if (batteries.size > 1) Arrangement.SpaceBetween else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (battery in batteries) {
            val low = Color(IslandPalette.LOW_CHARGE).takeIf { battery.low }
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphImage(battery.device.glyph, low ?: accent, IslandCards.GLANCE_GLYPH_DP.dp)
                Spacer(Modifier.width(IslandCards.GLANCE_BATTERY_GAP_DP.dp))
                RollingText("${battery.percent}%", SceneType.Compact.copy(color = low ?: SceneColors.Ink))
            }
        }
    }
}

/** The drawing the glance shows for a device. */
private val IslandGlance.Device.glyph: IslandGlyph
    get() = when (this) {
        IslandGlance.Device.PHONE -> IslandGlyph.SMARTPHONE
        IslandGlance.Device.HEADPHONES -> IslandGlyph.HEADPHONES
    }

@Composable
private fun TitleLines(plan: CardPlan, modifier: Modifier = Modifier) {
    // Unbounded: the row is exactly as tall as these lines, and a pixel lost to rounding must
    // not cost the text its second line.
    Column(modifier.wrapContentHeight(unbounded = true)) {
        plan.title?.let { FadingText(it, SceneType.Title, words = true, minKept = MIN_TITLE_KEPT) }
        plan.text?.let { FadingText(it, SceneType.Body, maxLines = plan.textLines.coerceAtLeast(1), words = true) }
    }
}

@Composable
private fun MediaRow(plan: CardPlan, content: IslandContent, accent: Color, onAction: (String) -> Unit) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        if (content.artwork != null) {
            // A cover is square. A screenshot stands upright, taller, as the phone is held.
            val pictured = IslandCards.pictured(content)
            val shape = RoundedCornerShape(if (pictured) 8.dp else 10.dp)
            val size = (if (pictured) IslandCards.PICTURE_DP else IslandCards.ARTWORK_DP).dp
            val aspect = if (pictured) IslandCards.PICTURE_ASPECT else 1f
            if (LocalMotion.current.calm) {
                BitmapImage(content.artwork, size, shape, accent, aspect = aspect)
            } else {
                Crossfade(content.artwork, animationSpec = tween(260), label = "artwork") { art ->
                    BitmapImage(art, size, shape, accent, aspect = aspect)
                }
            }
            Spacer(Modifier.width(IslandCards.AVATAR_GAP_DP.dp))
        }
        TitleLines(plan, Modifier.weight(1f))
        content.output?.let { output ->
            Spacer(Modifier.width(8.dp))
            OutputButton(output, { onAction(output.id) })
        }
    }
}

/**
 * The left edge of each button in a row of media buttons, in dp from the left of the card body.
 *
 * Play or pause ([primary], an index or -1) sits on the card's centre line whatever stands beside
 * it, so it does not jump when a player adds or drops a button between tracks. The others step
 * outwards from it at one even pitch, sized as if both sides were as full as the fuller one.
 * Without a main button, or when that would not fit the body, the group is simply centred.
 */
internal fun transportOffsets(count: Int, primary: Int, bodyWidthDp: Float, targetDp: Float): List<Float> {
    if (count <= 0) return emptyList()
    fun row(anchor: Int?): List<Float> {
        val places = if (anchor == null) count else 2 * max(anchor, count - 1 - anchor) + 1
        // On a card too narrow for every target the targets overlap a little; the 40 dp circles do not.
        val spacing = if (places > 1) ((bodyWidthDp - places * targetDp) / (places - 1)).coerceIn(-8f, 24f) else 0f
        val pitch = targetDp + spacing
        val first = if (anchor == null) {
            (bodyWidthDp - (count * targetDp + (count - 1) * spacing)) / 2f
        } else {
            bodyWidthDp / 2f - targetDp / 2f - anchor * pitch
        }
        return List(count) { first + it * pitch }
    }
    val anchored = row(primary.takeIf { it in 0 until count })
    val centred = row(null)
    fun List<Float>.pitch() = if (size > 1) this[1] - this[0] else targetDp
    // A main button far off the middle of a long row would push the others off the card, or
    // squeeze them together where the same row centred has room.
    val fits = anchored.first() >= -0.5f && anchored.last() + targetDp <= bodyWidthDp + 0.5f
    val squeezed = anchored.pitch() < targetDp - 0.001f && centred.pitch() > anchored.pitch()
    return if (fits && !squeezed) anchored else centred
}

@Composable
private fun TransportRow(all: List<IslandAction>, bodyWidthDp: Float, onAction: (String) -> Unit) {
    val actions = all.take(5)
    val primary = actions.indexOfFirst { it.role == IslandActionRole.PRIMARY }
    Layout(
        content = { actions.forEach { action -> TransportButton(action, { onAction(action.id) }) } },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints()) }
        // The width the row really got, which is the body width but for rounding.
        val widthDp = if (constraints.hasBoundedWidth) constraints.maxWidth.toDp().value else bodyWidthDp
        val offsets = transportOffsets(placeables.size, primary, widthDp, TouchTarget.value)
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else placeables.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth.takeIf { constraints.hasBoundedWidth } ?: bodyWidthDp.dp.roundToPx(), height) {
            placeables.forEachIndexed { i, placeable ->
                placeable.placeRelative(offsets[i].dp.roundToPx(), (height - placeable.height) / 2)
            }
        }
    }
}

/** The most round buttons the row of a call has. */
private const val MaxCallButtons = 3

@Composable
private fun ActionCluster(actions: List<IslandAction>, accent: Color, pending: Set<String>, onAction: (String) -> Unit) {
    // The 48 dp targets touch, which leaves 8 dp between the 40 dp circles.
    Row(verticalAlignment = Alignment.CenterVertically) {
        actions.take(3).forEach { action ->
            RoundActionButton(action, accent, { onAction(action.id) }, pending = action.id in pending)
        }
    }
}

/** Round controls at the leading edge, the large clock at the trailing edge. */
@Composable
private fun TimerRow(content: IslandContent, accent: Color, pending: Set<String>, onAction: (String) -> Unit) {
    val style = SceneType.Hero.copy(color = accent)
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        // The circles line up with the header icon, not the edge of their touch targets.
        Box(Modifier.offset(x = -TouchSlack)) {
            ActionCluster(content.actions, accent, pending, onAction)
        }
        Spacer(Modifier.width(8.dp))
        FitBox(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterEnd) {
            val accessory = content.accessory
            val progress = content.progress
            when {
                accessory is IslandAccessory.Countdown -> CountdownText(accessory.endElapsedRealtime, style)
                accessory is IslandAccessory.Stopwatch -> StopwatchText(accessory.startElapsedRealtime, style)
                // A paused clock is grey, here and in the pill, so it reads as stopped at a glance.
                accessory is IslandAccessory.Frozen -> SceneText(accessory.text, style.copy(color = SceneColors.InkSecondary))
                accessory is IslandAccessory.Label -> SceneText(accessory.text, style)
                progress is IslandProgress.Timed -> CountdownText(progress.endElapsedRealtime, style)
                else -> content.subtitle?.let { SceneText(it, SceneType.Title.copy(color = accent)) }
            }
        }
    }
}

/**
 * The caller, with hang up and answer at the trailing edge. The phone app's own extra buttons,
 * such as Speaker and Mute, stand before Hang up where the row has room beside the name.
 */
@Composable
private fun CallRow(
    plan: CardPlan,
    content: IslandContent,
    accent: Color,
    bodyWidthDp: Float,
    pending: Set<String>,
    onAction: (String) -> Unit,
) {
    val wanted = content.actions.takeLast(MaxCallButtons)
    val required = wanted.count { it.role == IslandActionRole.DESTRUCTIVE || it.role == IslandActionRole.POSITIVE }
    val shown = wanted.takeLast(IslandCards.callButtonCount(bodyWidthDp, plan.avatar != null, wanted.size, required))
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        plan.avatar?.let {
            BitmapImage(it.bitmap, IslandCards.AVATAR_DP.dp, CircleShape, accent)
            Spacer(Modifier.width(IslandCards.AVATAR_GAP_DP.dp))
        }
        TitleLines(plan, Modifier.weight(1f))
        if (shown.isNotEmpty()) {
            Spacer(Modifier.width(IslandCards.CALL_BUTTONS_GAP_DP.dp))
            Box(Modifier.offset(x = TouchSlack)) {
                ActionCluster(shown, accent, pending, onAction)
            }
        }
    }
}

/** Title and text, with the sender's photo before them and the notification's picture after. */
@Composable
private fun TextRow(plan: CardPlan, accent: Color) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        plan.avatar?.let {
            BitmapImage(it.bitmap, IslandCards.AVATAR_DP.dp, if (it.circular) CircleShape else RoundedCornerShape(10.dp), accent)
            Spacer(Modifier.width(IslandCards.AVATAR_GAP_DP.dp))
        }
        TitleLines(plan, Modifier.weight(1f))
        plan.picture?.let {
            Spacer(Modifier.width(IslandCards.AVATAR_GAP_DP.dp))
            BitmapImage(it, IslandCards.AVATAR_DP.dp, RoundedCornerShape(10.dp), accent)
        }
    }
}

@Composable
private fun ProgressRow(content: IslandContent, accent: Color, heightDp: Float) {
    val segmented = content.details?.segmentedProgress
    val progress = content.progress
    when {
        segmented != null -> SegmentedProgress(segmented)
        progress == null -> Unit
        // The slim bar of a player that reports no position, in the ink of the seek bar it stands in for.
        heightDp < IslandCards.BAR_DP -> LinearProgress(progress, SceneColors.Ink, height = heightDp.dp)
        else -> LinearProgress(progress, accent, height = heightDp.dp)
    }
}
