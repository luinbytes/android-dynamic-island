package dev.luinbytes.dynamicisland.ui.scene

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.MinuteClock
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.max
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

/** Time left until [endElapsedRealtime] as [MinuteClock.left] says it, changing once a minute. */
@Composable
internal fun rememberMinutesLeft(endElapsedRealtime: Long): State<String> {
    fun remaining() = endElapsedRealtime - SystemClock.elapsedRealtime()
    return produceState(initialValue = MinuteClock.left(remaining()), endElapsedRealtime) {
        while (true) {
            val ms = remaining()
            value = MinuteClock.left(ms)
            if (ms <= 0L) break
            delay(MinuteClock.leftHoldsMs(ms))
        }
    }
}

/** Time since [startElapsedRealtime] as [MinuteClock.since] says it, changing once a minute. */
@Composable
internal fun rememberMinutesSince(startElapsedRealtime: Long): State<String> {
    fun elapsed() = SystemClock.elapsedRealtime() - startElapsedRealtime
    return produceState(initialValue = MinuteClock.since(elapsed()), startElapsedRealtime) {
        while (true) {
            val ms = elapsed()
            value = MinuteClock.since(ms)
            delay(MinuteClock.sinceHoldsMs(ms))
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

/**
 * A 0..1 fraction for any progress, kept moving for the time-based kinds. Null when unknown.
 * With [minutes] a time-based one moves once a minute, a countdown in step with its [MinuteClock].
 */
@Composable
internal fun rememberLiveFraction(progress: IslandProgress, minutes: Boolean = false): State<Float?> =
    produceState(initialValue = progress.fractionAt(SystemClock.elapsedRealtime()), progress, minutes) {
        value = progress.fractionAt(SystemClock.elapsedRealtime())
        val span = when (progress) {
            is IslandProgress.Timed -> progress.endElapsedRealtime - progress.startElapsedRealtime
            is IslandProgress.Playback -> if (progress.speed == 0f) 0L else progress.durationMs
            else -> 0L
        }
        if (span <= 0L) return@produceState
        val step = (span / 400L).coerceIn(50L, 1000L)
        while (true) {
            delay(
                when {
                    !minutes -> step
                    progress is IslandProgress.Timed ->
                        MinuteClock.leftHoldsMs(progress.endElapsedRealtime - SystemClock.elapsedRealtime()).coerceAtLeast(1L)
                    else -> MinuteClock.MINUTE_MS
                },
            )
            val next = progress.fractionAt(SystemClock.elapsedRealtime())
            value = next
            if (progress is IslandProgress.Timed && next == 0f) break
        }
    }

/** A countdown that rolls each second, or with [minutes] reads "5 min" and changes once a minute. */
@Composable
internal fun CountdownText(endElapsedRealtime: Long, style: TextStyle, modifier: Modifier = Modifier, minutes: Boolean = false) {
    if (minutes) {
        val text by rememberMinutesLeft(endElapsedRealtime)
        SceneText(text, style, modifier)
    } else {
        val seconds by rememberCountdownSeconds(endElapsedRealtime)
        RollingText(formatClock(seconds), style, modifier)
    }
}

/** A stopwatch that rolls each second, or with [minutes] reads "5 min" and changes once a minute. */
@Composable
internal fun StopwatchText(startElapsedRealtime: Long, style: TextStyle, modifier: Modifier = Modifier, minutes: Boolean = false) {
    if (minutes) {
        val text by rememberMinutesSince(startElapsedRealtime)
        SceneText(text, style, modifier)
    } else {
        val seconds by rememberStopwatchSeconds(startElapsedRealtime)
        RollingText(formatClock(seconds), style, modifier)
    }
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

/** "54%" and nothing else: one to three digits and the sign. */
internal fun isPercent(text: String): Boolean =
    text.length in 2..4 && text.last() == '%' && text.dropLast(1).all { it in '0'..'9' }

/**
 * The small trailing element, at its natural size. Callers scale it to fit their slot.
 *
 * @param still true on the pill of a still Island: clocks read to the minute and nothing moves on its own.
 */
@Composable
internal fun AccessoryView(
    accessory: IslandAccessory,
    accent: Color,
    modifier: Modifier = Modifier,
    style: TextStyle = SceneType.Compact,
    still: Boolean = false,
) {
    when (accessory) {
        IslandAccessory.None -> Unit
        // A percentage rolls as it climbs or falls. Any other label is words, and simply changes.
        is IslandAccessory.Label -> if (isPercent(accessory.text)) {
            RollingText(accessory.text, style.copy(color = accent), modifier)
        } else {
            SceneText(accessory.text, style.copy(color = accent), modifier)
        }
        is IslandAccessory.Countdown -> CountdownText(accessory.endElapsedRealtime, style.copy(color = accent), modifier, still)
        is IslandAccessory.Stopwatch -> StopwatchText(accessory.startElapsedRealtime, style.copy(color = accent), modifier, still)
        is IslandAccessory.Frozen -> SceneText(accessory.text, style.copy(color = SceneColors.InkSecondary), modifier)
        is IslandAccessory.Ring -> if (accessory.label == null) {
            ProgressRing(accessory.progress, accent, 20.dp, modifier = modifier, still = still)
        } else {
            Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                ProgressRing(accessory.progress, accent, IslandSizing.LABELLED_RING_DP.dp, stroke = 2.dp, still = still)
                Spacer(Modifier.width(IslandSizing.LABELLED_RING_GAP_DP.dp))
                SceneText(accessory.label, style.copy(color = accent))
            }
        }
        is IslandAccessory.Waveform -> Waveform(accessory, accent, modifier)
        // A lock is not a state of the app, so it is small and grey, not in the app's colour.
        is IslandAccessory.Glyph -> if (accessory.glyph == IslandGlyph.LOCK) {
            GlyphImage(accessory.glyph, SceneColors.InkSecondary, 14.dp, modifier)
        } else {
            GlyphImage(accessory.glyph, accent, IslandSizing.ICON_DP.dp, modifier)
        }
        is IslandAccessory.Battery -> BatteryReading(accessory, accent, style, modifier)
    }
}

/** The colour of a battery's ring: the activity's own, and amber once the battery is low. */
internal fun batteryTint(battery: IslandAccessory.Battery, accent: Color): Color =
    if (battery.low) Color(IslandPalette.LOW_CHARGE) else accent

/**
 * A battery that is not the phone's: its ring, then its percentage in plain ink. A new level
 * fills the ring and rolls the number as the Motion setting allows, in place.
 */
@Composable
internal fun BatteryReading(
    battery: IslandAccessory.Battery,
    accent: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    ring: Dp = IslandSizing.BATTERY_RING_DP.dp,
    stroke: Dp = 2.5.dp,
    gap: Dp = IslandSizing.BATTERY_GAP_DP.dp,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ProgressRing(IslandProgress.Fraction(battery.fraction), batteryTint(battery, accent), ring, stroke = stroke)
        Spacer(Modifier.width(gap))
        RollingText(IslandCards.percentLabel(battery.fraction), style.copy(color = SceneColors.Ink))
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
    /** On the pill of a still Island: a time-based ring moves once a minute and an unknown amount stands still. */
    still: Boolean = false,
) {
    val live by rememberLiveFraction(progress, minutes = still)
    val fraction = live
    val reduceMotion = LocalMotion.current.calm
    val shown = remember { Animatable(fraction ?: 0f) }
    LaunchedEffect(fraction, reduceMotion) {
        if (fraction != null) shown.animateTo(fraction, if (reduceMotion) tween(160) else spring(stiffness = 200f))
    }
    val spin = remember { mutableFloatStateOf(0f) }
    if (fraction == null && !still) {
        // An unknown amount still has to look alive, so this keeps turning even with calm motion.
        // Only the pill of a still Island lets it rest, as a short arc at the top.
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

/** The lowest and highest a dancing bar goes, as a share of the waveform's height. */
internal const val WAVE_MIN = 0.16f
internal const val WAVE_MAX = 1f

/** The time between two redraws of the bars: about thirty a second, whatever the display runs at. */
private const val WAVE_FRAME_GAP_MS = 24L

/** A number in 0..1 that is always the same for the same track and bar. */
private fun waveHash(seed: Int, salt: Int): Float {
    var x = seed * 0x9E3779B1.toInt() + salt * 0x85EBCA6B.toInt()
    x = x xor (x ushr 15)
    x *= 0x2C1B3C6D
    x = x xor (x ushr 12)
    return (x and 0xFFFF) / 65535f
}

/**
 * How fast the bars run for a playback speed: livelier at double speed, calmer at half, never
 * frantic. Normal speed is exactly 1.
 */
internal fun waveRate(tempo: Float): Float {
    val t = if (tempo.isNaN()) 1f else tempo.coerceIn(0.5f, 2f)
    return if (t <= 1f) 0.8f + (t - 0.5f) * 0.4f else 1f + (t - 1f) * 0.4f
}

/**
 * The height of bar [i] at [beat] seconds of animation, as a share of the full height.
 *
 * This is a drawing, not a measurement: Island never hears the sound. [seed] gives each track
 * its own pattern by nudging every bar's tempo and phase. While the player is [busy] one low
 * crest travels from left to right instead.
 */
internal fun waveLevel(i: Int, beat: Float, seed: Int, busy: Boolean): Float {
    val bar = ((i % BARS) + BARS) % BARS
    if (busy) return 0.25f + 0.35f * max(0f, sin(beat * 2.2f - bar * 0.9f))
    val tempo = BAR_TEMPO[bar] + (waveHash(seed, bar) - 0.5f) * 0.5f
    val phase = BAR_PHASE[bar] + waveHash(seed, bar + BARS) * 2f * PI.toFloat()
    val a = sin(beat * tempo * PI.toFloat() + phase)
    val b = sin(beat * 1.3f * PI.toFloat() + bar * 1.1f)
    return (0.58f + 0.3f * a + 0.12f * b).coerceIn(WAVE_MIN, WAVE_MAX)
}

/** The height of bar [i] while nothing moves: paused, or with calm motion. */
internal fun waveRest(i: Int): Float = BAR_REST[((i % BARS) + BARS) % BARS]

/**
 * Five rounded bars. They dance while the player says it is playing, ripple in grey while it
 * waits for data, and rest as short dots when it is paused. See [waveLevel].
 */
@Composable
internal fun Waveform(
    wave: IslandAccessory.Waveform,
    accent: Color,
    modifier: Modifier = Modifier,
    width: Dp = 23.dp,
    height: Dp = 18.dp,
) {
    val reduceMotion = LocalMotion.current.calm
    val beat = remember { mutableFloatStateOf(0f) }
    val busy = wave.busy && !wave.animating
    val alive = wave.animating || busy
    val moving = alive && !reduceMotion
    val rate by rememberUpdatedState(waveRate(wave.tempo))
    if (moving) {
        // Runs only while this waveform is composed, which is only while it is on screen. The
        // bars stay up for hours, so they are redrawn about thirty times a second, not on every
        // frame of a 120 Hz display.
        LaunchedEffect(Unit) {
            var last = withFrameNanos { it }
            while (true) {
                delay(WAVE_FRAME_GAP_MS)
                withFrameNanos { now ->
                    // Time is added up, so a change of speed bends the motion without a jump.
                    beat.floatValue += (now - last).coerceIn(0L, 250_000_000L) / 1_000_000_000f * rate
                    last = now
                }
            }
        }
    }
    val energy = remember { Animatable(if (alive) 1f else 0f) }
    LaunchedEffect(alive) { energy.animateTo(if (alive) 1f else 0f, tween(if (reduceMotion) 160 else 320)) }
    val grey = remember { Animatable(if (busy) 1f else 0f) }
    LaunchedEffect(busy) { grey.animateTo(if (busy) 1f else 0f, tween(if (reduceMotion) 160 else 320)) }
    val quiet = SceneColors.InkSecondary
    Canvas(modifier.size(width, height)) {
        val slot = size.width / (BARS * 3f + (BARS - 1) * 2f)
        val bar = slot * 3f
        val gap = slot * 2f
        val t = beat.floatValue
        val color = lerp(accent, quiet, grey.value)
        for (i in 0 until BARS) {
            val level = if (moving) waveLevel(i, t, wave.seed, busy) else waveRest(i)
            val shown = 0.2f + (level - 0.2f) * energy.value
            val h = (size.height * shown).coerceAtLeast(bar)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (bar + gap), (size.height - h) / 2f),
                size = Size(bar, h),
                cornerRadius = CornerRadius(bar / 2f),
            )
        }
    }
}
