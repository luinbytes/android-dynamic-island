package dev.luinbytes.dynamicisland.ui.scene

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** Whole seconds left until [endElapsedRealtime], rounded up so 0:00 means finished. */
@Composable
internal fun rememberCountdownSeconds(endElapsedRealtime: Long): State<Long> {
    fun remaining() = endElapsedRealtime - SystemClock.elapsedRealtime()
    fun seconds(ms: Long) = if (ms <= 0L) 0L else (ms + 999L) / 1000L
    return produceState(initialValue = seconds(remaining()), endElapsedRealtime) {
        while (true) {
            val ms = remaining()
            value = seconds(ms)
            if (ms <= 0L) break
            // Sleep until the displayed second changes rather than waking every frame.
            delay((ms - 1L) % 1000L + 1L)
        }
    }
}

/** Whole seconds since [startElapsedRealtime]. */
@Composable
internal fun rememberStopwatchSeconds(startElapsedRealtime: Long): State<Long> {
    fun elapsed() = (SystemClock.elapsedRealtime() - startElapsedRealtime).coerceAtLeast(0L)
    return produceState(initialValue = elapsed() / 1000L, startElapsedRealtime) {
        while (true) {
            val ms = elapsed()
            value = ms / 1000L
            delay(1000L - ms % 1000L)
        }
    }
}

internal fun IslandProgress.Playback.positionAt(now: Long): Long {
    val moved = ((now - updatedElapsedRealtime) * speed).toLong()
    val position = positionMs + moved
    return if (durationMs > 0L) position.coerceIn(0L, durationMs) else position.coerceAtLeast(0L)
}

/** The live playback position, refreshed about as often as the bar can show a difference. */
@Composable
internal fun rememberPlaybackPosition(playback: IslandProgress.Playback): State<Long> =
    produceState(initialValue = playback.positionAt(SystemClock.elapsedRealtime()), playback) {
        value = playback.positionAt(SystemClock.elapsedRealtime())
        if (playback.speed == 0f || playback.durationMs <= 0L) return@produceState
        val step = (playback.durationMs / 600L).coerceIn(33L, 250L)
        while (true) {
            delay(step)
            val position = playback.positionAt(SystemClock.elapsedRealtime())
            value = position
            if (playback.speed > 0f && position >= playback.durationMs) break
            if (playback.speed < 0f && position <= 0L) break
        }
    }

private fun IslandProgress.fractionAt(now: Long): Float? = when (this) {
    IslandProgress.Indeterminate -> null
    is IslandProgress.Fraction -> if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    is IslandProgress.Playback ->
        if (durationMs > 0L) (positionAt(now).toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    // A countdown empties, the way a kitchen timer does.
    is IslandProgress.Timed -> {
        val span = endElapsedRealtime - startElapsedRealtime
        if (span > 0L) ((endElapsedRealtime - now).toFloat() / span).coerceIn(0f, 1f) else 0f
    }
}

/** A 0..1 fraction for any progress, kept moving for the time-based kinds. Null when unknown. */
@Composable
internal fun rememberLiveFraction(progress: IslandProgress): State<Float?> =
    produceState(initialValue = progress.fractionAt(SystemClock.elapsedRealtime()), progress) {
        value = progress.fractionAt(SystemClock.elapsedRealtime())
        val span = when (progress) {
            is IslandProgress.Timed -> progress.endElapsedRealtime - progress.startElapsedRealtime
            is IslandProgress.Playback -> if (progress.speed == 0f) 0L else progress.durationMs
            else -> 0L
        }
        if (span <= 0L) return@produceState
        val step = (span / 400L).coerceIn(50L, 1000L)
        while (true) {
            delay(step)
            val next = progress.fractionAt(SystemClock.elapsedRealtime())
            value = next
            if (progress is IslandProgress.Timed && next == 0f) break
        }
    }

@Composable
internal fun CountdownText(endElapsedRealtime: Long, style: TextStyle, modifier: Modifier = Modifier) {
    val seconds by rememberCountdownSeconds(endElapsedRealtime)
    SceneText(formatClock(seconds), style, modifier)
}

@Composable
internal fun StopwatchText(startElapsedRealtime: Long, style: TextStyle, modifier: Modifier = Modifier) {
    val seconds by rememberStopwatchSeconds(startElapsedRealtime)
    SceneText(formatClock(seconds), style, modifier)
}

/** How long ago a message came, kept up to date while it is on screen. */
@Composable
internal fun AgoText(postedAtMillis: Long, style: TextStyle, modifier: Modifier = Modifier) {
    fun label() = IslandCards.agoLabel(System.currentTimeMillis() - postedAtMillis)
    val text by produceState(initialValue = label(), postedAtMillis) {
        while (true) {
            value = label()
            delay(15_000L)
        }
    }
    SceneText(text, style, modifier)
}

/** The small trailing element, at its natural size. Callers scale it to fit their slot. */
@Composable
internal fun AccessoryView(
    accessory: IslandAccessory,
    accent: Color,
    modifier: Modifier = Modifier,
    style: TextStyle = SceneType.Compact,
) {
    when (accessory) {
        IslandAccessory.None -> Unit
        is IslandAccessory.Label -> SceneText(accessory.text, style.copy(color = accent), modifier)
        is IslandAccessory.Countdown -> CountdownText(accessory.endElapsedRealtime, style.copy(color = accent), modifier)
        is IslandAccessory.Stopwatch -> StopwatchText(accessory.startElapsedRealtime, style.copy(color = accent), modifier)
        is IslandAccessory.Frozen -> SceneText(accessory.text, style.copy(color = SceneColors.InkSecondary), modifier)
        is IslandAccessory.Ring -> ProgressRing(accessory.progress, accent, 20.dp, modifier = modifier)
        is IslandAccessory.Waveform -> Waveform(accessory.animating, accent, modifier)
        // A lock is not a state of the app, so it is small and grey, not in the app's colour.
        is IslandAccessory.Glyph -> if (accessory.glyph == IslandGlyph.LOCK) {
            GlyphImage(accessory.glyph, SceneColors.InkSecondary, 14.dp, modifier)
        } else {
            GlyphImage(accessory.glyph, accent, IslandSizing.ICON_DP.dp, modifier)
        }
    }
}

@Composable
internal fun ProgressRing(
    progress: IslandProgress,
    accent: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    stroke: Dp = 2.5.dp,
    track: Color = LocalSceneTones.current.track,
    /** Where the ring starts, in degrees clockwise from three o'clock. */
    startAngle: Float = -90f,
    /** How far round a full ring goes. Less than 360 leaves the ring open, as a gauge. */
    sweep: Float = 360f,
) {
    val live by rememberLiveFraction(progress)
    val fraction = live
    val reduceMotion = LocalReduceMotion.current
    val shown = remember { Animatable(fraction ?: 0f) }
    LaunchedEffect(fraction, reduceMotion) {
        if (fraction != null) shown.animateTo(fraction, if (reduceMotion) tween(160) else spring(stiffness = 200f))
    }
    val spin = remember { mutableFloatStateOf(0f) }
    if (fraction == null) {
        // An unknown amount still has to look alive, so this keeps turning even with calm motion.
        LaunchedEffect(Unit) {
            val start = withFrameNanos { it }
            while (true) withFrameNanos { spin.floatValue = ((it - start) / 1_000_000L % 1100L) / 1100f * 360f }
        }
    }
    Canvas(modifier.size(size)) {
        val width = stroke.toPx()
        val inset = width / 2f
        val arcSize = Size(this.size.width - width, this.size.height - width)
        val style = Stroke(width, cap = StrokeCap.Round)
        val open = sweep < 360f
        drawArc(track, startAngle, sweep, false, Offset(inset, inset), arcSize, style = if (open) style else Stroke(width))
        if (fraction == null) {
            // In an open ring the highlight runs back and forth inside the opening's two ends.
            val turn = spin.floatValue / 360f
            val from = if (open) startAngle + (sweep - 100f) * (1f - kotlin.math.abs(2f * turn - 1f)) else spin.floatValue + startAngle
            drawArc(accent, from, 100f, false, Offset(inset, inset), arcSize, style = style)
        } else if (shown.value > 0.004f) {
            drawArc(accent, startAngle, sweep * shown.value.coerceIn(0f, 1f), false, Offset(inset, inset), arcSize, style = style)
        }
    }
}

private const val BARS = 5

// Each bar gets its own tempo and phase so the group never falls into an obvious loop.
private val BAR_TEMPO = floatArrayOf(1.9f, 2.7f, 2.2f, 3.1f, 2.4f)
private val BAR_PHASE = floatArrayOf(0.3f, 1.7f, 3.9f, 2.6f, 5.1f)
private val BAR_REST = floatArrayOf(0.34f, 0.62f, 0.9f, 0.55f, 0.4f)

/** Five rounded bars. They dance while audio plays and rest as short dots when it does not. */
@Composable
internal fun Waveform(
    animating: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    width: Dp = 23.dp,
    height: Dp = 18.dp,
) {
    val reduceMotion = LocalReduceMotion.current
    val seconds = remember { mutableFloatStateOf(0f) }
    val moving = animating && !reduceMotion
    if (moving) {
        // Runs only while this waveform is composed, which is only while it is on screen.
        LaunchedEffect(Unit) {
            val start = withFrameNanos { it }
            while (true) withFrameNanos { seconds.floatValue = (it - start) / 1_000_000_000f }
        }
    }
    val energy = remember { Animatable(if (animating) 1f else 0f) }
    LaunchedEffect(animating) { energy.animateTo(if (animating) 1f else 0f, tween(if (reduceMotion) 160 else 320)) }
    Canvas(modifier.size(width, height)) {
        val slot = size.width / (BARS * 3f + (BARS - 1) * 2f)
        val bar = slot * 3f
        val gap = slot * 2f
        val t = seconds.floatValue
        for (i in 0 until BARS) {
            val wave = if (moving) {
                val a = sin(t * BAR_TEMPO[i] * PI.toFloat() + BAR_PHASE[i])
                val b = sin(t * 1.3f * PI.toFloat() + i * 1.1f)
                (0.58f + 0.3f * a + 0.12f * b).coerceIn(0.16f, 1f)
            } else {
                BAR_REST[i]
            }
            val level = 0.2f + (wave - 0.2f) * energy.value
            val h = (size.height * level).coerceAtLeast(bar)
            drawRoundRect(
                color = accent,
                topLeft = Offset(i * (bar + gap), (size.height - h) / 2f),
                size = Size(bar, h),
                cornerRadius = CornerRadius(bar / 2f),
            )
        }
    }
}
