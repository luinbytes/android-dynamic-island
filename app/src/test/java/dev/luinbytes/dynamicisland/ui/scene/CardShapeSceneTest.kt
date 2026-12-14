package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.PlatformTextWidth
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the card shape rules look like once they are drawn: the rim, the text, the small controls. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class CardShapeSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.pixel9ProXl)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var settings by mutableStateOf(IslandSettings())
    private var generation by mutableStateOf(0)

    private val testPopUp: IslandSnapshot
        get() = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandSamples.testPopUp())

    private fun start(initial: IslandSnapshot, on: DisplaySpec, with: IslandSettings = IslandSettings()) {
        compose.mainClock.autoAdvance = false
        display = on
        snapshot = initial
        settings = with
        compose.setContent {
            key(generation) { SceneFrame(display, snapshot, settings, RecordingActions(), backdrop = false) }
        }
        rest()
    }

    private fun show(next: IslandSnapshot, on: DisplaySpec = display, with: IslandSettings = settings) {
        display = on
        snapshot = next
        settings = with
        generation++
        rest()
    }

    private fun rest(millis: Long = 2_400L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    private fun capture(): Bitmap {
        val width = display.widthPx
        val height = topAreaHeight(display)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, width, height), bitmap, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        return bitmap
    }

    /** How far the most coloured pixel of the body's edge is from grey, along its straight left side. */
    private fun rimColour(bitmap: Bitmap): Int {
        val pill = IslandLayouts.target(snapshot, display, settings).pill
        var most = 0
        val y = pill.centerY.roundToInt()
        for (x in (pill.left - 12f).roundToInt()..(pill.left + 6f).roundToInt()) {
            val pixel = bitmap.getPixel(x.coerceIn(0, bitmap.width - 1), y)
            val r = pixel shr 16 and 0xFF
            val g = pixel shr 8 and 0xFF
            val b = pixel and 0xFF
            most = max(most, max(r, max(g, b)) - minOf(r, g, b))
        }
        return most
    }

    @Test
    fun withAccentGlowOffTheRimIsANeutralHairline() {
        start(testPopUp, DevicePresets.pixel9ProXl)
        val off = capture()
        assertTrue("the rim carries the accent although Accent glow is off: ${rimColour(off)}", rimColour(off) <= 4)
        // A hairline is there all the same: something lighter than the black body at its very edge.
        val pill = IslandLayouts.target(snapshot, display, settings).pill
        val edge = off.getPixel(pill.left.roundToInt() + 1, pill.centerY.roundToInt()) and 0xFF
        val inside = off.getPixel(pill.left.roundToInt() + 30, pill.centerY.roundToInt() + 20) and 0xFF
        assertTrue("no hairline: edge $edge against body $inside", edge > inside)
        off.recycle()

        // The same check does see colour once the glow is asked for.
        show(testPopUp, with = IslandSettings(accentGlow = true))
        val on = capture()
        assertTrue("the glow setting no longer tints the rim: ${rimColour(on)}", rimColour(on) > 12)
        on.recycle()
    }

    @Test
    fun theTestPopUpIsNarrowCentredAndShowsItsWholeLine() {
        var bodyText: TextLayoutResult? = null
        for (preset in DevicePresets.all) {
            val layout = IslandLayouts.target(testPopUp, preset, IslandSettings())
            val card = IslandLayouts.target(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.message)), preset, IslandSettings())
            assertTrue("${preset.name}: a pop up is never wider than the card", layout.pill.width <= card.pill.width + 0.5f)
            assertFalse("${preset.name}: the pop up dropped no body", layout.body.isEmpty)
        }
        val pixel = DevicePresets.pixel9ProXl
        val layout = IslandLayouts.target(testPopUp, pixel, IslandSettings())
        val card = IslandLayouts.target(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.message)), pixel, IslandSettings())
        assertTrue("as wide as a card", layout.pill.width < card.pill.width * 0.75f)
        assertEquals(layout.sensor!!.centerX, layout.pill.centerX, 0.5f)

        // A longer line decides the width by itself, and the pop up is cut close to it.
        val longer = Cases.shortAlert.copy(content = Cases.shortAlert.content.copy(subtitle = "Running ten minutes late, save me a seat"))
        val wide = IslandLayouts.target(Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = longer), pixel, IslandSettings())
        assertTrue(wide.pill.width < card.pill.width - 60f * pixel.density)

        // Drawn at those widths, each line of text is all there: no ellipsis.
        var longerText: TextLayoutResult? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(pixel.density, 1f)) {
                val measurer = rememberTextMeasurer()
                bodyText = measureAtWords(measurer, "This is how new alerts appear", SceneType.Body, 1, layout.body.width.roundToInt())
                longerText = measureAtWords(measurer, "Running ten minutes late, save me a seat", SceneType.Body, 1, wide.body.width.roundToInt())
            }
        }
        compose.waitForIdle()
        assertFalse("the pop up cuts its own text short", bodyText!!.isLineEllipsized(0))
        val line = longerText!!
        assertFalse("the pop up cuts its own text short", line.isLineEllipsized(0))
        assertTrue("slack after the text: ${wide.body.width - line.size.width}px", wide.body.width - line.size.width <= 4f * pixel.density)
    }

    @Test
    fun textIsMeasuredTheWayItIsDrawn() {
        val strings = listOf(
            "This is how new alerts appear",
            "Running ten minutes late, save me a seat",
            "On my way",
            "870 MB of 1.4 GB",
            "Marco is two stops from you",
        )
        val presets = listOf(DevicePresets.pixel9ProXl, DevicePresets.centerHole, DevicePresets.compactPhone)
        val widths = HashMap<String, Int>()
        compose.setContent {
            for (preset in presets) {
                CompositionLocalProvider(LocalDensity provides Density(preset.density, 1f)) {
                    val measurer = rememberTextMeasurer()
                    for (string in strings) {
                        widths[preset.name + string] = measurer.measure(string, SceneType.Body, maxLines = 1, constraints = Constraints()).size.width
                    }
                }
            }
        }
        compose.waitForIdle()
        for (preset in presets) {
            val measure = PlatformTextWidth.at(preset.density)
            for (string in strings) {
                val drawn = widths.getValue(preset.name + string) / preset.density
                val measured = measure.widthDp(string, IslandSizing.TEXT_SP, 1f, medium = false, display = false)
                assertTrue("${preset.name}: \"$string\" is drawn $drawn dp wide and measured $measured", abs(drawn - measured) <= 1f)
            }
        }
    }

    @Test
    fun textIsCutBetweenWordsAndNotInsideOne() {
        val text = "Running ten minutes late, save me a seat near the window if you can and order me a flat white"
        // "…the window if y" is where a 300 dp line runs out.
        val cut = text.indexOf("you") + 1
        assertEquals("Running ten minutes late, save me a seat near the window if…", trimToWord(text, 0, cut))
        // Punctuation before the cut goes with the word it followed.
        assertEquals("Running ten minutes late…", trimToWord(text, 0, text.indexOf("save") + 2))
        // Already between two words: the platform's own ellipsis is right.
        assertNull(trimToWord(text, 0, text.indexOf(" you")))
        assertNull(trimToWord(text, 0, text.indexOf("you")))
        // One long word, or a word that is most of the line: nothing better to offer.
        assertNull(trimToWord("Supercalifragilistic", 0, 9))
        assertNull(trimToWord("An extraordinarily long word", 0, 16))
        // On a second line only that line is looked at.
        val second = text.indexOf("you")
        assertEquals("${text.substring(0, text.indexOf(" order"))}…", trimToWord(text, second, text.indexOf("order") + 3))
        assertNull(trimToWord(text, 0, text.length))

        // Drawn for real, at many widths: wherever the line runs out, what shows ends on a whole word.
        val widths = (520..900 step 13).toList()
        val one = ArrayList<TextLayoutResult>()
        val two = ArrayList<TextLayoutResult>()
        var short: TextLayoutResult? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                val measurer = rememberTextMeasurer()
                one.clear()
                two.clear()
                for (width in widths) {
                    one += measureAtWords(measurer, text, SceneType.Body, 1, width)
                    two += measureAtWords(measurer, text, SceneType.Body, 2, width / 2)
                }
                short = measureAtWords(measurer, "On my way", SceneType.Body, 1, 720)
            }
        }
        compose.waitForIdle()
        var trimmed = 0
        for (result in one + two) {
            val input = result.layoutInput.text.text
            val last = result.lineCount - 1
            // What the reader sees before the ellipsis, whoever put it there.
            val kept = if (result.isLineEllipsized(last)) input.substring(0, result.getLineEnd(last, visibleEnd = true)) else input.dropLast(1)
            if (input != text) {
                trimmed++
                assertTrue("\"$input\" does not end in an ellipsis", input.endsWith("\u2026"))
                assertFalse("\"$input\" still does not fit", result.isLineEllipsized(last))
            }
            assertTrue("\"$kept\" is not the start of the text", text.startsWith(kept) && kept.length < text.length)
            assertTrue("\"$kept\" is cut inside a word", text[kept.length] == ' ' || kept.endsWith(" "))
        }
        assertTrue("no width needed the cut moved: the check proves nothing", trimmed > widths.size / 2)
        assertTrue(one.all { it.lineCount == 1 })
        assertTrue(two.all { it.lineCount == 2 })
        assertEquals("text that fits is left alone", "On my way", short!!.layoutInput.text.text)
    }

    @Test
    fun theButtonOfAWingIsAsTallAsItsRowAllowsAndAtLeast40DpToTheFinger() {
        assertEquals("a 38 dp row", 32f, chipHeightDp(38f), 0f)
        assertEquals("a row taller than the button needs", 32f, chipHeightDp(44f), 0f)
        assertEquals("a 30 dp row", 28f, chipHeightDp(30f), 0f)
        assertEquals(40f, IslandCards.CHIP_TOUCH_DP, 0f)

        val wing = Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.torchWithActions))
        start(wing, DevicePresets.centerHole)
        for (preset in listOf(DevicePresets.centerHole, DevicePresets.pixel9ProXl, DevicePresets.noCutout, DevicePresets.compactPhone, DevicePresets.wideNotch)) {
            show(wing, on = preset)
            val layout = IslandLayouts.target(wing, preset, IslandSettings())
            assertTrue("${preset.name}: the status is not a wing", layout.body.isEmpty)
            val node = compose.onNodeWithContentDescription("Turn off").fetchSemanticsNode()
            val least = IslandCards.CHIP_TOUCH_DP * preset.density
            assertTrue("${preset.name}: touch target ${node.size.height}px tall, under 40 dp", node.size.height >= least - 1f)
            assertTrue("${preset.name}: touch target ${node.size.width}px wide, under 40 dp", node.size.width >= least - 1f)
            assertNull(node.config.getOrNull(SemanticsProperties.Disabled))
        }
    }

    @Test
    fun aBubbleTooSmallForGlyphAndBadgeShowsTheCountInstead() {
        assertEquals(BubbleBadge.NONE, bubbleBadge(0, 30f))
        assertEquals(BubbleBadge.NONE, bubbleBadge(0, 44f))
        assertEquals("the 30 dp bubble beside a tall notch", BubbleBadge.CONTENT, bubbleBadge(3, 30f))
        assertEquals(BubbleBadge.CONTENT, bubbleBadge(1, 33.9f))
        assertEquals("the 38 dp bubble beside a punch hole", BubbleBadge.CORNER, bubbleBadge(2, 38f))
        assertEquals(BubbleBadge.CORNER, bubbleBadge(12, 44f))

        // The display that showed it: a tall notch leaves room for a 30 dp bubble only.
        val several = Cases.snapshot(
            IslandPresentation.MULTIPLE,
            listOf(IslandSamples.call(), IslandSamples.media(), IslandSamples.download()),
            queued = 2,
        )
        val tall = IslandLayouts.target(several, DevicePresets.tallNotch, IslandSettings())
        assertEquals(1, tall.bubbles.size)
        assertEquals(BubbleBadge.CONTENT, bubbleBadge(undrawnActivities(several, 1), tall.bubbles[0].width / tall.density))
        val hole = IslandLayouts.target(several, DevicePresets.centerHole, IslandSettings())
        assertEquals(2, hole.bubbles.size)
        assertEquals(BubbleBadge.CORNER, bubbleBadge(undrawnActivities(several, 2), hole.bubbles[1].width / hole.density))
    }

    @Test
    fun theRingOfABubbleStaysClearOfItsBadge() {
        // The download is the last bubble, so it wears the "+2" over its ring.
        val several = Cases.snapshot(
            IslandPresentation.MULTIPLE,
            listOf(IslandSamples.call(), IslandSamples.media(), IslandSamples.download()),
            queued = 2,
        )
        start(several, DevicePresets.centerHole)
        val layout = IslandLayouts.target(several, DevicePresets.centerHole, IslandSettings())
        val bubble = layout.bubbles[1]
        val bitmap = capture()
        // Walk the ring's own circle. In the quarter the badge sits in there is no ring to cover.
        val radius = (bubble.width - 6f * layout.density) / 2f - layout.density
        fun ringAt(degrees: Double): Boolean {
            val x = (bubble.centerX + radius * Math.cos(Math.toRadians(degrees))).roundToInt()
            val y = (bubble.centerY + radius * Math.sin(Math.toRadians(degrees))).roundToInt()
            val pixel = bitmap.getPixel(x, y)
            val r = pixel shr 16 and 0xFF
            val g = pixel shr 8 and 0xFF
            val b = pixel and 0xFF
            // The accent of the download is blue; the track is a faint grey and the badge a grey blue.
            return b > 150 && b - r > 70
        }
        var onRing = 0
        var inGap = 0
        for (step in 0 until 360 step 4) {
            val degrees = step.toDouble()
            val gap = degrees > 4.0 && degrees < 86.0
            if (gap) {
                if (ringAt(degrees)) inGap++
            } else if (ringAt(degrees)) {
                onRing++
            }
        }
        bitmap.recycle()
        assertEquals("the ring runs under the badge", 0, inGap)
        assertTrue("no ring was found at all: $onRing", onRing > 20)
    }
}
