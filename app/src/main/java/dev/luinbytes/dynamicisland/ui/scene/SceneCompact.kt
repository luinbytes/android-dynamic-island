package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandLifecycle
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The icon that stands for an activity when there is only room for one small thing. */
@Composable
internal fun CompactIcon(content: IslandContent, accent: Color, size: androidx.compose.ui.unit.Dp) {
    val artwork = content.artwork
    if (artwork != null) {
        BitmapImage(artwork, size, RoundedCornerShape(size * 0.28f), accent)
    } else {
        IslandIconView(content.icon, accent, size)
    }
}

/**
 * Where content sits in a region beside the camera: against the camera, so the black between
 * them is always the same, and any spare width ends up at the round end of the pill. Without a
 * camera beside it, content keeps to the outer ends.
 */
private fun hug(region: RectPx, layout: IslandLayout, leading: Boolean): Alignment {
    val sensor = layout.sensor
    val beside = sensor != null && region.top < sensor.bottom && region.bottom > sensor.top
    return when {
        !beside -> if (leading) Alignment.CenterStart else Alignment.CenterEnd
        region.centerX < sensor!!.centerX -> Alignment.CenterEnd
        else -> Alignment.CenterStart
    }
}

/** Icon on one side of the camera, live detail on the other. */
@Composable
internal fun CompactContent(stage: Stage, origin: Offset) {
    val content = stage.content
    val layout = stage.layout
    val accent = Color(content.accent)
    // An activity that stopped updating is dimmed. Nothing is written about it: it may just be slow.
    Box(if (stage.stale) Modifier.fillMaxSize().alpha(STALE_ALPHA) else Modifier.fillMaxSize()) {
        FitBox(Modifier.placeAt(layout.leading, origin), hug(layout.leading, layout, leading = true)) {
            Box {
                CompactIcon(content, accent, IslandSizing.ICON_DP.dp)
                // No bubble fits beside the pill on this display, so the pill says how many
                // other activities are running.
                if (stage.uncounted > 0) CountBadge(stage.uncounted, Modifier.align(Alignment.BottomEnd), small = true)
            }
        }
        if (content.accessory != IslandAccessory.None && !layout.trailing.isEmpty) {
            FitBox(Modifier.placeAt(layout.trailing, origin), hug(layout.trailing, layout, leading = false)) {
                AccessoryView(content.accessory, accent)
            }
        }
    }
}

/**
 * A pop up or card with one thing to say: the pill widens at row height, with what happened on
 * one side of the camera and the detail on the other. Nothing drops below the camera.
 */
@Composable
internal fun WingContent(stage: Stage, origin: Offset, onAction: (String) -> Unit = {}) {
    val plan = stage.plan ?: return
    val layout = stage.layout
    val accent = Color(stage.content.accent)
    Box(Modifier.fillMaxSize()) {
        // Not a FitBox: a name that is too long is cut short, never shrunk.
        Box(Modifier.placeAt(layout.leading, origin), contentAlignment = hug(layout.leading, layout, leading = true)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IslandIconView(plan.icon, accent, IslandSizing.ICON_DP.dp)
                if (plan.label.isNotBlank()) {
                    Spacer(Modifier.width(IslandSizing.WING_ICON_GAP_DP.dp))
                    FadingText(plan.label, SceneType.Compact, Modifier.weight(1f, fill = false), words = true)
                }
            }
        }
        val chip = plan.chip
        if (chip != null && !layout.trailing.isEmpty) {
            // The button takes the whole height of its row for the finger, not just the content
            // band, and a little more where the row is shorter than a finger needs.
            val row = IslandCards.chipRowPx(layout)
            val touch = max(row, IslandCards.CHIP_TOUCH_DP * layout.density)
            val slot = layout.trailing.let { RectPx(it.left, it.centerY - touch / 2f, it.right, it.centerY + touch / 2f) }
            FitBox(Modifier.placeAt(slot, origin), hug(layout.trailing, layout, leading = false)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (plan.value != IslandAccessory.None) {
                        AccessoryView(plan.value, accent)
                        Spacer(Modifier.width(IslandCards.CHIP_GAP_DP.dp))
                    }
                    WingChip(chip, (row / layout.density).dp, (touch / layout.density).dp, pending = chip.id in stage.pending) { onAction(chip.id) }
                }
            }
        } else if (plan.value != IslandAccessory.None && !layout.trailing.isEmpty) {
            FitBox(Modifier.placeAt(layout.trailing, origin), hug(layout.trailing, layout, leading = false)) {
                AccessoryView(plan.value, accent)
            }
        }
    }
}

private class BubbleData(val rect: RectPx, val sourceId: String, val content: IslandContent, val label: String, val badge: Int, val stale: Boolean = false)

/** The other visible activities, as detached circles beside the body. */
@Composable
internal fun BubbleLayer(
    snapshot: IslandSnapshot,
    target: IslandLayout,
    origin: Offset,
    showing: Boolean,
    locked: Boolean,
    onBubbleTap: (String) -> Unit,
) {
    val ids = snapshot.bubbleIds
    // Slots, not IDs, are the stable thing here: an activity moving to another slot slides there.
    repeat(2) { slot ->
        val rect = if (showing) target.bubbles.getOrNull(slot) else null
        val source = ids.getOrNull(slot)?.let(snapshot.sourcesById::get)
        val placed = minOf(ids.size, target.bubbles.size)
        val isLast = slot == placed - 1
        val data = if (rect != null && source != null && !rect.isEmpty) {
            val content = source.content.forDisplay(locked)
            BubbleData(
                rect = rect,
                sourceId = source.id,
                content = content,
                label = content.title,
                badge = if (isLast) undrawnActivities(snapshot, placed) else 0,
                stale = source.lifecycle == IslandLifecycle.STALE,
            )
        } else {
            null
        }
        Bubble(data, origin, target.pill.centerX, onBubbleTap)
    }
}

@Composable
private fun Bubble(data: BubbleData?, origin: Offset, pillCenterX: Float, onTap: (String) -> Unit) {
    // Keep the last thing shown so the circle can still be drawn while it shrinks away.
    val held = remember { arrayOfNulls<BubbleData>(1) }
    if (data != null) held[0] = data
    val shown = data ?: held[0]
    val reduceMotion = LocalReduceMotion.current
    val scale = remember { Animatable(0f) }
    val position = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    LaunchedEffect(data != null) {
        scale.animateTo(
            targetValue = if (data != null) 1f else 0f,
            animationSpec = if (reduceMotion) tween(160) else spring(dampingRatio = 0.82f, stiffness = 420f),
        )
    }
    val topLeft = data?.rect?.let { Offset(it.left, it.top) }
    LaunchedEffect(topLeft) {
        if (topLeft == null) return@LaunchedEffect
        if (scale.value <= 0.01f) {
            position.snapTo(topLeft)
        } else {
            position.animateTo(topLeft, if (reduceMotion) tween(160) else spring(dampingRatio = 0.86f, stiffness = 520f))
        }
    }
    val gone by remember { derivedStateOf { scale.value <= 0.001f } }
    if (shown == null || (data == null && gone)) return

    val currentData by rememberUpdatedState(shown)
    val currentOnTap by rememberUpdatedState(onTap)
    val accent = Color(shown.content.accent)
    val sizeDp = with(LocalDensity.current) { shown.rect.width.toDp() }
    val keyline = with(LocalDensity.current) { 1.dp.toPx() }
    Box(
        modifier = Modifier
            .layout { measurable, constraints ->
                val side = shown.rect.width.roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(Constraints.fixed(side, side))
                val width = if (constraints.hasBoundedWidth) constraints.maxWidth else side
                val height = if (constraints.hasBoundedHeight) constraints.maxHeight else side
                layout(width, height) {
                    placeable.place(
                        (position.value.x - origin.x).roundToInt(),
                        (position.value.y - origin.y).roundToInt(),
                    )
                }
            }
            .graphicsLayer {
                val s = scale.value.coerceAtLeast(0f)
                scaleX = s
                scaleY = s
                alpha = s.coerceIn(0f, 1f)
                // Grow out of the side of the body the bubble sits next to.
                val towardsPill = if (shown.rect.centerX >= pillCenterX) 0f else 1f
                transformOrigin = TransformOrigin(towardsPill, 0.5f)
            }
            .drawBehind {
                drawCircle(Color.Black)
                drawCircle(SceneColors.Keyline, radius = size.minDimension / 2f - keyline / 2f, style = Stroke(keyline))
            }
            .then(
                if (data != null) {
                    Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClickLabel = "Show",
                        ) { currentOnTap(currentData.sourceId) }
                        .semantics {
                            contentDescription = currentData.label
                            if (currentData.stale) stateDescription = STALE_DESCRIPTION
                        }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // A ring only where there is an amount to show. Music gets the glyph and the hairline.
        val progress = shown.content.progress
        val badge = bubbleBadge(shown.badge, sizeDp.value)
        if (bubbleHasRing(progress, badge, shown.stale)) {
            progress!!
            val track = SceneColors.Ink.copy(alpha = 0.12f)
            if (badge == BubbleBadge.CORNER) {
                // The ring opens where the badge sits, so the badge never hides how far it has got.
                ProgressRing(progress, accent, sizeDp - 6.dp, stroke = 2.dp, track = track, startAngle = BadgeGapEnd, sweep = 360f - BadgeGap)
            } else {
                ProgressRing(progress, accent, sizeDp - 6.dp, stroke = 2.dp, track = track)
            }
        }
        if (badge == BubbleBadge.CONTENT) {
            // Too small for a glyph and a badge: the count is what the bubble has to say.
            SceneText("+${shown.badge.coerceAtMost(99)}", SceneType.style(12.sp, FontWeight.Medium, lineHeight = 16.sp))
        } else {
            Box(if (shown.stale) Modifier.alpha(STALE_ALPHA) else Modifier) {
                CompactIcon(shown.content, accent, if (shown.content.artwork != null) sizeDp * 0.5f else 16.dp)
            }
            // Inside the circle's own box, so it never hangs below the row or into the pill.
            if (badge == BubbleBadge.CORNER) CountBadge(shown.badge, Modifier.align(Alignment.BottomEnd))
        }
    }
}

/** How a bubble says that more activities are running than are drawn. */
internal enum class BubbleBadge {
    /** Nothing more is running. */
    NONE,

    /** A small "+N" over the bottom corner of the bubble, beside its glyph. */
    CORNER,

    /** The "+N" is all the bubble shows: it is too small to carry a glyph as well. */
    CONTENT,
}

/** A bubble narrower than this has no room for its glyph and a badge that does not cover it. */
internal const val BUBBLE_BADGE_MIN_DP = 34f

internal fun bubbleBadge(count: Int, sizeDp: Float): BubbleBadge = when {
    count <= 0 -> BubbleBadge.NONE
    sizeDp < BUBBLE_BADGE_MIN_DP -> BubbleBadge.CONTENT
    else -> BubbleBadge.CORNER
}

/**
 * Whether a bubble draws a progress ring. One that shows a count never does: a ring around a
 * number reads as the progress of the number. Neither does an activity that stopped updating:
 * a ring would state an amount nobody vouches for any more.
 */
internal fun bubbleHasRing(progress: IslandProgress?, badge: BubbleBadge, stale: Boolean = false): Boolean =
    !stale && badge != BubbleBadge.CONTENT && (progress is IslandProgress.Fraction || progress is IslandProgress.Timed)

/** The part of a bubble's ring that is left open for the badge in its bottom corner, in degrees. */
private const val BadgeGap = 104f

/** Where that opening ends and the ring starts, clockwise from three o'clock: just past six. */
private const val BadgeGapEnd = 45f + BadgeGap / 2f

/** "+N": how many more activities are running than are drawn. */
@Composable
private fun CountBadge(count: Int, modifier: Modifier = Modifier, small: Boolean = false) {
    val height = if (small) 12.dp else 13.dp
    // A black edge of its own keeps it apart from the ring it sits on.
    val edge = if (small) 0.dp else 1.5.dp
    Box(
        modifier = modifier
            .background(Color.Black, CircleShape)
            .padding(edge)
            .defaultMinSize(minWidth = height)
            .height(height)
            .background(LocalSceneTones.current.containerPressed, CircleShape)
            .padding(horizontal = if (small) 2.dp else 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        SceneText(
            "+${count.coerceAtMost(99)}",
            if (small) {
                SceneType.style(8.sp, FontWeight.Bold, lineHeight = 10.sp)
            } else {
                SceneType.style(9.sp, FontWeight.Bold, lineHeight = 11.sp)
            },
        )
    }
}
