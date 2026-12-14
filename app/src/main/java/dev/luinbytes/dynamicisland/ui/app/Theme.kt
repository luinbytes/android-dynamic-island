package dev.luinbytes.dynamicisland.ui.app

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import kotlin.math.min
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The app is the dark room the Island sits in: true black, so on an OLED screen the pages and the
 * Island are the same material. Colour belongs to the phone preview's wallpaper; everything else
 * is ink, with one cool accent for the things that are on.
 */
object Ink {
    val Black = Color(0xFF000000)
    val Surface = Color(0xFF0F1115)
    val Raised = Color(0xFF191C23)
    val Line = Color(0xFF282C36)
    val Text = Color(0xFFF4F5F7)
    val Muted = Color(0xFF9CA2AE)
    val Tide = Color(0xFF9DB2FF)
    val OnTide = Color(0xFF0A1130)
    val Good = Color(0xFF6FE0A6)
    val Warn = Color(0xFFFFC46B)

    /** The dusk wallpaper behind the previewed Island, top to bottom. */
    val Dusk = listOf(Color(0xFF141A3C), Color(0xFF3A2F7A), Color(0xFF8A4F8F), Color(0xFFE0876A))
}

object Type {
    val Display = TextStyle(fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)
    val Headline = TextStyle(fontSize = 30.sp, lineHeight = 35.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp)
    val Section = TextStyle(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    val Row = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
    val Body = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal)
    val Small = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
    val Label = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)

    /** Countdowns: light, large and tabular so digits do not shift as they change. */
    val Numerals = TextStyle(
        fontSize = 52.sp,
        lineHeight = 56.sp,
        fontWeight = FontWeight.Light,
        letterSpacing = (-1.5).sp,
        fontFeatureSettings = "tnum",
    )
}

private val Scheme = darkColorScheme(
    primary = Ink.Tide,
    onPrimary = Ink.OnTide,
    secondary = Ink.Tide,
    onSecondary = Ink.OnTide,
    background = Ink.Black,
    onBackground = Ink.Text,
    surface = Ink.Black,
    onSurface = Ink.Text,
    surfaceVariant = Ink.Raised,
    onSurfaceVariant = Ink.Muted,
    surfaceContainer = Ink.Surface,
    surfaceContainerHigh = Ink.Raised,
    surfaceContainerHighest = Ink.Raised,
    outline = Ink.Line,
    outlineVariant = Ink.Line,
    inverseSurface = Ink.Text,
    inverseOnSurface = Ink.Black,
    inversePrimary = Ink.OnTide,
    error = Ink.Warn,
    onError = Ink.Black,
)

private val AppTypography = Typography(
    displaySmall = Type.Display,
    headlineMedium = Type.Headline,
    titleLarge = Type.Section,
    titleMedium = Type.Row,
    bodyLarge = Type.Body,
    bodyMedium = Type.Small,
    labelLarge = Type.Label,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(34.dp),
)

@Composable
fun IslandTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = AppTypography, shapes = AppShapes) {
        CompositionLocalProvider(LocalContentColor provides Ink.Text, content = content)
    }
}

/**
 * A size for type that is already very large or must stay on one line. It follows the user's font
 * scale up to [maxScale] and then stops, so big numerals grow without running off the screen.
 */
@Composable
fun cappedSp(base: Float, maxScale: Float = 1.3f): TextUnit {
    val fontScale = LocalDensity.current.fontScale
    return (base * min(fontScale, maxScale) / fontScale).sp
}
