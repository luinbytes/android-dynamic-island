package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandGlyph

/**
 * The Island's own icon set: a 24 unit grid, 2 unit round strokes for outlines and solid shapes
 * for anything that is pressed (transport controls, call buttons). Drawn in code so the app ships
 * no icon dependency. Colour comes from the tint applied when a glyph is drawn.
 */
internal object SceneGlyphs {
    private val cache = arrayOfNulls<ImageVector>(IslandGlyph.entries.size)

    fun vector(glyph: IslandGlyph): ImageVector =
        cache[glyph.ordinal] ?: build(glyph).also { cache[glyph.ordinal] = it }

    private val ink = SolidColor(Color.White)

    private fun ImageVector.Builder.stroke(width: Float = 2f, block: PathBuilder.() -> Unit) = path(
        stroke = ink,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )

    /** A solid shape. The matching round stroke softens its corners to the outline style. */
    private fun ImageVector.Builder.solid(soften: Float = 0f, block: PathBuilder.() -> Unit) = path(
        fill = ink,
        stroke = if (soften > 0f) ink else null,
        strokeLineWidth = soften,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )

    private fun PathBuilder.line(x1: Float, y1: Float, x2: Float, y2: Float) {
        moveTo(x1, y1)
        lineTo(x2, y2)
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, true, true, cx + r, cy)
        arcTo(r, r, 0f, true, true, cx - r, cy)
        close()
    }

    private fun PathBuilder.roundRect(l: Float, t: Float, r: Float, b: Float, radius: Float) {
        moveTo(l + radius, t)
        lineTo(r - radius, t)
        arcTo(radius, radius, 0f, false, true, r, t + radius)
        lineTo(r, b - radius)
        arcTo(radius, radius, 0f, false, true, r - radius, b)
        lineTo(l + radius, b)
        arcTo(radius, radius, 0f, false, true, l, b - radius)
        lineTo(l, t + radius)
        arcTo(radius, radius, 0f, false, true, l + radius, t)
        close()
    }

    /** A telephone handset lying flat, earpiece and mouthpiece pointing down. */
    private fun PathBuilder.handset() {
        moveTo(3f, 13.2f)
        curveTo(3f, 10f, 7f, 8f, 12f, 8f)
        curveTo(17f, 8f, 21f, 10f, 21f, 13.2f)
        lineTo(21f, 14.6f)
        curveTo(21f, 15.4f, 20.4f, 16f, 19.6f, 16f)
        lineTo(17.4f, 16f)
        curveTo(16.6f, 16f, 16f, 15.4f, 16f, 14.6f)
        lineTo(16f, 13.2f)
        curveTo(16f, 12.5f, 14.2f, 12f, 12f, 12f)
        curveTo(9.8f, 12f, 8f, 12.5f, 8f, 13.2f)
        lineTo(8f, 14.6f)
        curveTo(8f, 15.4f, 7.4f, 16f, 6.6f, 16f)
        lineTo(4.4f, 16f)
        curveTo(3.6f, 16f, 3f, 15.4f, 3f, 14.6f)
        close()
    }

    private fun PathBuilder.bell() {
        moveTo(12f, 4.5f)
        curveTo(8.7f, 4.5f, 6.5f, 7f, 6.5f, 10.5f)
        lineTo(6.5f, 14.5f)
        lineTo(4.8f, 17.5f)
        lineTo(19.2f, 17.5f)
        lineTo(17.5f, 14.5f)
        lineTo(17.5f, 10.5f)
        curveTo(17.5f, 7f, 15.3f, 4.5f, 12f, 4.5f)
        close()
        line(12f, 2.8f, 12f, 4.5f)
        moveTo(10f, 20.4f)
        curveTo(10.4f, 21.3f, 11.1f, 21.7f, 12f, 21.7f)
        curveTo(12.9f, 21.7f, 13.6f, 21.3f, 14f, 20.4f)
    }

    /** A microphone on its stand. */
    private fun PathBuilder.microphone() {
        roundRect(9f, 3.2f, 15f, 13.6f, 3f)
        moveTo(5.8f, 11.4f)
        arcTo(6.2f, 6.2f, 0f, false, false, 18.2f, 11.4f)
        line(12f, 17.6f, 12f, 20.6f)
        line(9f, 20.6f, 15f, 20.6f)
    }

    /** The body of a loudspeaker, as in the SPEAKER glyph, moved [dx] to the right. */
    private fun PathBuilder.speakerCone(dx: Float) {
        moveTo(3.8f + dx, 9.6f)
        lineTo(7.4f + dx, 9.6f)
        lineTo(11.8f + dx, 5.6f)
        lineTo(11.8f + dx, 18.4f)
        lineTo(7.4f + dx, 14.4f)
        lineTo(3.8f + dx, 14.4f)
        close()
    }

    private fun ImageVector.Builder.battery(fillRight: Float) {
        stroke {
            roundRect(2.5f, 7.5f, 19f, 16.5f, 2.6f)
            line(21.6f, 10.6f, 21.6f, 13.4f)
        }
        solid { roundRect(5f, 10f, fillRight, 14f, 0.9f) }
    }

    private fun build(glyph: IslandGlyph): ImageVector {
        val b = ImageVector.Builder(
            name = glyph.name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        when (glyph) {
            IslandGlyph.APP -> {
                b.stroke { roundRect(4.5f, 4.5f, 19.5f, 19.5f, 4.6f) }
                b.solid { circle(12f, 12f, 2.8f) }
            }

            IslandGlyph.TIMER -> b.stroke {
                circle(12f, 13.8f, 7.4f)
                line(9.6f, 2.6f, 14.4f, 2.6f)
                line(12f, 2.6f, 12f, 6.4f)
                line(12f, 13.8f, 12f, 9.8f)
                line(18.3f, 6.6f, 19.5f, 7.8f)
            }

            IslandGlyph.MUSIC -> {
                b.solid {
                    circle(7.4f, 17.6f, 2.7f)
                    circle(16.4f, 15.6f, 2.7f)
                }
                b.stroke {
                    moveTo(9.1f, 17.6f)
                    lineTo(9.1f, 6.4f)
                    lineTo(18.1f, 4.4f)
                    lineTo(18.1f, 15.6f)
                }
            }

            IslandGlyph.PLAY -> b.solid(soften = 2.4f) {
                moveTo(8.8f, 6.4f)
                lineTo(17.8f, 12f)
                lineTo(8.8f, 17.6f)
                close()
            }

            IslandGlyph.PAUSE -> b.solid {
                roundRect(6.2f, 5.4f, 10.2f, 18.6f, 1.5f)
                roundRect(13.8f, 5.4f, 17.8f, 18.6f, 1.5f)
            }

            IslandGlyph.NEXT -> {
                b.solid(soften = 2.2f) {
                    moveTo(5.6f, 7.2f)
                    lineTo(13.4f, 12f)
                    lineTo(5.6f, 16.8f)
                    close()
                }
                b.stroke(2.4f) { line(18f, 6.6f, 18f, 17.4f) }
            }

            IslandGlyph.PREVIOUS -> {
                b.solid(soften = 2.2f) {
                    moveTo(18.4f, 7.2f)
                    lineTo(10.6f, 12f)
                    lineTo(18.4f, 16.8f)
                    close()
                }
                b.stroke(2.4f) { line(6f, 6.6f, 6f, 17.4f) }
            }

            IslandGlyph.PHONE -> b.group(rotate = -135f, pivotX = 12f, pivotY = 12f) { solid { handset() } }

            IslandGlyph.PHONE_END -> b.solid { handset() }

            IslandGlyph.BOLT -> b.solid(soften = 1.6f) {
                moveTo(13.2f, 3.4f)
                lineTo(6.2f, 13.3f)
                lineTo(11.2f, 13.3f)
                lineTo(10.8f, 20.6f)
                lineTo(17.8f, 10.7f)
                lineTo(12.8f, 10.7f)
                close()
            }

            IslandGlyph.BATTERY_LOW -> b.battery(fillRight = 8.2f)

            IslandGlyph.BATTERY_FULL -> b.battery(fillRight = 16.5f)

            IslandGlyph.FLASHLIGHT -> {
                b.stroke {
                    moveTo(8f, 3.5f)
                    lineTo(16f, 3.5f)
                    lineTo(16f, 7f)
                    lineTo(14.2f, 10f)
                    lineTo(14.2f, 19.3f)
                    arcTo(1.2f, 1.2f, 0f, false, true, 13f, 20.5f)
                    lineTo(11f, 20.5f)
                    arcTo(1.2f, 1.2f, 0f, false, true, 9.8f, 19.3f)
                    lineTo(9.8f, 10f)
                    lineTo(8f, 7f)
                    close()
                    line(8f, 7f, 16f, 7f)
                }
                b.solid { circle(12f, 13.6f, 1.2f) }
            }

            IslandGlyph.BELL -> b.stroke { bell() }

            IslandGlyph.BELL_OFF -> b.stroke {
                bell()
                line(4.2f, 3.6f, 19.8f, 20.4f)
            }

            IslandGlyph.VIBRATE -> b.stroke {
                roundRect(8f, 4f, 16f, 20f, 2.2f)
                line(4.8f, 9f, 4.8f, 15f)
                line(19.2f, 9f, 19.2f, 15f)
                line(1.9f, 10.6f, 1.9f, 13.4f)
                line(22.1f, 10.6f, 22.1f, 13.4f)
            }

            IslandGlyph.HEADPHONES -> b.stroke {
                moveTo(4.6f, 14.2f)
                lineTo(4.6f, 12.4f)
                arcTo(7.4f, 7.4f, 0f, false, true, 19.4f, 12.4f)
                lineTo(19.4f, 14.2f)
                roundRect(3.6f, 13.6f, 7.8f, 19.8f, 1.9f)
                roundRect(16.2f, 13.6f, 20.4f, 19.8f, 1.9f)
            }

            IslandGlyph.SPEAKER -> b.stroke {
                moveTo(3.8f, 9.6f)
                lineTo(7.4f, 9.6f)
                lineTo(11.8f, 5.6f)
                lineTo(11.8f, 18.4f)
                lineTo(7.4f, 14.4f)
                lineTo(3.8f, 14.4f)
                close()
                moveTo(15.4f, 9f)
                curveTo(16.8f, 10.7f, 16.8f, 13.3f, 15.4f, 15f)
                moveTo(18f, 6.4f)
                curveTo(20.7f, 9.6f, 20.7f, 14.4f, 18f, 17.6f)
            }

            IslandGlyph.NAVIGATION -> b.solid(soften = 1.8f) {
                moveTo(12f, 4f)
                lineTo(18.6f, 19f)
                lineTo(12f, 15.8f)
                lineTo(5.4f, 19f)
                close()
            }

            IslandGlyph.DOWNLOAD -> b.stroke {
                line(12f, 4f, 12f, 15f)
                moveTo(7.4f, 10.5f)
                lineTo(12f, 15f)
                lineTo(16.6f, 10.5f)
                line(5f, 19.6f, 19f, 19.6f)
            }

            IslandGlyph.MOON -> b.stroke {
                moveTo(19.5f, 14.2f)
                arcTo(8f, 8f, 0f, true, true, 9.8f, 4.5f)
                arcTo(7.5f, 7.5f, 0f, false, false, 19.5f, 14.2f)
                close()
            }

            IslandGlyph.AIRPLANE -> b.group(rotate = 45f, pivotX = 12f, pivotY = 12f) {
                solid(soften = 1f) {
                    moveTo(12f, 2.8f)
                    curveTo(12.9f, 2.8f, 13.4f, 3.9f, 13.4f, 5.2f)
                    lineTo(13.4f, 9.2f)
                    lineTo(20.6f, 13.6f)
                    lineTo(20.6f, 15.4f)
                    lineTo(13.4f, 13.3f)
                    lineTo(13.4f, 17.6f)
                    lineTo(15.8f, 19.5f)
                    lineTo(15.8f, 20.9f)
                    lineTo(12f, 19.9f)
                    lineTo(8.2f, 20.9f)
                    lineTo(8.2f, 19.5f)
                    lineTo(10.6f, 17.6f)
                    lineTo(10.6f, 13.3f)
                    lineTo(3.4f, 15.4f)
                    lineTo(3.4f, 13.6f)
                    lineTo(10.6f, 9.2f)
                    lineTo(10.6f, 5.2f)
                    curveTo(10.6f, 3.9f, 11.1f, 2.8f, 12f, 2.8f)
                    close()
                }
            }

            IslandGlyph.CLOSE -> b.stroke(2.2f) {
                line(6.6f, 6.6f, 17.4f, 17.4f)
                line(17.4f, 6.6f, 6.6f, 17.4f)
            }

            IslandGlyph.CHECK -> b.stroke(2.2f) {
                moveTo(5.4f, 12.6f)
                lineTo(10f, 17.2f)
                lineTo(18.6f, 7.4f)
            }

            IslandGlyph.MESSAGE -> b.stroke {
                moveTo(6.5f, 4.5f)
                lineTo(17.5f, 4.5f)
                arcTo(3f, 3f, 0f, false, true, 20.5f, 7.5f)
                lineTo(20.5f, 13.5f)
                arcTo(3f, 3f, 0f, false, true, 17.5f, 16.5f)
                lineTo(11.2f, 16.5f)
                lineTo(7.2f, 20f)
                lineTo(7.2f, 16.5f)
                lineTo(6.5f, 16.5f)
                arcTo(3f, 3f, 0f, false, true, 3.5f, 13.5f)
                lineTo(3.5f, 7.5f)
                arcTo(3f, 3f, 0f, false, true, 6.5f, 4.5f)
                close()
            }

            IslandGlyph.REPLAY -> b.stroke {
                moveTo(5f, 5.4f)
                lineTo(5f, 10f)
                lineTo(9.6f, 10f)
                moveTo(5f, 10f)
                arcTo(7.5f, 7.5f, 0f, true, true, 7.2f, 18.2f)
            }

            IslandGlyph.OPEN -> b.stroke {
                moveTo(13.4f, 4.8f)
                lineTo(19.2f, 4.8f)
                lineTo(19.2f, 10.6f)
                line(19.2f, 4.8f, 11.4f, 12.6f)
                moveTo(10f, 6.6f)
                lineTo(7.2f, 6.6f)
                arcTo(2.2f, 2.2f, 0f, false, false, 5f, 8.8f)
                lineTo(5f, 16.8f)
                arcTo(2.2f, 2.2f, 0f, false, false, 7.2f, 19f)
                lineTo(15.2f, 19f)
                arcTo(2.2f, 2.2f, 0f, false, false, 17.4f, 16.8f)
                lineTo(17.4f, 14f)
            }

            IslandGlyph.LOCK -> {
                b.stroke {
                    roundRect(5.6f, 10.4f, 18.4f, 20f, 2.4f)
                    moveTo(8.4f, 10.4f)
                    lineTo(8.4f, 7.8f)
                    arcTo(3.6f, 3.6f, 0f, false, true, 15.6f, 7.8f)
                    lineTo(15.6f, 10.4f)
                }
                b.solid { circle(12f, 15.2f, 1.3f) }
            }

            IslandGlyph.REPLY -> b.stroke {
                moveTo(9.6f, 5.6f)
                lineTo(4.4f, 10.8f)
                lineTo(9.6f, 16f)
                moveTo(4.4f, 10.8f)
                lineTo(12.6f, 10.8f)
                curveTo(16.8f, 10.8f, 19.6f, 13.6f, 19.6f, 18.6f)
            }

            IslandGlyph.SEND -> b.solid(soften = 1.8f) {
                moveTo(4.8f, 5.2f)
                lineTo(19.6f, 12f)
                lineTo(4.8f, 18.8f)
                lineTo(7.6f, 12f)
                close()
            }

            IslandGlyph.ARCHIVE -> b.stroke {
                roundRect(3.6f, 4.6f, 20.4f, 9f, 1.6f)
                moveTo(5.2f, 9f)
                lineTo(5.2f, 17.6f)
                arcTo(2f, 2f, 0f, false, false, 7.2f, 19.6f)
                lineTo(16.8f, 19.6f)
                arcTo(2f, 2f, 0f, false, false, 18.8f, 17.6f)
                lineTo(18.8f, 9f)
                line(10f, 13f, 14f, 13f)
            }

            IslandGlyph.TRASH -> b.stroke {
                line(4.4f, 6.8f, 19.6f, 6.8f)
                moveTo(9.4f, 6.8f)
                lineTo(9.4f, 4.4f)
                lineTo(14.6f, 4.4f)
                lineTo(14.6f, 6.8f)
                moveTo(6.4f, 6.8f)
                lineTo(7.2f, 18f)
                arcTo(2f, 2f, 0f, false, false, 9.2f, 19.8f)
                lineTo(14.8f, 19.8f)
                arcTo(2f, 2f, 0f, false, false, 16.8f, 18f)
                lineTo(17.6f, 6.8f)
                line(10.2f, 10.6f, 10.2f, 16f)
                line(13.8f, 10.6f, 13.8f, 16f)
            }

            IslandGlyph.MIC_OFF -> b.stroke {
                microphone()
                line(4.2f, 3.6f, 19.8f, 20.4f)
            }

            IslandGlyph.KEYPAD -> b.solid {
                for (y in listOf(5.4f, 10.4f, 15.4f)) {
                    for (x in listOf(6.4f, 12f, 17.6f)) circle(x, y, 1.5f)
                }
                circle(12f, 20.2f, 1.5f)
            }

            IslandGlyph.VIDEO -> b.stroke {
                roundRect(3f, 6.6f, 15f, 17.4f, 2.4f)
                moveTo(15f, 11f)
                lineTo(20.6f, 7.8f)
                lineTo(20.6f, 16.2f)
                lineTo(15f, 13f)
            }

            IslandGlyph.SNOOZE -> b.stroke {
                circle(12f, 13.4f, 7.2f)
                moveTo(9.4f, 10.8f)
                lineTo(14.6f, 10.8f)
                lineTo(9.4f, 16f)
                lineTo(14.6f, 16f)
                line(4.2f, 5.8f, 6.8f, 3.6f)
                line(19.8f, 5.8f, 17.2f, 3.6f)
            }

            IslandGlyph.CAST -> {
                b.stroke {
                    moveTo(3.6f, 8.4f)
                    lineTo(3.6f, 7.2f)
                    arcTo(2.2f, 2.2f, 0f, false, true, 5.8f, 5f)
                    lineTo(18.2f, 5f)
                    arcTo(2.2f, 2.2f, 0f, false, true, 20.4f, 7.2f)
                    lineTo(20.4f, 16.8f)
                    arcTo(2.2f, 2.2f, 0f, false, true, 18.2f, 19f)
                    lineTo(14.4f, 19f)
                    moveTo(3.6f, 11.8f)
                    arcTo(7.2f, 7.2f, 0f, false, true, 10.8f, 19f)
                    moveTo(3.6f, 15.4f)
                    arcTo(3.6f, 3.6f, 0f, false, true, 7.2f, 19f)
                }
                b.solid { circle(4f, 18.6f, 1.1f) }
            }

            // This phone as a place for sound to play: the handset itself, not a loudspeaker.
            IslandGlyph.PHONE_SPEAKER -> b.stroke {
                roundRect(6.8f, 2.8f, 17.2f, 21.2f, 2.6f)
                line(10.6f, 17.8f, 13.4f, 17.8f)
            }

            IslandGlyph.VOLUME_LOW -> b.stroke {
                speakerCone(dx = 3.2f)
                moveTo(18.6f, 9f)
                curveTo(20f, 10.7f, 20f, 13.3f, 18.6f, 15f)
            }

            IslandGlyph.VOLUME_HIGH -> b.stroke {
                speakerCone(dx = 0f)
                moveTo(15.4f, 9f)
                curveTo(16.8f, 10.7f, 16.8f, 13.3f, 15.4f, 15f)
                moveTo(18f, 6.4f)
                curveTo(20.7f, 9.6f, 20.7f, 14.4f, 18f, 17.6f)
            }

            IslandGlyph.REWIND -> b.solid(soften = 2.2f) {
                moveTo(11.4f, 7.2f)
                lineTo(4f, 12f)
                lineTo(11.4f, 16.8f)
                close()
                moveTo(20f, 7.2f)
                lineTo(12.6f, 12f)
                lineTo(20f, 16.8f)
                close()
            }

            IslandGlyph.FAST_FORWARD -> b.solid(soften = 2.2f) {
                moveTo(4f, 7.2f)
                lineTo(11.4f, 12f)
                lineTo(4f, 16.8f)
                close()
                moveTo(12.6f, 7.2f)
                lineTo(20f, 12f)
                lineTo(12.6f, 16.8f)
                close()
            }

            IslandGlyph.BATTERY_SAVER -> b.stroke {
                roundRect(2.5f, 7.5f, 19f, 16.5f, 2.6f)
                line(21.6f, 10.6f, 21.6f, 13.4f)
                line(8.4f, 12f, 13.1f, 12f)
                line(10.75f, 9.9f, 10.75f, 14.1f)
            }

            IslandGlyph.WIFI -> {
                b.stroke {
                    moveTo(3f, 9.6f)
                    curveTo(8.2f, 4.8f, 15.8f, 4.8f, 21f, 9.6f)
                    moveTo(6.2f, 13.2f)
                    curveTo(9.6f, 10.1f, 14.4f, 10.1f, 17.8f, 13.2f)
                    moveTo(9.3f, 16.6f)
                    curveTo(10.9f, 15.2f, 13.1f, 15.2f, 14.7f, 16.6f)
                }
                b.solid { circle(12f, 19.6f, 1.3f) }
            }

            IslandGlyph.BLUETOOTH -> b.stroke {
                moveTo(7f, 7.6f)
                lineTo(16.6f, 16.2f)
                lineTo(12f, 20.6f)
                lineTo(12f, 3.4f)
                lineTo(16.6f, 7.8f)
                lineTo(7f, 16.4f)
            }

            IslandGlyph.RECORD -> {
                b.stroke { circle(12f, 12f, 8.2f) }
                b.solid { circle(12f, 12f, 4.4f) }
            }

            IslandGlyph.COPY -> b.stroke {
                roundRect(9f, 9f, 19.5f, 19.5f, 2.4f)
                moveTo(15f, 9f)
                lineTo(15f, 6.9f)
                arcTo(2.4f, 2.4f, 0f, false, false, 12.6f, 4.5f)
                lineTo(6.9f, 4.5f)
                arcTo(2.4f, 2.4f, 0f, false, false, 4.5f, 6.9f)
                lineTo(4.5f, 12.6f)
                arcTo(2.4f, 2.4f, 0f, false, false, 6.9f, 15f)
                lineTo(9f, 15f)
            }

            IslandGlyph.CALENDAR -> b.stroke {
                roundRect(3f, 5f, 21f, 21f, 3f)
                line(3f, 10f, 21f, 10f)
                line(8f, 3f, 8f, 7f)
                line(16f, 3f, 16f, 7f)
            }
            // The corners of the screen being taken, around the screen.
            IslandGlyph.SCREENSHOT -> b.stroke {
                line(5f, 8f, 5f, 3.5f)
                lineTo(9.5f, 3.5f)
                line(14.5f, 3.5f, 19f, 3.5f)
                lineTo(19f, 8f)
                line(19f, 16f, 19f, 20.5f)
                lineTo(14.5f, 20.5f)
                line(9.5f, 20.5f, 5f, 20.5f)
                lineTo(5f, 16f)
                roundRect(9f, 8f, 15f, 16f, 1.6f)
            }

            IslandGlyph.SMARTPHONE -> b.stroke {
                roundRect(7f, 2f, 17f, 22f, 2f)
                line(11f, 18f, 13f, 18f)
            }
            // The sign that says no entry, as the phone's own switch has it.
            IslandGlyph.DO_NOT_DISTURB -> b.stroke {
                moveTo(3f, 12f)
                arcTo(9f, 9f, 0f, true, true, 21f, 12f)
                arcTo(9f, 9f, 0f, true, true, 3f, 12f)
                close()
                line(8f, 12f, 16f, 12f)
            }
        }
        return b.build()
    }
}
