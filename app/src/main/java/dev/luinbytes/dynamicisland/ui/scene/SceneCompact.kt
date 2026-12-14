package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.RectPx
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

/** Icon on one side of the camera, live detail on the other. */
@Composable
internal fun CompactContent(stage: Stage, origin: Offset) {
    val content = stage.content
    val accent = Color(content.accent)
    Box(Modifier.fillMaxSize()) {
        FitBox(Modifier.placeAt(stage.layout.leading, origin), Alignment.CenterStart) {
            Box {
                CompactIcon(content, accent, IslandSizing.ICON_DP.dp)
                // No bubble fits beside the pill on this display, so the pill says how many
                // other activities are running.
                if (stage.uncounted > 0) CountBadge(stage.uncounted, Modifier.align(Alignment.BottomEnd), small = true)
            }
        }
        if (content.accessory != IslandAccessory.None) {
            FitBox(Modifier.placeAt(stage.layout.trailing, origin), Alignment.CenterEnd) {
                AccessoryView(content.accessory, accent)
            }
        }
    }
}

/** A short banner: what happened, and one detail on the right. */
@Composable
internal fun AlertContent(stage: Stage, origin: Offset) {
    val content = stage.content
    val accent = Color(content.accent)
    Row(
        modifier = Modifier.placeAt(stage.layout.body, origin).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(content.icon, accent, 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            FadingText(content.title, SceneType.TitleSmall)
            content.subtitle?.takeIf { it.isNotBlank() }?.let { FadingText(it, SceneType.Body) }
        }
        if (content.accessory != IslandAccessory.None) {
            Spacer(Modifier.width(10.dp))
            AccessoryView(content.accessory, accent, style = SceneType.TitleSmall)
        }
    }
}

private class BubbleData(val rect: RectPx, val sourceId: String, val content: IslandContent, val label: String, val badge: Int)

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
                        .semantics { contentDescription = currentData.label }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val progress = shown.content.progress
        if (progress != null && progress != IslandProgress.Indeterminate) {
            ProgressRing(progress, accent, sizeDp - 5.dp, stroke = 2.dp, track = SceneColors.Fill)
        }
        CompactIcon(shown.content, accent, sizeDp * 0.5f)
        if (shown.badge > 0) {
            CountBadge(shown.badge, Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 2.dp))
        }
    }
}

/** "+N": how many more activities are running than are drawn. */
@Composable
private fun CountBadge(count: Int, modifier: Modifier = Modifier, small: Boolean = false) {
    val height = if (small) 12.dp else 15.dp
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = height)
            .height(height)
            .background(Color(0xFF3A3A3C), CircleShape)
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
