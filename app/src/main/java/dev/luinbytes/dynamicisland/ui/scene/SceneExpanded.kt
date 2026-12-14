package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.geometry.CardPlan
import dev.luinbytes.dynamicisland.geometry.CardRow
import dev.luinbytes.dynamicisland.geometry.CardRowKind
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandSizing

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
) {
    val plan = stage.plan ?: return
    val content = stage.content
    val accent = Color(content.accent)
    val layout = stage.layout
    Box(Modifier.fillMaxSize()) {
        if (!layout.leading.isEmpty) {
            Box(Modifier.placeAt(layout.leading, origin)) {
                HeaderLabel(plan, accent, essential = content.appLabel.isNullOrBlank())
            }
        }
        if (plan.value != IslandAccessory.None && !layout.trailing.isEmpty) {
            FitBox(Modifier.placeAt(layout.trailing, origin), Alignment.CenterEnd) {
                AccessoryView(plan.value, accent)
            }
        }
        Column(Modifier.placeAt(layout.body, origin)) {
            val bodyWidthDp = layout.body.width / layout.density
            for (row in plan.rows) {
                if (row.gapBeforeDp > 0f) Spacer(Modifier.height(row.gapBeforeDp.dp))
                Box(Modifier.fillMaxWidth().height(row.heightDp.dp), contentAlignment = Alignment.CenterStart) {
                    CardRowContent(row, plan, content, accent, bodyWidthDp, onAction, onSeek)
                }
            }
        }
    }
}

/** Less room than this and a name is cut to a stub that says nothing, so the icon stands alone. */
private val MinLabelRoom = 64.dp
private val MinNoteRoom = 48.dp
private val HeaderIconGap = 6.dp

/**
 * The small icon and the name beside it, with the note after the name when there is room. The
 * note gives way first. A name that does not fit beside a wide camera is left out rather than
 * cut to two letters, unless it is [essential]: the only place the card says what it is.
 */
@Composable
private fun HeaderLabel(plan: CardPlan, accent: Color, essential: Boolean) {
    val quiet = SceneType.Header.copy(color = SceneColors.InkTertiary)
    Layout(
        content = {
            IslandIconView(plan.icon, accent, IslandSizing.HEADER_ICON_DP.dp)
            FadingText(plan.label, SceneType.Header)
            SceneText("  \u00B7  ", quiet)
            SceneText(plan.note.orEmpty(), quiet)
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val loose = Constraints()
        val icon = measurables[0].measure(loose)
        val room = constraints.maxWidth - icon.width - HeaderIconGap.roundToPx()
        val wanted = if (plan.label.isBlank()) 0 else measurables[1].maxIntrinsicWidth(constraints.maxHeight)
        val label = when {
            wanted == 0 || room <= 0 -> null
            wanted <= room || essential || room >= MinLabelRoom.roundToPx() ->
                measurables[1].measure(Constraints(maxWidth = room))
            else -> null
        }
        val separator = if (label != null && plan.note != null) measurables[2].measure(loose) else null
        val noteRoom = room - (label?.width ?: 0) - (separator?.width ?: 0)
        val note = if (separator != null && noteRoom >= MinNoteRoom.roundToPx()) {
            measurables[3].measure(Constraints(maxWidth = noteRoom))
        } else {
            null
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            fun centred(placeable: Placeable) = (constraints.maxHeight - placeable.height) / 2
            icon.place(0, centred(icon))
            var x = icon.width + HeaderIconGap.roundToPx()
            label?.let {
                it.place(x, centred(it))
                x += it.width
            }
            if (note != null && separator != null) {
                separator.place(x, centred(separator))
                note.place(x + separator.width, centred(note))
            }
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
    onAction: (String) -> Unit,
    onSeek: (Long) -> Unit,
) {
    when (row.kind) {
        CardRowKind.MEDIA -> MediaRow(plan, content, accent)
        CardRowKind.SEEK -> (content.progress as? IslandProgress.Playback)?.let { SeekRow(it, onSeek) }
        CardRowKind.TRANSPORT -> TransportRow(content.actions, bodyWidthDp, onAction)
        CardRowKind.TIMER -> TimerRow(content, accent, onAction)
        CardRowKind.CALL -> CallRow(plan, content, accent, onAction)
        CardRowKind.TEXT -> TextRow(plan, accent)
        CardRowKind.PROGRESS -> ProgressRow(content, accent, row.heightDp)
        CardRowKind.ACTIONS -> PillButtonRow(content.actions, accent, onAction)
    }
}

@Composable
private fun TitleLines(plan: CardPlan, modifier: Modifier = Modifier) {
    // Unbounded: the row is exactly as tall as these lines, and a pixel lost to rounding must
    // not cost the text its second line.
    Column(modifier.wrapContentHeight(unbounded = true)) {
        plan.title?.let { FadingText(it, SceneType.Title) }
        plan.text?.let { FadingText(it, SceneType.Body, maxLines = plan.textLines.coerceAtLeast(1)) }
    }
}

@Composable
private fun MediaRow(plan: CardPlan, content: IslandContent, accent: Color) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        if (content.artwork != null) {
            val shape = RoundedCornerShape(10.dp)
            if (LocalReduceMotion.current) {
                BitmapImage(content.artwork, IslandCards.ARTWORK_DP.dp, shape, accent)
            } else {
                Crossfade(content.artwork, animationSpec = tween(260), label = "artwork") { art ->
                    BitmapImage(art, IslandCards.ARTWORK_DP.dp, shape, accent)
                }
            }
            Spacer(Modifier.width(IslandCards.AVATAR_GAP_DP.dp))
        }
        TitleLines(plan, Modifier.weight(1f))
    }
}

@Composable
private fun TransportRow(all: List<IslandAction>, bodyWidthDp: Float, onAction: (String) -> Unit) {
    val actions = all.take(5)
    val spacing = if (actions.size > 1) {
        ((bodyWidthDp - actions.size * TouchTarget.value) / (actions.size - 1)).coerceIn(0f, 24f)
    } else {
        0f
    }
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(spacing.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { action -> TransportButton(action, { onAction(action.id) }) }
    }
}

@Composable
private fun ActionCluster(actions: List<IslandAction>, accent: Color, onAction: (String) -> Unit) {
    // The 48 dp targets touch, which leaves 8 dp between the 40 dp circles.
    Row(verticalAlignment = Alignment.CenterVertically) {
        actions.take(3).forEach { action -> RoundActionButton(action, accent, { onAction(action.id) }) }
    }
}

/** Round controls at the leading edge, the large clock at the trailing edge. */
@Composable
private fun TimerRow(content: IslandContent, accent: Color, onAction: (String) -> Unit) {
    val style = SceneType.Hero.copy(color = accent)
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        // The circles line up with the header icon, not the edge of their touch targets.
        Box(Modifier.offset(x = -TouchSlack)) {
            ActionCluster(content.actions, accent, onAction)
        }
        Spacer(Modifier.width(8.dp))
        FitBox(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterEnd) {
            val accessory = content.accessory
            val progress = content.progress
            when {
                accessory is IslandAccessory.Countdown -> CountdownText(accessory.endElapsedRealtime, style)
                accessory is IslandAccessory.Stopwatch -> StopwatchText(accessory.startElapsedRealtime, style)
                // A paused clock is dimmed so it reads as stopped at a glance.
                accessory is IslandAccessory.Frozen -> SceneText(accessory.text, style.copy(color = accent.copy(alpha = 0.6f)))
                accessory is IslandAccessory.Label -> SceneText(accessory.text, style)
                progress is IslandProgress.Timed -> CountdownText(progress.endElapsedRealtime, style)
                else -> content.subtitle?.let { SceneText(it, SceneType.Title.copy(color = accent)) }
            }
        }
    }
}

/** The caller, with hang up and answer at the trailing edge. */
@Composable
private fun CallRow(plan: CardPlan, content: IslandContent, accent: Color, onAction: (String) -> Unit) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        plan.avatar?.let {
            BitmapImage(it.bitmap, IslandCards.AVATAR_DP.dp, CircleShape, accent)
            Spacer(Modifier.width(IslandCards.AVATAR_GAP_DP.dp))
        }
        TitleLines(plan, Modifier.weight(1f))
        if (content.actions.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.offset(x = TouchSlack)) {
                ActionCluster(content.actions, accent, onAction)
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
