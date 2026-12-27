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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandUnread
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandSizing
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

/**
 * The phone's notifications, [shown] rows of them at a time. The rest are a scroll away, and the
 * line under the list counts them.
 */
@Composable
internal fun NotificationList(content: IslandContent, shown: Int, onAction: (String) -> Unit) {
    val density = LocalDensity.current
    val rowHeight = IslandCards.unreadRowDp(density.fontScale).dp
    val gap = IslandCards.UNREAD_ROW_GAP_DP.dp
    val rows = content.unread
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
                    .height(rowHeight * shown + gap * (shown - 1))
                    // A row on its way out leaves under the card's edge, not across the screen.
                    .clipToBounds()
                    .verticalScroll(scroll, enabled = rows.size > shown),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                for (row in rows) key(row.id) { NotificationRow(row, rowHeight, onAction) }
            }
        }
        val clear = content.actions.firstOrNull()
        if (clear != null || rows.size > shown) {
            Box(Modifier.fillMaxWidth().height(IslandCards.HAIRLINE_DP.dp).background(SceneColors.Keyline))
            Row(Modifier.fillMaxWidth().height(IslandCards.TOUCH_ROW_DP.dp), verticalAlignment = Alignment.CenterVertically) {
                MoreBelow(rows, shown, scroll, with(density) { (rowHeight + gap).toPx() })
                Spacer(Modifier.weight(1f))
                if (clear != null) EndPill(clear, pending = false) { onAction(clear.id) }
            }
        }
    }
}

/** "+3 more": the notifications under the last row that shows whole. */
@Composable
private fun MoreBelow(rows: List<IslandUnread>, shown: Int, scroll: ScrollState, step: Float) {
    val passed = ((scroll.value + 1) / step).toInt()
    val more = rows.drop(shown + passed).sumOf(IslandUnread::count)
    if (more > 0) SceneText("+$more more", SceneType.Header)
}

/**
 * One notification, or the newest of several from one app. A tap opens it in its app, a swipe
 * sideways clears it, and the arrow at the end shows more: all of it, or each one of the app's.
 */
@Composable
private fun NotificationRow(row: IslandUnread, height: Dp, onAction: (String) -> Unit) {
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
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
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
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val posted = row.content.details?.postedAtMillis
        val more = if (row.count > 1) "Show all ${row.count}" else "Show it all"
        UnreadRow(
            row,
            Modifier.weight(1f).semantics {
                customActions = listOfNotNull(
                    CustomAccessibilityAction(more) { act(row.moreId); true },
                    CustomAccessibilityAction("Clear") { act(row.clearId); true }.takeIf { row.clearable },
                )
            },
            spoken = spoken(row.content, posted),
            trailing = {
                if (posted != null) {
                    Spacer(Modifier.width(IslandCards.UNREAD_FACE_GAP_DP.dp))
                    AgoText(posted, SceneType.Header.copy(color = SceneColors.InkTertiary))
                }
            },
        ) { act(row.id) }
        Row(
            Modifier
                .fillMaxHeight()
                .widthIn(min = IslandCards.CHIP_TOUCH_DP.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                ) { act(row.moreId) }
                .semantics { contentDescription = "$more, ${row.content.title.trim()}" },
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (row.count > 1) {
                SceneText("${row.count}", SceneType.Header)
                Spacer(Modifier.width(4.dp))
            }
            Canvas(Modifier.size(12.dp)) {
                val middle = Offset(size.width / 2f, size.height * 0.68f)
                for (x in listOf(size.width * 0.1f, size.width * 0.9f)) {
                    drawLine(SceneColors.InkSecondary, Offset(x, size.height * 0.32f), middle, 1.5.dp.toPx(), StrokeCap.Round)
                }
            }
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
