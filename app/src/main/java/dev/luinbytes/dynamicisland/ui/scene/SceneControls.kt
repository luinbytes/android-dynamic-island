package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandProgress
import kotlinx.coroutines.delay

internal val TouchTarget = 48.dp
private const val DISABLED_ALPHA = 0.4f

/**
 * Makes an element a labelled button with its own touch handling. A disabled button still
 * swallows touches, so pressing it can never fall through and open or expand the Island.
 */
@Composable
private fun Modifier.sceneButton(
    action: IslandAction,
    interaction: MutableInteractionSource,
    onClick: () -> Unit,
): Modifier = if (action.enabled) {
    clickable(
        interactionSource = interaction,
        indication = null,
        role = Role.Button,
        onClick = onClick,
    ).semantics { contentDescription = action.label }
} else {
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown().consume()
            waitForUpOrCancellation()?.consume()
        }
    }.semantics {
        contentDescription = action.label
        role = Role.Button
        disabled()
    }
}

@Composable
private fun pressScale(interaction: MutableInteractionSource, pressed: Float = 0.9f): Float {
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressed else 1f,
        animationSpec = if (LocalReduceMotion.current) tween(120) else spring(dampingRatio = 0.6f, stiffness = 700f),
        label = "press",
    )
    return scale
}

/** The glyph to fall back on when an action did not bring one. */
private fun IslandAction.glyphOrDefault(): IslandGlyph = glyph ?: when (role) {
    IslandActionRole.DESTRUCTIVE -> IslandGlyph.CLOSE
    IslandActionRole.POSITIVE -> IslandGlyph.CHECK
    else -> IslandGlyph.OPEN
}

/** A bare glyph in a 48 dp target, for media transport. The primary control is larger. */
@Composable
internal fun TransportButton(action: IslandAction, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.84f)
    val pressed by interaction.collectIsPressedAsState()
    val primary = action.role == IslandActionRole.PRIMARY
    Box(
        modifier = modifier
            .size(TouchTarget)
            .sceneButton(action, interaction, onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (action.enabled) 1f else DISABLED_ALPHA
            }
            .background(if (pressed) SceneColors.Fill else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        GlyphImage(action.glyphOrDefault(), SceneColors.Ink, if (primary) 36.dp else 28.dp)
    }
}

/** A round 48 dp button: solid for answer and hang up, tinted for the main control. */
@Composable
internal fun RoundActionButton(
    action: IslandAction,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction)
    val (fill, ink) = when (action.role) {
        IslandActionRole.DESTRUCTIVE -> SceneColors.Destructive to SceneColors.Ink
        IslandActionRole.POSITIVE -> SceneColors.Positive to SceneColors.Ink
        IslandActionRole.PRIMARY -> accent.copy(alpha = 0.25f) to accent
        IslandActionRole.NORMAL -> SceneColors.Fill to SceneColors.Ink
    }
    Box(
        modifier = modifier
            .size(TouchTarget)
            .sceneButton(action, interaction, onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (action.enabled) 1f else DISABLED_ALPHA
            }
            .background(fill, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        GlyphImage(action.glyphOrDefault(), ink, 24.dp)
    }
}

/** A row of equal-width text buttons: 36 dp tall to the eye, 48 dp tall to the finger. */
@Composable
internal fun PillButtonRow(
    actions: List<IslandAction>,
    accent: Color,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().height(TouchTarget),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.take(3).forEach { action -> PillButton(action, accent, { onAction(action.id) }) }
    }
}

@Composable
private fun RowScope.PillButton(action: IslandAction, accent: Color, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.96f)
    val pressed by interaction.collectIsPressedAsState()
    val ink = when (action.role) {
        IslandActionRole.PRIMARY -> accent
        IslandActionRole.POSITIVE -> SceneColors.Positive
        IslandActionRole.DESTRUCTIVE -> SceneColors.Destructive
        IslandActionRole.NORMAL -> SceneColors.Ink
    }
    val fill = when {
        action.role == IslandActionRole.NORMAL -> if (pressed) SceneColors.FillPressed else SceneColors.Fill
        else -> ink.copy(alpha = if (pressed) 0.32f else 0.22f)
    }
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .sceneButton(action, interaction, onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (action.enabled) 1f else DISABLED_ALPHA
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .requiredHeight(36.dp)
                .background(fill, CircleShape)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            action.glyph?.let { GlyphImage(it, ink, 16.dp) }
            SceneText(action.label, SceneType.Button.copy(color = ink), Modifier.weight(1f, fill = false))
        }
    }
}

/** A rounded progress bar. An unknown amount shows a highlight sweeping along the track. */
@Composable
internal fun LinearProgress(progress: IslandProgress, accent: Color, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val live by rememberLiveFraction(progress)
    val fraction = live
    val reduceMotion = LocalReduceMotion.current
    val shown = remember { Animatable(fraction ?: 0f) }
    LaunchedEffect(fraction, reduceMotion) {
        if (fraction != null) shown.animateTo(fraction, if (reduceMotion) tween(160) else spring(stiffness = 200f))
    }
    val sweep = remember { mutableFloatStateOf(0f) }
    if (fraction == null) {
        LaunchedEffect(reduceMotion) {
            // Calm motion slows the sweep right down but keeps it, so the bar never looks stuck.
            val period = if (reduceMotion) 3200L else 1400L
            val start = withFrameNanos { it }
            while (true) withFrameNanos { sweep.floatValue = ((it - start) / 1_000_000L % period) / period.toFloat() }
        }
    }
    Canvas(modifier.fillMaxWidth().height(height)) {
        val radius = CornerRadius(size.height / 2f)
        drawRoundRect(SceneColors.Fill, cornerRadius = radius)
        if (fraction == null) {
            val segment = size.width * 0.34f
            val left = -segment + (size.width + segment) * sweep.floatValue
            val start = left.coerceAtLeast(0f)
            val end = (left + segment).coerceAtMost(size.width)
            if (end - start > size.height) {
                drawRoundRect(accent, Offset(start, 0f), Size(end - start, size.height), radius)
            }
        } else {
            val width = (size.width * shown.value.coerceIn(0f, 1f)).coerceAtLeast(if (shown.value > 0.004f) size.height else 0f)
            if (width > 0f) drawRoundRect(accent, size = Size(width, size.height), cornerRadius = radius)
        }
    }
}

/**
 * Elapsed time, a slim bar and the time left, on one line. When the player allows it the bar can
 * be dragged or tapped; the new position is reported once, when the finger lifts.
 */
@Composable
internal fun SeekRow(playback: IslandProgress.Playback, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val live by rememberPlaybackPosition(playback)
    val duration = playback.durationMs.coerceAtLeast(0L)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    // After a seek the player takes a moment to report the new position. Hold the chosen spot
    // until it does, so the thumb does not snap back and forth.
    var pendingMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(playback) { pendingMs = null }
    LaunchedEffect(pendingMs) {
        if (pendingMs != null) {
            delay(1500L)
            pendingMs = null
        }
    }
    val positionMs = dragFraction?.let { (it * duration).toLong() } ?: pendingMs ?: live
    val fraction = if (duration > 0L) (positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val elapsed = formatClock(positionMs / 1000L)
    val total = formatClock(duration / 1000L)
    val seekable = playback.seekable && duration > 0L
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentDuration by rememberUpdatedState(duration)
    val grow by animateFloatAsState(
        targetValue = if (dragFraction != null) 1f else 0f,
        animationSpec = if (LocalReduceMotion.current) tween(120) else spring(dampingRatio = 0.7f, stiffness = 600f),
        label = "thumb",
    )

    fun commit(target: Float) {
        val ms = (target.coerceIn(0f, 1f) * currentDuration).toLong()
        pendingMs = ms
        currentOnSeek(ms)
    }

    Row(modifier = modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        SceneText(elapsed, SceneType.Caption, Modifier.widthIn(min = 30.dp))
        val bar = Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(horizontal = 8.dp)
            .semantics {
                contentDescription = "Playback position"
                stateDescription = "$elapsed of $total"
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                if (seekable) {
                    setProgress { value ->
                        commit(value)
                        true
                    }
                }
            }
            .then(
                if (seekable) {
                    // Not keyed on the duration: a track that changes length under the finger
                    // must not abort the drag. The position is worked out at the lift instead.
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            fun at(x: Float) = if (size.width > 0) (x / size.width).coerceIn(0f, 1f) else 0f
                            try {
                                dragFraction = at(down.position.x)
                                val lifted = drag(down.id) { change ->
                                    change.consume()
                                    dragFraction = at(change.position.x)
                                }
                                val target = dragFraction
                                if (lifted && target != null) commit(target)
                            } finally {
                                // Also when the gesture is cut short, or the thumb would stay
                                // pinned where the finger last was.
                                dragFraction = null
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
        Canvas(bar) {
            val track = 4.dp.toPx() + 2.dp.toPx() * grow
            val y = (size.height - track) / 2f
            val radius = CornerRadius(track / 2f)
            drawRoundRect(SceneColors.Track, Offset(0f, y), Size(size.width, track), radius)
            val filled = size.width * fraction
            if (filled > 0.5f) {
                drawRoundRect(SceneColors.Ink, Offset(0f, y), Size(filled.coerceAtLeast(track), track), radius)
            }
            if (seekable) {
                val thumb = 4.dp.toPx() + 4.dp.toPx() * grow
                drawCircle(SceneColors.Ink, thumb, Offset(filled.coerceIn(thumb, size.width - thumb), size.height / 2f))
            }
        }
        SceneText(
            "-" + formatClock(((duration - positionMs).coerceAtLeast(0L) + 999L) / 1000L),
            SceneType.Caption.copy(textAlign = TextAlign.End),
            Modifier.widthIn(min = 30.dp),
        )
    }
}
