package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.core.animate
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
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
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

/**
 * The phone's notifications as cards, the first [shown] of them at a time. The rest are a scroll
 * away, and the line under the list counts them.
 */
@Composable
internal fun NotificationList(notes: List<NoteCard>, shown: Int, clear: IslandAction?, onAction: (String) -> Unit) {
    val density = LocalDensity.current
    val listDp = IslandCards.notesDp(notes.take(shown))
    val scroll = rememberScrollState()
    val touch = LocalViewConfiguration.current
    val sooner = remember(touch, density) {
        object : ViewConfiguration by touch {
            override val touchSlop = with(density) { ListSlop.toPx() }
        }
    }
    Column(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalViewConfiguration provides sooner) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(listDp.dp)
                    // A card on its way out leaves under the Island's edge, not across the screen.
                    .clipToBounds()
                    .verticalScroll(scroll, enabled = notes.size > shown),
                verticalArrangement = Arrangement.spacedBy(IslandCards.NOTE_GAP_DP.dp),
            ) {
                for (note in notes) key(note.row.id) { NotificationCard(note, onAction) }
            }
        }
        if (clear != null || notes.size > shown) {
            Row(Modifier.fillMaxWidth().height(IslandCards.TOUCH_ROW_DP.dp), verticalAlignment = Alignment.CenterVertically) {
                MoreBelow(notes, listDp, scroll)
                Spacer(Modifier.weight(1f))
                if (clear != null) EndPill(clear, pending = false) { onAction(clear.id) }
            }
        }
    }
}

/** "+3 more": the notifications under the last card that shows whole. On its own, so a scroll draws nothing else again. */
@Composable
private fun MoreBelow(notes: List<NoteCard>, listDp: Float, scroll: ScrollState) {
    val more = IslandCards.notesBelow(notes, with(LocalDensity.current) { scroll.value.toDp().value } + listDp)
    if (more > 0) SceneText("+$more more", SceneType.Header)
}

/**
 * One notification, or the newest of several from one app with the edges of the others under it.
 * A tap opens it in its app, a swipe sideways clears it, and the arrow at the end shows more: all
 * of it, or each one of the app's. What it can be answered with is under its text.
 */
@Composable
private fun NotificationCard(note: NoteCard, onAction: (String) -> Unit) {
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
    val more = if (note.stacked) "Show all ${row.count}" else "Show it all"
    Column(
        Modifier
            .fillMaxWidth()
            .height(note.heightDp.dp)
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .draggable(
                state = rememberDraggableState { by -> slide += if (row.clearable) by else by * STUCK },
                orientation = Orientation.Horizontal,
                onDragStarted = { settling?.cancel() },
                onDragStopped = { speed ->
                    val flung = abs(speed) > clearSpeed && sign(speed) == sign(slide)
                    val clears = row.clearable && (flung || abs(slide) > width * CLEAR_FRACTION)
                    // Asked for first, so that nothing that ends the way out can lose it.
                    if (clears) act(row.clearId)
                    settling = scope.launch {
                        if (clears) {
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
            ) { act(row.id) }
            .semantics {
                contentDescription = spoken(row.content, note.postedAtMillis)
                customActions = listOfNotNull(
                    CustomAccessibilityAction(more) { act(row.moreId); true },
                    CustomAccessibilityAction("Clear") { act(row.clearId); true }.takeIf { row.clearable },
                )
            }
            .padding(
                start = IslandCards.NOTE_PAD_X_DP.dp,
                top = IslandCards.NOTE_PAD_Y_DP.dp,
                bottom = IslandCards.notePadBottomDp(note.buttons.isNotEmpty()).dp,
            ),
    ) {
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Face(row.content, IslandCards.NOTE_FACE_DP.dp, 16f, logo = true, ground = NoteFill)
            Spacer(Modifier.width(IslandCards.UNREAD_FACE_GAP_DP.dp))
            Column(Modifier.weight(1f)) {
                if (note.headed) NoteHeader(note)
                FadingText(row.content.title.trim(), NoteTitle, maxLines = note.titleLines, words = true)
                row.content.subtitle?.trim()?.takeIf(String::isNotEmpty)?.let { FadingText(it, SceneType.Body, words = true) }
            }
            More("$more, ${row.content.title.trim()}") { act(row.moreId) }
        }
        if (note.buttons.isNotEmpty()) {
            Spacer(Modifier.height(IslandCards.NOTE_BUTTONS_GAP_DP.dp))
            Row(
                Modifier
                    .padding(start = (IslandCards.NOTE_TEXT_START_DP - IslandCards.NOTE_PAD_X_DP).dp)
                    .height(IslandCards.REPLY_CHIP_ROW_DP.dp),
                horizontalArrangement = Arrangement.spacedBy(IslandCards.REPLY_CHIP_GAP_DP.dp),
            ) {
                for (button in note.buttons) key(button.id) { AnswerChip(button) { act(button.id) } }
            }
        }
    }
}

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
    note.app?.let { FadingText(it, SceneType.Header, Modifier.weight(1f, fill = false), words = true) }
    note.postedAtMillis?.let {
        if (note.app != null) SceneText(DOT, SceneType.Header)
        AgoText(it, SceneType.Header)
    }
    if (note.stacked) {
        val alone = note.app == null && note.postedAtMillis == null
        SceneText(if (alone) "${note.row.count} notifications" else "$DOT${note.row.count}", SceneType.Header)
    }
}

private const val DOT = "  \u00B7  "

/** The arrow at the end of a card. */
@Composable
private fun More(spoken: String, onClick: () -> Unit) = Box(
    Modifier
        .fillMaxHeight()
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
    Canvas(Modifier.size(12.dp)) {
        val middle = Offset(size.width / 2f, size.height * 0.68f)
        for (x in listOf(size.width * 0.1f, size.width * 0.9f)) {
            drawLine(SceneColors.InkSecondary, Offset(x, size.height * 0.32f), middle, 1.5.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** The app's Reply button, or a ready answer, which a tap sends. It looks like the ones under a message that was pulled open. */
@Composable
private fun AnswerChip(button: IslandAction, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val (fill, ink) = buttonColors(button.role, Color.Unspecified, pressed)
    val spoken = if (button.glyph == IslandGlyph.REPLY) button else button.copy(label = "$REPLY_CHIP_SPOKEN ${button.label}")
    Box(Modifier.fillMaxHeight().sceneButton(spoken, interaction, onClick), Alignment.Center) {
        Box(
            Modifier
                .height(IslandCards.REPLY_CHIP_DP.dp)
                .background(fill, CircleShape)
                .padding(horizontal = IslandCards.REPLY_CHIP_PAD_DP.dp),
            Alignment.Center,
        ) {
            SceneText(button.label, SceneType.Compact.copy(color = ink))
        }
    }
}

/** The app comes first, which the row says with a picture alone. */
private fun spoken(content: IslandContent, posted: Long?): String = listOfNotNull(
    content.appLabel?.trim()?.takeUnless { it.equals(content.title.trim(), ignoreCase = true) },
    content.title.trim(),
    content.subtitle?.trim(),
    posted?.let { IslandCards.agoLabel(System.currentTimeMillis() - it) },
).filter(String::isNotEmpty).joinToString(", ")
