package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.NoteCard
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The time as the status bar tells it, for a card that keeps it in its header. */
internal val LocalBarTime = compositionLocalOf { "" }

/** A finger that moved a row this far across, or let go of it this fast, clears it. */
private const val CLEAR_FRACTION = 0.35f
private val ClearSpeed = 900.dp

/** How much of a finger's way a row that may not be cleared follows, to say so. */
private const val STUCK = 0.15f

/** How long a cleared row stays out of sight for Android to take its notification away. One that is still there comes back. */
private const val CLEAR_WAIT_MS = 600L

/** The list takes a drag a little before the card would, which waits for [IslandGesture]'s slop. */
private val ListSlop = 6.dp

/** What a card of the list is filled with: the panels of the status card on the black body, opaque so nothing shows through. */
private val NoteFill = Color.White.copy(alpha = 0.08f).compositeOver(Color.Black)

/** The cards tucked under one that stands for several, the nearer first. */
private val TuckedFills = listOf(0.06f, 0.045f).map { Color.White.copy(alpha = it).compositeOver(Color.Black) }
private val TuckedInset = 12.dp
private val NoteRadius = 20.dp
private val NoteShape = RoundedCornerShape(NoteRadius)

private val NoteTitle = SceneType.style(
    IslandCards.NOTE_TITLE_SP.sp,
    FontWeight.SemiBold,
    lineHeight = IslandCards.NOTE_TITLE_LINE_SP.sp,
    // The face itself, where the phone has it, and not a medium one made bolder.
    family = FontFamily(Font(DeviceFontFamilyName("google-sans-text"), FontWeight.SemiBold)),
)

/** How a card grows and folds, and the list with it: as fast as the Island under it, and without its bounce. */
@Composable
private fun <T> growth(): AnimationSpec<T> = if (LocalMotion.current.calm) snap() else spring(stiffness = GROWTH_STIFFNESS)

private const val GROWTH_STIFFNESS = 500f

/** The scroll that follows a growing card, in steps fine enough that it does not end before the card does. */
private const val WHOLE = 10_000f

/**
 * The phone's notifications as cards, [listDp] of them at a time. The rest are a scroll away, and
 * the line under the list counts them. One that is expanded is scrolled into view.
 */
@Composable
internal fun NotificationList(notes: List<NoteCard>, listDp: Float, clear: IslandAction?, typed: ReplyDraft, onAction: (String) -> Unit) {
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val shownDp = animateFloatAsState(listDp, growth(), label = "list")
    val ready = readyCards(notes, listDp)
    val open = notes.indexOfFirst { it.row.open }
    val latest by rememberUpdatedState(notes to listDp)
    val grows = growth<Float>()
    LaunchedEffect(notes.getOrNull(open)?.row?.id) {
        if (open < 0) return@LaunchedEffect
        // All the way through the growth, since the list cannot scroll further than it has grown.
        val from = scroll.value.toFloat()
        animate(0f, WHOLE, animationSpec = grows) { along, _ ->
            val (cards, roomDp) = latest
            val (top, end) = with(density) {
                // Each card is whole pixels tall, and so is each gap.
                val before = cards.take(open).sumOf { it.heightDp.dp.roundToPx() + IslandCards.NOTE_GAP_DP.dp.roundToPx() }
                before.toFloat() to (before + (cards.getOrNull(open)?.heightDp ?: 0f).dp.roundToPx() - roomDp.dp.roundToPx()).toFloat()
            }
            scroll.dispatchRawDelta(from + (from.coerceAtLeast(end).coerceAtMost(top) - from) * along / WHOLE - scroll.value)
        }
    }
    val touch = LocalViewConfiguration.current
    val sooner = remember(touch, density) {
        object : ViewConfiguration by touch {
            override val touchSlop = with(density) { ListSlop.toPx() }
        }
    }
    // As tall as it is on the way, which is more than its row when a card in it folds.
    Column(Modifier.fillMaxSize().wrapContentHeight(Alignment.Top, unbounded = true)) {
        CompositionLocalProvider(LocalViewConfiguration provides sooner) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .tall { shownDp.value }
                    // A card on its way out leaves under the Island's edge, not across the screen.
                    .clipToBounds()
                    .verticalScroll(scroll, enabled = IslandCards.notesDp(notes) > listDp + 0.5f),
                verticalArrangement = Arrangement.spacedBy(IslandCards.NOTE_GAP_DP.dp),
            ) {
                notes.forEachIndexed { index, note ->
                    key(note.row.id) {
                        if (index < ready) NotificationCard(note, typed, onAction) else Spacer(Modifier.height(note.heightDp.dp))
                    }
                }
            }
        }
        if (clear != null || IslandCards.notesDp(notes) > listDp + 0.5f) {
            Row(Modifier.fillMaxWidth().height(IslandCards.TOUCH_ROW_DP.dp), verticalAlignment = Alignment.CenterVertically) {
                MoreBelow(notes, listDp, scroll)
                Spacer(Modifier.weight(1f))
                if (clear != null) EndPill(clear) { onAction(clear.id) }
            }
        }
    }
}

/**
 * How many of [notes] are composed yet. Every card in the frame that opens the Island held that
 * frame up for longer than the whole movement takes, so they come one a frame: first the ones in
 * sight, before they have faded in, and the rest once the Island is open.
 */
@Composable
private fun readyCards(notes: List<NoteCard>, listDp: Float): Int {
    var ready by remember { mutableIntStateOf(if (notes.any { it.row.open }) Int.MAX_VALUE else 1) }
    LaunchedEffect(Unit) {
        val inSight = notes.size - IslandCards.notesBelow(notes, listDp) + 1
        while (ready < notes.size) {
            if (ready == inSight) delay(OPENING_MS)
            withFrameNanos { ready++ }
        }
        ready = Int.MAX_VALUE
    }
    return ready
}

/** As long as the Island takes to open. */
private const val OPENING_MS = 350L

/** As tall as [dp] says, read as it is laid out, so growing composes nothing. */
private fun Modifier.tall(dp: () -> Float): Modifier = layout { measurable, constraints ->
    val height = dp().dp.roundToPx().coerceAtLeast(0)
    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(placeable.width, height) { placeable.place(0, 0) }
}

/** "+3 more": the notifications under the last card that shows whole. On its own, so a scroll draws nothing else again. */
@Composable
private fun MoreBelow(notes: List<NoteCard>, listDp: Float, scroll: ScrollState) {
    val more = IslandCards.notesBelow(notes, with(LocalDensity.current) { scroll.value.toDp().value } + listDp)
    if (more > 0) SceneText("+$more more", SceneType.Header)
}

/**
 * One notification, or the newest of several from one app with the edges of the others under it.
 * A tap opens it in its app, a swipe sideways clears it, and the arrow at the end shows more: each
 * one of the app's, or this one expanded in its place, with all it says, its ready answers and its
 * buttons, and folded again. While an answer is typed on it, it is neither opened nor cleared.
 */
@Composable
private fun NotificationCard(note: NoteCard, typed: ReplyDraft, onAction: (String) -> Unit) {
    val row = note.row
    val act by rememberUpdatedState(onAction)
    // Plain state and not an Animatable: the finger's steps are taken as they come. Steps that
    // were launched one by one arrived after the finger had lifted and stopped the row's way
    // out, so it stayed where it was let go and nothing was cleared.
    var slide by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val clearSpeed = with(LocalDensity.current) { ClearSpeed.toPx() }
    // The row settles in a scope of its own: whatever ends the drag, it never stays where it was let go.
    val scope = rememberCoroutineScope()
    var settling by remember { mutableStateOf<Job?>(null) }
    val clearable = row.clearable && !note.composing
    val clears by rememberUpdatedState(clearable)
    val heightDp = animateFloatAsState(note.heightDp, growth(), label = "card")
    val more = when {
        note.stacked -> "Show all ${row.count}"
        row.open -> "Collapse"
        else -> "Expand"
    }
    Column(
        Modifier
            .fillMaxWidth()
            .tall { heightDp.value }
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .draggable(
                state = rememberDraggableState { by -> slide += if (clears) by else by * STUCK },
                orientation = Orientation.Horizontal,
                onDragStarted = { settling?.cancel() },
                onDragStopped = { speed ->
                    val flung = abs(speed) > clearSpeed && sign(speed) == sign(slide)
                    val goes = clears && (flung || abs(slide) > width * CLEAR_FRACTION)
                    // Asked for first, so that nothing that ends the way out can lose it.
                    if (goes) act(row.clearId)
                    settling = scope.launch {
                        if (goes) {
                            animate(slide, width * sign(slide), animationSpec = tween(140)) { value, _ -> slide = value }
                            delay(CLEAR_WAIT_MS)
                        }
                        animate(slide, 0f, animationSpec = spring(stiffness = 500f)) { value, _ -> slide = value }
                    }
                },
            )
            .graphicsLayer {
                translationX = slide
                alpha = (1f - abs(slide) / width).coerceIn(0f, 1f)
            }
            .then(if (note.stacked) Modifier.tucked() else Modifier)
            .padding(bottom = if (note.stacked) IslandCards.NOTE_STACK_DP.dp else 0.dp)
            .clip(NoteShape)
            .background(NoteFill)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = "Open",
            ) { if (!note.composing) act(row.id) }
            .semantics {
                contentDescription = spoken(note)
                customActions = listOfNotNull(
                    CustomAccessibilityAction(more) { act(row.moreId); true },
                    CustomAccessibilityAction("Clear") { act(row.clearId); true }.takeIf { clearable },
                )
            }
            // Laid out as it will be, and uncovered as the card grows.
            .wrapContentHeight(Alignment.Top, unbounded = true)
            .padding(
                start = IslandCards.NOTE_PAD_X_DP.dp,
                top = IslandCards.NOTE_PAD_Y_DP.dp,
                bottom = IslandCards.notePadBottomDp(row.open && note.buttons.isNotEmpty()).dp,
            ),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.height(note.topDp.dp), Alignment.Center) {
                Face(row.content, IslandCards.NOTE_FACE_DP.dp, 16f, logo = true, ground = NoteFill, logoAtEnd = true)
            }
            Spacer(Modifier.width(IslandCards.UNREAD_FACE_GAP_DP.dp))
            Column(Modifier.weight(1f).heightIn(min = note.topDp.dp), Arrangement.Center) {
                if (note.headed) NoteHeader(note)
                FadingText(row.content.title.trim(), NoteTitle, maxLines = note.titleLines)
                note.text?.let { FadingText(it, SceneType.Body, maxLines = note.textLines) }
            }
            More("$more, ${row.content.title.trim()}", up = row.open, Modifier.height(note.topDp.dp)) { act(row.moreId) }
        }
        val reply = row.content.reply
        if (note.chips.isNotEmpty() && reply != null) NoteRow(IslandCards.REPLY_CHIP_ROW_DP) { ReadyAnswers(note.chips, reply, typed, act) }
        if (row.open && note.buttons.isNotEmpty()) NoteRow(IslandCards.TOUCH_ROW_DP) {
            val accent = Color(row.content.accent)
            if (note.composing && reply != null) {
                ReplyField(reply, typed, accent)
            } else {
                BoxWithConstraints { PillButtonRow(note.buttons, accent, act, widthDp = maxWidth.value) }
            }
        }
    }
}

/** A row under the text of an expanded card, from edge to edge. */
@Composable
private fun NoteRow(heightDp: Float, content: @Composable () -> Unit) = Box(
    Modifier.padding(top = IslandCards.NOTE_ROW_GAP_DP.dp, end = IslandCards.NOTE_PAD_X_DP.dp).fillMaxWidth().height(heightDp.dp),
) { content() }

/** The edges of the cards under one that stands for several. */
private fun Modifier.tucked(): Modifier = drawBehind {
    val radius = CornerRadius(NoteRadius.toPx())
    val step = IslandCards.NOTE_STACK_DP.dp.toPx() / TuckedFills.size
    for (depth in TuckedFills.size downTo 1) {
        val inset = TuckedInset.toPx() * depth
        val bottom = size.height - step * (TuckedFills.size - depth)
        // Only its lower edge shows, so it needs no more height than its corners take.
        val height = radius.y * 2f
        drawRoundRect(TuckedFills[depth - 1], Offset(inset, bottom - height), Size(size.width - 2f * inset, height), radius)
    }
}

/** "WhatsApp · 2m · 3": the app, how long ago, and how many there are. */
@Composable
private fun NoteHeader(note: NoteCard) = Row(verticalAlignment = Alignment.CenterVertically) {
    note.app?.let { FadingText(it, SceneType.Header, Modifier.weight(1f, fill = false)) }
    note.note?.let {
        if (note.app != null) SceneText(DOT, SceneType.Header)
        FadingText(it, SceneType.Header, Modifier.weight(1f, fill = false))
    }
    note.postedAtMillis?.let {
        if (note.app != null || note.note != null) SceneText(DOT, SceneType.Header)
        AgoText(it, SceneType.Header)
    }
    if (note.stacked) {
        val alone = note.app == null && note.postedAtMillis == null
        SceneText(if (alone) "${note.row.count} notifications" else "$DOT${note.row.count}", SceneType.Header)
    }
}

private const val DOT = "  \u00B7  "

/** The arrow at the end of a card, which points [up] when the card is expanded. */
@Composable
private fun More(spoken: String, up: Boolean, modifier: Modifier, onClick: () -> Unit) = Box(
    modifier
        .width(IslandCards.CHIP_TOUCH_DP.dp)
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )
        .semantics { contentDescription = spoken },
    contentAlignment = Alignment.Center,
) {
    val turn by animateFloatAsState(if (up) 180f else 0f, growth(), label = "arrow")
    Canvas(Modifier.size(12.dp).graphicsLayer { rotationZ = turn }) {
        val middle = Offset(size.width / 2f, size.height * 0.68f)
        for (x in listOf(size.width * 0.1f, size.width * 0.9f)) {
            drawLine(SceneColors.InkSecondary, Offset(x, size.height * 0.32f), middle, 1.5.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** The app comes first, which the row says with a picture alone. */
private fun spoken(note: NoteCard): String = listOfNotNull(
    note.app,
    note.note,
    note.row.content.title.trim(),
    note.text,
    note.postedAtMillis?.let { IslandCards.agoLabel(System.currentTimeMillis() - it) },
).filter(String::isNotEmpty).joinToString(", ")
