package dev.luinbytes.dynamicisland.ui.scene

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.min
import kotlin.math.roundToInt

/** True when the user asked for calmer motion: no overshoot, no blur, no bouncing bars. */
internal val LocalReduceMotion = staticCompositionLocalOf { false }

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

/**
 * Running text that is cut short between words: "save me a seat near the window if…" and
 * never "if y…". It is measured once, and a second time only when it does not fit.
 */
@Composable
internal fun WordText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val laidOut = remember { mutableStateOf<TextLayoutResult?>(null) }
    Layout(
        content = {},
        modifier = modifier
            .clearAndSetSemantics { }
            .drawBehind { laidOut.value?.let { drawText(it) } },
    ) { _, constraints ->
        val result = measureAtWords(measurer, text, style, maxLines, constraints.maxWidth)
        laidOut.value = result
        layout(constraints.constrainWidth(result.size.width), constraints.constrainHeight(result.size.height)) { }
    }
}

/** Lays [text] out in [maxWidth] pixels and [maxLines] lines, moving a cut inside a word back to the space before it. */
internal fun measureAtWords(measurer: TextMeasurer, text: String, style: TextStyle, maxLines: Int, maxWidth: Int): TextLayoutResult {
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
    val trimmed = trimToWord(text, whole.getLineStart(last), whole.getLineEnd(last, visibleEnd = true)) ?: return whole
    val again = measure(trimmed)
    // The shorter text must be the whole of what shows now, or the cut would be marked twice.
    return if (again.lineCount > 0 && !again.isLineEllipsized(again.lineCount - 1)) again else whole
}

/** A cut this far back would throw away too much of the line for the sake of a whole word. */
private const val MIN_LINE_KEPT = 0.5f

/** Where a line may be cut: at a space, and after the hyphen or the slash that joins two words. */
private fun joinsWords(char: Char): Boolean = char.isWhitespace() || char in "-\u2010\u2013\u2014/"

/**
 * [text] cut at the last space or hyphen before [cut], with an ellipsis, where [cut] is the
 * place a line that starts at [lineStart] ran out of room: "Alexandria Montgomery…" and never
 * "Alexandria Montgomery-Whit…". Null when the cut already falls between two words, or when
 * the line is one long word and has no better place to cut.
 */
internal fun trimToWord(text: String, lineStart: Int, cut: Int): String? {
    if (cut <= lineStart || cut >= text.length) return null
    if (text[cut].isWhitespace() || text[cut - 1].isWhitespace()) return null
    // A cut right after a hyphen gives the hyphen up: "Montgomery\u2026" and not "Montgomery-\u2026".
    var space = cut - 1
    while (space > lineStart && !joinsWords(text[space])) space--
    if (space <= lineStart || space - lineStart < (cut - lineStart) * MIN_LINE_KEPT) return null
    val kept = text.substring(0, space).trimEnd { it.isWhitespace() || it in ",;:.\u2010\u2013\u2014-/" }
    if (kept.length <= lineStart) return null
    return "$kept\u2026"
}

/**
 * Text that fades to its new value instead of jumping, for a track or status that changes.
 * With [words] it is running text, cut short between words and not inside one.
 */
@Composable
internal fun FadingText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    words: Boolean = false,
) {
    if (LocalReduceMotion.current) {
        if (words) WordText(text, style, modifier, maxLines) else SceneText(text, style, modifier, maxLines)
    } else {
        Crossfade(targetState = text, modifier = modifier, animationSpec = tween(220), label = "text") {
            if (words) WordText(it, style, maxLines = maxLines) else SceneText(it, style, maxLines = maxLines)
        }
    }
}

/** Places the element at a layout rectangle given in display pixels. */
internal fun Modifier.placeAt(rect: RectPx, origin: Offset): Modifier = layout { measurable, constraints ->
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
