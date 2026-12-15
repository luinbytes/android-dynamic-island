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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.key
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress
import dev.luinbytes.dynamicisland.geometry.IslandCards
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal val TouchTarget = IslandCards.TOUCH_ROW_DP.dp
private val RoundButton = IslandCards.ROUND_BUTTON_DP.dp
private val PillButtonHeight = IslandCards.PILL_BUTTON_DP.dp
private const val DISABLED_ALPHA = 0.4f

/** A pressed button that waits for its app: dimmed, but less than one that cannot be pressed at all. */
private const val PENDING_ALPHA = 0.6f

/** What a screen reader says of a button that was pressed and waits for its app. */
internal const val PENDING_STATE = "Working"

/** How strongly the accent washes the emphasised button where the phone's colours are not followed. */
private const val TINT = 0.24f
private const val TINT_PRESSED = 0.36f

/** Material 3's error tone on a dark surface: what marks a button that stops or deletes something. */
private val DestructiveInk = Color(0xFFF2B8B5)

/**
 * Makes an element a labelled button with its own touch handling. A disabled button still
 * swallows touches, so pressing it can never fall through and open or expand the Island. So
 * does a [pending] one: it was pressed, the press went to its app, and until the app answers a
 * second press must not go anywhere.
 */
@Composable
private fun Modifier.sceneButton(
    action: IslandAction,
    interaction: MutableInteractionSource,
    onClick: () -> Unit,
    pending: Boolean = false,
): Modifier = if (action.enabled && !pending) {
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
        if (pending && action.enabled) stateDescription = PENDING_STATE
        disabled()
    }
}

/**
 * How solid a button is drawn: full, dimmed while it waits for its app, fainter when it cannot
 * be pressed at all. The change is a short fade, so a wait that is over in a moment does not
 * flicker. There is no spinner: nothing new moves in an overlay that is always on screen.
 */
@Composable
private fun buttonAlpha(action: IslandAction, pending: Boolean): Float {
    val alpha by animateFloatAsState(
        targetValue = when {
            !action.enabled -> DISABLED_ALPHA
            pending -> PENDING_ALPHA
            else -> 1f
        },
        animationSpec = tween(140),
        label = "buttonAlpha",
    )
    return alpha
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

/** Container and content colours of a button, the Material 3 way: one filled, the rest tonal. */
@Composable
private fun buttonColors(role: IslandActionRole, accent: Color, pressed: Boolean): Pair<Color, Color> {
    val tones = LocalSceneTones.current
    fun tinted(ink: Color) = ink.copy(alpha = if (pressed) TINT_PRESSED else TINT) to ink
    return when (role) {
        IslandActionRole.NORMAL -> (if (pressed) tones.containerPressed else tones.container) to tones.onContainer
        IslandActionRole.PRIMARY -> tones.primary?.let { it.copy(alpha = if (pressed) 0.86f else 1f) to tones.onPrimary } ?: tinted(accent)
        // The same container as its neighbours, so it follows the phone's theme; the label says what it is.
        IslandActionRole.POSITIVE -> (if (pressed) tones.containerPressed else tones.container) to SceneColors.Positive
        IslandActionRole.DESTRUCTIVE -> (if (pressed) tones.containerPressed else tones.container) to DestructiveInk
    }
}

/**
 * A 40 dp circle in a 48 dp target, for media transport. Only the main control has a container;
 * the others are bare glyphs until they are pressed. A button the player publishes itself comes
 * with the player's picture and no glyph, and is drawn with that picture in the same ink.
 */
@Composable
internal fun TransportButton(action: IslandAction, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.88f)
    val pressed by interaction.collectIsPressedAsState()
    val tones = LocalSceneTones.current
    val primary = action.role == IslandActionRole.PRIMARY
    val fill = when {
        primary -> if (pressed) tones.containerPressed else tones.container
        pressed -> tones.container
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .size(TouchTarget)
            .sceneButton(action, interaction, onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (action.enabled) 1f else DISABLED_ALPHA
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(RoundButton).background(fill, CircleShape), contentAlignment = Alignment.Center) {
            val ink = if (primary) tones.onContainer else SceneColors.Ink
            val own = action.icon
            if (action.glyph == null && own != null) {
                // The player's own picture, flattened to one colour as the phone's media player does.
                IslandIconView(own, ink, 24.dp)
            } else {
                GlyphImage(action.glyphOrDefault(), ink, 24.dp)
            }
        }
    }
}

/** A round 40 dp button in a 48 dp target: solid for answer and hang up, tonal for the rest. */
@Composable
internal fun RoundActionButton(
    action: IslandAction,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pending: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction)
    val pressed by interaction.collectIsPressedAsState()
    val solid = buttonAlpha(action, pending)
    // Answering and hanging up are the two buttons that must be impossible to confuse.
    val (fill, ink) = when (action.role) {
        IslandActionRole.DESTRUCTIVE -> SceneColors.Destructive to SceneColors.Ink
        IslandActionRole.POSITIVE -> SceneColors.Positive to SceneColors.Ink
        else -> buttonColors(action.role, accent, pressed)
    }
    Box(
        modifier = modifier
            .size(TouchTarget)
            .sceneButton(action, interaction, onClick, pending)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = solid
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(RoundButton).background(fill, CircleShape), contentAlignment = Alignment.Center) {
            GlyphImage(action.glyphOrDefault(), ink, 22.dp)
        }
    }
}

/**
 * A row of equal width tonal buttons in the order the app gave them: 36 dp tall to the eye,
 * 48 dp tall to the finger. A button on its own hugs its label and starts at the left edge the
 * text above it starts at. It is tonal: the filled style is for the one affirmative button
 * among several.
 *
 * The small drawings are all there or all left out. Where [widthDp], the width of the row, is
 * too little for one of the buttons to show its drawing beside its whole label, the row shows
 * words only: a label cut short to make room for a picture says less, and a row with a drawing
 * on one button and none on its neighbour looks like a mistake.
 */
@Composable
internal fun PillButtonRow(
    actions: List<IslandAction>,
    accent: Color,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
    pending: Set<String> = emptySet(),
    widthDp: Float = Float.MAX_VALUE,
) {
    val shown = actions.take(3)
    val glyphs = pillGlyphsFit(shown, widthDp)
    Row(
        modifier = modifier.fillMaxWidth().height(TouchTarget),
        horizontalArrangement = Arrangement.spacedBy(PillRowGap, Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        shown.forEach { action ->
            // By its ID, so a button whose label the app swaps (Pause to Resume) stays the same
            // button and only its words fade over.
            key(action.id) {
                PillButton(
                    action = if (glyphs) action else action.copy(glyph = null),
                    accent = accent,
                    alone = shown.size == 1,
                    pending = action.id in pending,
                    onClick = { onAction(action.id) },
                )
            }
        }
    }
}

/** True when every button of a row that is [widthDp] wide has room for its drawing beside its whole label. */
@Composable
private fun pillGlyphsFit(shown: List<IslandAction>, widthDp: Float): Boolean {
    // One button hugs its label, so it always has the room.
    if (shown.size < 2 || shown.none { it.glyph != null } || widthDp == Float.MAX_VALUE) return true
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    val labels = shown.map { it.label to (it.glyph != null) }
    return remember(labels, widthDp, density.density, density.fontScale) {
        val slot = (widthDp - PillRowGap.value * (shown.size - 1)) / shown.size
        shown.filter { it.glyph != null }.all { action ->
            val label = measurer.measure(action.label, SceneType.Button, softWrap = false, maxLines = 1, density = density).size.width / density.density
            label + PillGlyph.value + PillGlyphGap.value + 2 * PillSidePad.value <= slot + 0.5f
        }
    }
}

private val PillRowGap = 8.dp
private val PillSidePad = 12.dp

/**
 * The one button of a status, at the end of a wing. To the eye it is a pill as tall as the [row]
 * allows with [IslandCards.CHIP_CLEAR_DP] of black above and below it, up to [IslandCards.CHIP_DP].
 * To the finger it is [touch] tall: the whole row, and at
 * least [IslandCards.CHIP_TOUCH_DP] even where the row itself is shorter.
 */
@Composable
internal fun WingChip(action: IslandAction, row: Dp, touch: Dp, pending: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.94f)
    val pressed by interaction.collectIsPressedAsState()
    val solid = buttonAlpha(action, pending)
    val (fill, ink) = buttonColors(if (action.role == IslandActionRole.PRIMARY) IslandActionRole.NORMAL else action.role, Color.Unspecified, pressed)
    Box(
        modifier = Modifier
            .height(touch)
            .widthIn(min = TouchTarget)
            .sceneButton(action, interaction, onClick, pending)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = solid
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(IslandCards.chipHeightDp(row.value).dp)
                .background(fill, CircleShape)
                .padding(horizontal = IslandCards.CHIP_PAD_DP.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            action.glyph?.let { GlyphImage(it, ink, 16.dp) }
            SceneText(action.label, SceneType.Compact.copy(color = ink))
        }
    }
}

@Composable
private fun RowScope.PillButton(action: IslandAction, accent: Color, alone: Boolean, pending: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressed = 0.96f)
    val pressed by interaction.collectIsPressedAsState()
    val solid = buttonAlpha(action, pending)
    val role = if (alone && action.role == IslandActionRole.PRIMARY) IslandActionRole.NORMAL else action.role
    val (fill, ink) = buttonColors(role, accent, pressed)
    Box(
        modifier = (if (alone) Modifier.weight(1f, fill = false) else Modifier.weight(1f))
            .fillMaxHeight()
            .sceneButton(action, interaction, onClick, pending)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = solid
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = (if (alone) Modifier.widthIn(min = IslandCards.LONE_BUTTON_MIN_DP.dp) else Modifier.fillMaxWidth())
                .requiredHeight(PillButtonHeight)
                .background(fill, CircleShape)
                .padding(horizontal = if (alone) IslandCards.LONE_BUTTON_PAD_DP.dp else PillSidePad),
            contentAlignment = Alignment.Center,
        ) {
            PillLabel(action, ink)
        }
    }
}

private val PillGlyph = 18.dp
private val PillGlyphGap = 6.dp

/**
 * The inside of a text button: the small drawing, when the button has one, and the label. The
 * words come first: a label that would be cut short beside its drawing gets the drawing's room.
 * [PillButtonRow] decides that for a whole row; this is the same rule for a button measured on
 * its own. A label that is cut all the same is cut between words.
 */
@Composable
private fun PillLabel(action: IslandAction, ink: Color) {
    val glyph = action.glyph
    Layout(
        content = {
            FadingText(action.label, SceneType.Button.copy(color = ink), words = true)
            if (glyph != null) GlyphImage(glyph, ink, PillGlyph)
        },
    ) { measurables, constraints ->
        val room = constraints.maxWidth
        val beside = if (measurables.size > 1) PillGlyph.roundToPx() + PillGlyphGap.roundToPx() else 0
        val wanted = measurables[0].maxIntrinsicWidth(constraints.maxHeight)
        val drawn = beside > 0 && (room == Constraints.Infinity || wanted + beside <= room)
        val used = if (drawn) beside else 0
        val label = measurables[0].measure(
            Constraints(maxWidth = if (room == Constraints.Infinity) Constraints.Infinity else (room - used).coerceAtLeast(0)),
        )
        val picture = if (drawn) measurables[1].measure(Constraints()) else null
        val width = used + label.width
        val height = max(label.height, picture?.height ?: 0)
        layout(width, height) {
            picture?.placeRelative(0, (height - picture.height) / 2)
            label.placeRelative(used, (height - label.height) / 2)
        }
    }
}

/** A rounded progress bar. An unknown amount shows a highlight sweeping along the track. */
@Composable
internal fun LinearProgress(
    progress: IslandProgress,
    accent: Color,
    modifier: Modifier = Modifier,
    height: Dp = IslandCards.BAR_DP.dp,
) {
    val track = LocalSceneTones.current.track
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
        drawRoundRect(track, cornerRadius = radius)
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

    val trackColor = LocalSceneTones.current.track
    Row(modifier = modifier.fillMaxWidth().height(IslandCards.SEEK_ROW_DP.dp), verticalAlignment = Alignment.CenterVertically) {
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
            drawRoundRect(trackColor, Offset(0f, y), Size(size.width, track), radius)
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

/** How much of a stretch or point that the bar has not reached yet still shows. */
private const val UNREACHED_ALPHA = 0.34f

/**
 * A progress bar in coloured stretches with gaps between them, as Android 16 draws a ride or a
 * delivery: points are dots on the bar, the tracker icon rides along at the current position,
 * and the start and end icons sit at the two ends. An unknown amount sweeps a highlight along
 * the one stretch there is.
 */
@Composable
internal fun SegmentedProgress(bar: IslandSegmentedProgress, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val shown = remember { Animatable(bar.fraction) }
    LaunchedEffect(bar.fraction, reduceMotion) {
        shown.animateTo(bar.fraction, if (reduceMotion) tween(160) else spring(stiffness = 200f))
    }
    val sweep = remember { mutableFloatStateOf(0f) }
    if (bar.indeterminate) {
        LaunchedEffect(reduceMotion) {
            val period = if (reduceMotion) 3200L else 1400L
            val start = withFrameNanos { it }
            while (true) withFrameNanos { sweep.floatValue = ((it - start) / 1_000_000L % period) / period.toFloat() }
        }
    }
    val trackerImage = rememberImage(bar.trackerIcon)
    val startImage = rememberImage(bar.startIcon)
    val endImage = rememberImage(bar.endIcon)

    Canvas(modifier.fillMaxSize()) {
        // Another app owns these bitmaps and may recycle them between two frames.
        val tracker = trackerImage.takeUnless { bar.trackerIcon?.isRecycled == true }
        val startIcon = startImage.takeUnless { bar.startIcon?.isRecycled == true }
        val endIcon = endImage.takeUnless { bar.endIcon?.isRecycled == true }
        val thickness = IslandCards.BAR_DP.dp.toPx()
        val radius = CornerRadius(thickness / 2f)
        val centreY = size.height / 2f
        val top = centreY - thickness / 2f
        val endSize = min(size.height, IslandCards.ICON_BAR_DP.dp.toPx())
        val endGap = 6.dp.toPx()
        val left = if (startIcon != null) endSize + endGap else 0f
        val right = size.width - if (endIcon != null) endSize + endGap else 0f
        if (right <= left) return@Canvas

        fun icon(image: ImageBitmap, centreX: Float, side: Float) = drawImage(
            image = image,
            dstOffset = IntOffset((centreX - side / 2f).roundToInt(), (centreY - side / 2f).roundToInt()),
            dstSize = IntSize(side.roundToInt(), side.roundToInt()),
        )
        // The ends are badges, whatever shape the app's picture is: round, and centred on the bar.
        fun badge(image: ImageBitmap, centreX: Float) {
            val circle = Path().apply { addOval(Rect(Offset(centreX, centreY), endSize / 2f)) }
            clipPath(circle) { icon(image, centreX, endSize) }
        }
        startIcon?.let { badge(it, endSize / 2f) }
        endIcon?.let { badge(it, size.width - endSize / 2f) }

        if (bar.indeterminate) {
            val colour = Color(bar.segments.first().color)
            drawRoundRect(colour.copy(alpha = UNREACHED_ALPHA), Offset(left, top), Size(right - left, thickness), radius)
            val length = (right - left) * 0.34f
            val head = left - length + (right - left + length) * sweep.floatValue
            val from = head.coerceAtLeast(left)
            val to = (head + length).coerceAtMost(right)
            if (to - from > thickness) drawRoundRect(colour, Offset(from, top), Size(to - from, thickness), radius)
            return@Canvas
        }

        // Segments share the bar in proportion to their lengths, less the gaps between them.
        val gap = if (bar.segments.size > 1) 3.dp.toPx() else 0f
        val scale = (right - left - gap * (bar.segments.size - 1)).coerceAtLeast(0f) / bar.max
        val starts = FloatArray(bar.segments.size)
        var cursor = left
        for ((index, segment) in bar.segments.withIndex()) {
            starts[index] = cursor
            cursor += segment.length * scale + gap
        }

        /** Where a position in the bar's own units falls, skipping over the gaps. */
        fun xOf(position: Float): Float {
            var passed = 0
            for ((index, segment) in bar.segments.withIndex()) {
                if (position <= passed + segment.length || index == bar.segments.lastIndex) {
                    return starts[index] + (position - passed) * scale
                }
                passed += segment.length
            }
            return right
        }

        val reached = shown.value.coerceIn(0f, 1f) * bar.max
        val reachedX = xOf(reached)
        for ((index, segment) in bar.segments.withIndex()) {
            val colour = Color(segment.color)
            val from = starts[index]
            val width = segment.length * scale
            if (!bar.styledByProgress) {
                drawRoundRect(colour, Offset(from, top), Size(width, thickness), radius)
                continue
            }
            drawRoundRect(colour.copy(alpha = UNREACHED_ALPHA), Offset(from, top), Size(width, thickness), radius)
            val filled = (reachedX - from).coerceIn(0f, width)
            if (filled > 0.5f) {
                clipRect(left = from, top = 0f, right = from + filled, bottom = size.height) {
                    drawRoundRect(colour, Offset(from, top), Size(width, thickness), radius)
                }
            }
        }

        val dot = 3.dp.toPx()
        val halo = 1.dp.toPx()
        for (point in bar.points) {
            val x = xOf(point.position.toFloat()).coerceIn(left + dot, right - dot)
            val ahead = bar.styledByProgress && point.position > reached
            drawCircle(Color.Black, dot + halo, Offset(x, centreY))
            drawCircle(Color(point.color).copy(alpha = if (ahead) 0.5f else 1f), dot, Offset(x, centreY))
        }

        if (tracker != null) {
            val side = min(size.height, IslandCards.TRACKER_BAR_DP.dp.toPx())
            icon(tracker, reachedX.coerceIn(left + side / 2f, right - side / 2f), side)
        } else if (!bar.styledByProgress) {
            // Nothing else says where along the bar things stand.
            val thumb = 4.dp.toPx()
            val x = reachedX.coerceIn(left + thumb, right - thumb)
            drawCircle(Color.Black, thumb + halo, Offset(x, centreY))
            drawCircle(SceneColors.Ink, thumb, Offset(x, centreY))
        }
    }
}
