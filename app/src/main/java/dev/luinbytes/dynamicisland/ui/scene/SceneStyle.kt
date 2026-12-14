package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.min
import kotlin.math.roundToInt

/** True when the user asked for calmer motion: no overshoot, no blur, no bouncing bars. */
internal val LocalReduceMotion = staticCompositionLocalOf { false }

internal object SceneColors {
    val Ink = Color.White
    val InkSecondary = Color.White.copy(alpha = 0.6f)
    val InkTertiary = Color.White.copy(alpha = 0.5f)
    val Fill = Color.White.copy(alpha = 0.14f)
    val FillPressed = Color.White.copy(alpha = 0.24f)
    val Track = Color.White.copy(alpha = 0.2f)
    val Keyline = Color.White.copy(alpha = 0.1f)
    val Positive = Color(IslandPalette.CALL)
    val Destructive = Color(IslandPalette.DANGER)
}

internal object SceneType {
    /** Tabular figures everywhere, so a ticking clock never changes the width of its line. */
    fun style(
        size: TextUnit,
        weight: FontWeight = FontWeight.Normal,
        color: Color = SceneColors.Ink,
        lineHeight: TextUnit = size * 1.25f,
        letterSpacing: TextUnit = TextUnit.Unspecified,
        align: TextAlign = TextAlign.Start,
    ) = TextStyle(
        color = color,
        fontSize = size,
        fontWeight = weight,
        fontFamily = FontFamily.Default,
        fontFeatureSettings = "tnum",
        letterSpacing = letterSpacing,
        lineHeight = lineHeight,
        textAlign = align,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

    val Title = style(16.sp, FontWeight.SemiBold)
    val TitleSmall = style(15.sp, FontWeight.SemiBold)
    val Body = style(13.sp, color = SceneColors.InkSecondary)
    val Caption = style(11.sp, FontWeight.Medium, SceneColors.InkSecondary)
    val Overline = style(11.sp, FontWeight.SemiBold, SceneColors.InkTertiary, letterSpacing = 0.8.sp)
    val Button = style(14.sp, FontWeight.SemiBold)
    val Compact = style(13.sp, FontWeight.SemiBold)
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

/** Text that fades to its new value instead of jumping, for a track or status that changes. */
@Composable
internal fun FadingText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    if (LocalReduceMotion.current) {
        SceneText(text, style, modifier, maxLines)
    } else {
        Crossfade(targetState = text, modifier = modifier, animationSpec = tween(220), label = "text") {
            SceneText(it, style, maxLines = maxLines)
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
