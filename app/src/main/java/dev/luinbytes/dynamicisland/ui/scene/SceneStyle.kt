package dev.luinbytes.dynamicisland.ui.scene

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.min
import kotlin.math.roundToInt

/** How much the scene moves. Calm means no overshoot, no zoom, no bouncing bars. See [IslandMotion]. */
internal val LocalMotion = staticCompositionLocalOf { IslandMotion.FULL }

/** Ink on the black body. These never change: the body is always black. */
internal object SceneColors {
    val Ink = Color.White
    val InkSecondary = Color.White.copy(alpha = 0.64f)
    val InkTertiary = Color.White.copy(alpha = 0.46f)

    /** The hairline that separates the body from a dark wallpaper. */
    val Keyline = Color.White.copy(alpha = 0.1f)
    val Positive = Color(IslandPalette.CALL)
    val Destructive = Color(IslandPalette.DANGER)
}

/**
 * The colours of everything that is a surface on the body: buttons, tracks, badges. Neutral
 * greys by default; on Android 12 and later they can follow the phone's Material You theme, so
 * a button on the Island is the same colour as a button in the notification shade.
 */
internal data class SceneTones(
    /** A tonal button, and anything else that is a quiet container. */
    val container: Color,
    val containerPressed: Color,
    val onContainer: Color,
    /** The one emphasised button, or null to tint it with the activity's own accent. */
    val primary: Color?,
    val onPrimary: Color,
    /** The unfilled part of a bar or ring. */
    val track: Color,
) {
    companion object {
        val Neutral = SceneTones(
            container = Color(0xFF2A2A2C),
            containerPressed = Color(0xFF3D3D40),
            onContainer = Color.White,
            primary = null,
            onPrimary = Color.Black,
            track = Color(0xFF333335),
        )

        /** Material 3's dark tonal roles, read from the system palette. */
        @RequiresApi(Build.VERSION_CODES.S)
        fun ofPhone(context: Context): SceneTones {
            fun system(id: Int) = Color(context.getColor(id))
            return SceneTones(
                container = system(android.R.color.system_accent2_700),
                containerPressed = system(android.R.color.system_accent2_600),
                onContainer = system(android.R.color.system_accent2_100),
                primary = system(android.R.color.system_accent1_200),
                onPrimary = system(android.R.color.system_accent1_800),
                track = system(android.R.color.system_neutral2_700),
            )
        }
    }
}

internal val LocalSceneTones = staticCompositionLocalOf { SceneTones.Neutral }

internal object SceneType {
    /**
     * The phone's own typeface: Google Sans on a Pixel, and whatever the system sans is anywhere
     * else, because a family the device does not have falls through to the default.
     */
    private fun deviceFamily(name: String) = FontFamily(
        Font(DeviceFontFamilyName(name), FontWeight.Normal),
        Font(DeviceFontFamilyName(name), FontWeight.Medium),
    )

    private val Display = deviceFamily("google-sans")
    private val Text = deviceFamily("google-sans-text")

    /** Tabular figures everywhere, so a ticking clock never changes the width of its line. */
    fun style(
        size: TextUnit,
        weight: FontWeight = FontWeight.Normal,
        color: Color = SceneColors.Ink,
        lineHeight: TextUnit = size * 1.25f,
        align: TextAlign = TextAlign.Start,
        family: FontFamily = Text,
    ) = TextStyle(
        color = color,
        fontSize = size,
        fontWeight = weight,
        fontFamily = family,
        fontFeatureSettings = "tnum",
        lineHeight = lineHeight,
        textAlign = align,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

    // Sizes and line heights are the ones the card plan reserves room for.
    val Title = style(IslandSizing.TITLE_SP.sp, FontWeight.Medium, lineHeight = IslandSizing.TITLE_LINE_SP.sp, family = Display)
    val Body = style(IslandSizing.TEXT_SP.sp, color = SceneColors.InkSecondary, lineHeight = IslandSizing.TEXT_LINE_SP.sp)
    val Header = style(IslandSizing.HEADER_SP.sp, FontWeight.Medium, SceneColors.InkSecondary, IslandSizing.HEADER_LINE_SP.sp)
    val Compact = style(IslandSizing.COMPACT_SP.sp, FontWeight.Medium, lineHeight = 18.sp)
    val Caption = style(11.sp, FontWeight.Medium, SceneColors.InkSecondary, 14.sp)
    val Button = style(14.sp, FontWeight.Medium, lineHeight = 20.sp)

    /** The song peek's title over its artist, beside the camera. */
    val PeekTitle = style(IslandSizing.PEEK_TITLE_SP.sp, FontWeight.Medium, lineHeight = IslandSizing.PEEK_TITLE_LINE_SP.sp)
    val PeekText = style(IslandSizing.PEEK_TEXT_SP.sp, color = SceneColors.InkSecondary, lineHeight = IslandSizing.PEEK_TEXT_LINE_SP.sp)

    /** The large clock of a timer card. */
    val Hero = style(36.sp, lineHeight = 40.sp, align = TextAlign.End, family = Display)
}

/**
 * Text that is decoration as far as accessibility goes: the body announces the whole activity as
 * one element, so the individual lines must not be read a second time.
 */
@Composable
internal fun SceneText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    BasicText(
        text = text,
        modifier = modifier.clearAndSetSemantics { },
        style = style,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        softWrap = maxLines > 1,
    )
}

/** Lays [text] out in [maxWidth] pixels and [maxLines] lines, moving a cut inside a word back to the space before it. */
internal fun measureAtWords(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    maxLines: Int,
    maxWidth: Int,
    minKept: Float = MIN_LINE_KEPT,
): TextLayoutResult {
    fun measure(string: String) = measurer.measure(
        text = string,
        style = style,
        overflow = TextOverflow.Ellipsis,
        softWrap = maxLines > 1,
        maxLines = maxLines,
        constraints = Constraints(maxWidth = maxWidth),
    )
    val whole = measure(text)
    val last = whole.lineCount - 1
    if (last < 0 || !whole.isLineEllipsized(last)) return whole
    val trimmed = trimToWord(text, whole.getLineStart(last), whole.getLineEnd(last, visibleEnd = true), minKept) ?: return whole
    val again = measure(trimmed)
    // The shorter text must be the whole of what shows now, or the cut would be marked twice.
    return if (again.lineCount > 0 && !again.isLineEllipsized(again.lineCount - 1)) again else whole
}

/** A cut this far back would throw away too much of the line for the sake of a whole word. */
internal const val MIN_LINE_KEPT = 0.5f

/**
 * The same for a title, which is mostly a name: "Alexandria Montgo…" says more than
 * "Alexandria…" beside a stretch of empty card, so a whole word is only given up when little
 * of the line goes with it.
 */
internal const val MIN_TITLE_KEPT = 0.75f

/** Where a line may be cut: at a space, and after the hyphen or the slash that joins two words. */
private fun joinsWords(char: Char): Boolean = char.isWhitespace() || char in "-\u2010\u2013\u2014/"

/**
 * [text] cut at the last space or hyphen before [cut], with an ellipsis, where [cut] is the
 * place a line that starts at [lineStart] ran out of room: "Alexandria Montgomery…" and never
 * "Alexandria Montgomery-Whit…". Null when the cut already falls between two words, or when
 * the line is one long word and has no better place to cut.
 */
internal fun trimToWord(text: String, lineStart: Int, cut: Int, minKept: Float = MIN_LINE_KEPT): String? {
    if (cut <= lineStart || cut >= text.length) return null
    if (text[cut].isWhitespace() || text[cut - 1].isWhitespace()) return null
    // A cut right after a hyphen gives the hyphen up: "Montgomery\u2026" and not "Montgomery-\u2026".
    var space = cut - 1
    while (space > lineStart && !joinsWords(text[space])) space--
    if (space <= lineStart || space - lineStart < (cut - lineStart) * minKept) return null
    val kept = text.substring(0, space).trimEnd { it.isWhitespace() || it in ",;:.\u2010\u2013\u2014-/" }
    if (kept.length <= lineStart) return null
    return "$kept\u2026"
}

/** What a [FadingText] shows, and what it showed before while that still fades. */
private class FadeState {
    var text: String? = null
    var layout by mutableStateOf<TextLayoutResult?>(null)
    var before by mutableStateOf<TextLayoutResult?>(null)
    val shown = Animatable(1f)
}

/**
 * Running text that is cut short between words, "save me a seat near the window if…" and never
 * "if y…", unless that would keep less than [minKept] of the line. It fades to a new value
 * instead of jumping, except with calm motion.
 */
@Composable
internal fun FadingText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    minKept: Float = MIN_LINE_KEPT,
) {
    val calm = LocalMotion.current.calm
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val state = remember { FadeState() }
    LaunchedEffect(text) {
        val changed = state.text != null && state.text != text
        state.text = text
        if (!changed || calm) return@LaunchedEffect
        state.shown.snapTo(0f)
        state.shown.animateTo(1f, tween(220))
        state.before = null
    }
    Layout(
        content = {},
        modifier = modifier
            .clearAndSetSemantics { }
            .drawBehind {
                val now = state.layout ?: return@drawBehind
                val before = state.before
                val part = if (before == null) 1f else state.shown.value
                if (before != null) drawText(before, alpha = 1f - part)
                drawText(now, alpha = part)
            },
    ) { _, constraints ->
        val result = measureAtWords(measurer, text, style, maxLines, constraints.maxWidth, minKept)
        val last = Snapshot.withoutReadObservation { state.layout }
        if (!calm && last != null && last.layoutInput.text.text != result.layoutInput.text.text) state.before = last
        state.layout = result
        layout(constraints.constrainWidth(result.size.width), constraints.constrainHeight(result.size.height)) { }
    }
}

/** How long one digit takes to roll to the next. */
internal const val ROLL_MS = 180

/** How a figure gets from the text it showed to the text it shows now. */
internal enum class RollKind { NONE, ROLL_UP, ROLL_DOWN, FADE }

/** The number a clock or a percentage stands for: seconds for "1:08:42", 54 for "54%". Null for anything else. */
internal fun figureValue(text: String): Long? {
    var total = 0L
    var part = 0L
    var digits = 0
    for (char in text) {
        when {
            char in '0'..'9' -> {
                part = part * 10 + (char - '0')
                if (++digits > 12) return null
            }
            char == ':' -> {
                total = (total + part) * 60
                part = 0
            }
            char == '%' -> Unit
            else -> return null
        }
    }
    return if (digits == 0) null else total + part
}

/**
 * How [from] becomes [to]. Digits roll when the figure moved by one step ("1:00" to "0:59",
 * "19%" to "20%") or when only one digit changed: up for a rising value, down for a falling
 * one. A jump ("12%" to "80%"), or anything that is not a figure, fades as a whole, because
 * several digits rolling at once to unrelated values is noise.
 */
internal fun rollKind(from: String, to: String): RollKind {
    if (from == to) return RollKind.NONE
    val before = figureValue(from) ?: return RollKind.FADE
    val after = figureValue(to) ?: return RollKind.FADE
    // Slots are counted from the right, so the seconds stay the seconds when the text gets shorter.
    var changed = 0
    for (offset in 1..maxOf(from.length, to.length)) {
        val old = from.getOrNull(from.length - offset)
        val new = to.getOrNull(to.length - offset)
        if (old == new) continue
        val oldDigit = old == null || old in '0'..'9'
        val newDigit = new == null || new in '0'..'9'
        if (!oldDigit || !newDigit) return RollKind.FADE
        changed++
    }
    return when {
        after == before -> RollKind.FADE
        changed > 1 && after - before != 1L && before - after != 1L -> RollKind.FADE
        after > before -> RollKind.ROLL_UP
        else -> RollKind.ROLL_DOWN
    }
}

/** Whether every digit of [text] got the same width in [layout], within a pixel. Without that, slots cannot roll. */
internal fun tabularDigits(layout: TextLayoutResult, text: String): Boolean {
    var narrow = Float.MAX_VALUE
    var wide = 0f
    for (i in text.indices) {
        if (text[i] !in '0'..'9' || i >= layout.layoutInput.text.length) continue
        val box = layout.getBoundingBox(i)
        narrow = min(narrow, box.width)
        wide = maxOf(wide, box.width)
    }
    return wide == 0f || wide - narrow <= 1f
}

/** What a [RollingText] shows and what it is moving away from. Plain fields: only [frame] redraws. */
private class RollState(var text: String) {
    var layout: TextLayoutResult? = null
    var fromText: String? = null
    var fromLayout: TextLayoutResult? = null
    var kind = RollKind.NONE
    var startNanos = -1L
    val frame = mutableLongStateOf(0L)

    /** Moved by every measurement, so a new colour or size is drawn even when no time passes. */
    val measured = mutableIntStateOf(0)

    fun settle() {
        fromText = null
        fromLayout = null
        kind = RollKind.NONE
        startNanos = -1L
    }
}

/**
 * A clock or a percentage whose digits roll: only the digit that changes slides out and the
 * new one slides in, up for a rising value and down for a falling one.
 *
 * It measures exactly as [SceneText] does with the same text and style, and at rest it draws
 * the same single line, so the room the geometry reserves fits either. Nothing moves the first
 * time it is shown, with calm motion, or in a face without tabular figures.
 */
@Composable
internal fun RollingText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    if (LocalMotion.current.calm) {
        SceneText(text, style, modifier)
        return
    }
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val state = remember { RollState(text) }
    if (state.text != text) {
        // A change in the middle of a roll starts from what was on its way in.
        state.kind = rollKind(state.text, text)
        state.fromText = state.text
        state.fromLayout = state.layout
        state.text = text
        state.startNanos = -1L
    }
    LaunchedEffect(text) {
        if (state.fromText == null) return@LaunchedEffect
        do {
            val done = withFrameNanos { now ->
                if (state.startNanos < 0L) state.startNanos = now
                state.frame.longValue = now
                now - state.startNanos >= ROLL_MS * 1_000_000L
            }
        } while (!done)
        state.settle()
        state.frame.longValue++
    }
    Layout(
        content = {},
        modifier = modifier
            .clearAndSetSemantics { }
            .drawBehind {
                val now = state.frame.longValue
                state.measured.intValue
                val to = state.layout ?: return@drawBehind
                val from = state.fromLayout
                val fromText = state.fromText
                if (from == null || fromText == null || state.kind == RollKind.NONE) {
                    drawText(to)
                    return@drawBehind
                }
                val linear = if (state.startNanos < 0L) 0f else ((now - state.startNanos) / (ROLL_MS * 1_000_000f)).coerceIn(0f, 1f)
                val p = FastOutSlowInEasing.transform(linear)
                // Both lines end at the same place, as the trailing value of a pill does.
                val shift = (to.size.width - from.size.width).toFloat()
                if (state.kind == RollKind.FADE || !tabularDigits(to, state.text) || !tabularDigits(from, fromText)) {
                    drawText(from, topLeft = Offset(shift, 0f), alpha = 1f - p)
                    drawText(to, alpha = p)
                    return@drawBehind
                }
                val toText = state.text
                val height = to.size.height.toFloat()
                val travel = height * 0.6f * if (state.kind == RollKind.ROLL_UP) 1f else -1f
                for (i in toText.indices) {
                    val old = fromText.getOrNull(fromText.length - (toText.length - i))
                    val box = to.getBoundingBox(i)
                    clipRect(box.left, 0f, box.right, height) {
                        if (old == toText[i]) {
                            drawText(to)
                        } else {
                            drawText(to, topLeft = Offset(0f, travel * (1f - p)), alpha = p)
                            if (old != null) drawText(from, topLeft = Offset(shift, -travel * p), alpha = 1f - p)
                        }
                    }
                }
            },
    ) { _, constraints ->
        // The same single line SceneText lays out: never wrapped, cut with an ellipsis.
        val result = measurer.measure(
            text = text,
            style = style,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            maxLines = 1,
            constraints = Constraints(maxWidth = constraints.maxWidth),
        )
        if (state.layout != result) {
            state.layout = result
            state.measured.intValue++
        }
        layout(
            constraints.constrainWidth(result.size.width),
            constraints.constrainHeight(result.size.height),
            mapOf(FirstBaseline to result.firstBaseline.roundToInt(), LastBaseline to result.lastBaseline.roundToInt()),
        ) { }
    }
}

/** Places the element at a layout rectangle given in display pixels. */
internal fun Modifier.placeAt(rect: RectPx, origin: Offset): Modifier = placeAt(origin) { rect }

/** The same for one that moves: [at] is read as it is laid out, so moving it composes nothing. */
internal fun Modifier.placeAt(origin: Offset, at: () -> RectPx): Modifier = layout { measurable, constraints ->
    val rect = at()
    val width = rect.width.roundToInt().coerceAtLeast(0)
    val height = rect.height.roundToInt().coerceAtLeast(0)
    val x = (rect.left - origin.x).roundToInt()
    val y = (rect.top - origin.y).roundToInt()
    val placeable = measurable.measure(Constraints.fixed(width, height))
    val parentWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else x + width
    val parentHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else y + height
    layout(parentWidth, parentHeight) { placeable.place(x, y) }
}

/**
 * Lays its child out at its natural size, then scales it down if the slot is smaller. The regions
 * beside a camera can be very narrow, and content must shrink rather than spill over the lens.
 */
@Composable
internal fun FitBox(
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier.clipToBounds()) { measurables, constraints ->
        val placeable = measurables.firstOrNull()?.measure(Constraints())
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        layout(width, height) {
            if (placeable == null || placeable.width == 0 || placeable.height == 0) return@layout
            val scale = min(1f, min(width / placeable.width.toFloat(), height / placeable.height.toFloat()))
            val scaled = IntSize((placeable.width * scale).roundToInt(), (placeable.height * scale).roundToInt())
            val position: IntOffset = alignment.align(scaled, IntSize(width, height), LayoutDirection.Ltr)
            placeable.placeWithLayer(position) {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
            }
        }
    }
}

/** m:ss below an hour, h:mm:ss above. */
internal fun formatClock(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0L)
    val hours = s / 3600
    val minutes = (s % 3600) / 60
    val seconds = s % 60
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}
