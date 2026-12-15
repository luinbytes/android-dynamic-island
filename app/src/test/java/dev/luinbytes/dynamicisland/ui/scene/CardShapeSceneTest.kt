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
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.CutoutSide
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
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
        // The rule changed again: with Balanced sides on it is always centred on the camera, and
        // the value at its right edge keeps the far half in use. With the setting off it hugs its line.
        val hugging = IslandLayouts.target(testPopUp, pixel, IslandSettings(balancedSides = false))
        assertEquals(layout.sensor!!.centerX, layout.pill.centerX, 0.5f)
        assertEquals(hugging.pill.left, layout.pill.left, 0.5f)
        assertTrue(hugging.pill.width < layout.pill.width)
        assertEquals(layout.body.right, layout.trailing.right, 0.5f)
        assertTrue(layout.pill.left < layout.sensor!!.left && layout.pill.right > layout.sensor!!.right)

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
        // The rule changed: centred on the camera, the body is as wide on the right as on the left,
        // so the line may end before the padding. Hugging, it still ends there.
        assertEquals(wide.sensor!!.centerX, wide.pill.centerX, 0.5f)
        val wideHugging = IslandLayouts.target(Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = longer), pixel, IslandSettings(balancedSides = false))
        assertTrue(wideHugging.body.width <= wide.body.width + 0.5f)
        assertTrue("slack after the text: ${wideHugging.body.width - line.size.width}px", wideHugging.body.width - line.size.width <= 4f * pixel.density)
    }

    @Test
    fun withBalancedSidesEveryPopUpAndCardStateIsCentredOnACentredCamera() {
        // Every state the app can show as a pop up or a card, with the content it really has.
        val alerts = listOf(
            IslandSamples.testPopUp(),
            Cases.shortAlert,
            Cases.shortAlertWithButton,
            Cases.messageAlert,
            Cases.messageAlertWithMore,
            IslandAlert("case:rich", Cases.richNotification()),
            IslandAlert("case:torch", Cases.torch),
        )
        val cards = listOf(Cases.message, Cases.messageWithActions, Cases.downloadWithActions, Cases.torch, Cases.pausedTimer, Cases.richNotification())
        val states = SampleState.entries.map { IslandSamples.snapshot(it) } +
            alerts.map { Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = it) } +
            alerts.map { Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = it).copy(alertOpened = true) } +
            cards.map { Cases.snapshot(IslandPresentation.EXPANDED, listOf(it)) }
        val failures = ArrayList<String>()
        var checked = 0
        var cut = 0
        val card = Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.message))
        for (preset in DevicePresets.all) {
            val cutout = IslandGeometry.classify(preset)
            val camera = cutout.sensor ?: continue
            if (cutout.side != CutoutSide.CENTER) continue
            for (fontScale in listOf(0.85f, 1f, 1.5f)) {
                val display = preset.copy(fontScale = fontScale)
                for (state in states) {
                    if (state.presentation != IslandPresentation.ALERT && state.presentation != IslandPresentation.EXPANDED) continue
                    val pill = IslandLayouts.target(state, display, IslandSettings()).pill
                    // A whole card is centred on the screen, which is where the camera is on every
                    // preset but the one with two holes side by side: its camera is 5.5 dp to the left.
                    val whole = pill.width >= IslandLayouts.target(card, display, IslandSettings()).pill.width - 0.5f
                    val middle = if (whole) display.widthPx / 2f else camera.centerX
                    if (!whole) cut++
                    checked++
                    if (abs(pill.centerX - middle) > 1f) {
                        failures += "${preset.name} at $fontScale, ${state.presentation} ${state.alert?.content?.title ?: state.sourcesById.values.firstOrNull()?.content?.title}: " +
                            "${camera.centerX - pill.left}px left and ${pill.right - camera.centerX}px right of the camera"
                    }
                }
            }
        }
        assertTrue("nothing was checked", checked > 100)
        assertTrue("no pop up cut to its content was checked", cut > 50)
        assertTrue("${failures.size} of $checked bodies are lopsided:\n" + failures.take(12).joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun aHuggedPopUpEndsAsFarAfterItsLineAsItStartsBeforeIt() {
        // The review measured 25.7 dp right against 16.6 dp left beside a side camera. Both sides are the padding now.
        // The rule changed for a centred camera: with Balanced sides on the pop up is centred on it
        // instead, so this is held with the setting off, where every pop up still hugs.
        val hugging = IslandSettings(balancedSides = false)
        val presets = listOf(DevicePresets.leftHole, DevicePresets.foldableInner, DevicePresets.rightHole, DevicePresets.pixel9ProXl, DevicePresets.centerHole, DevicePresets.noCutout)
        val drawn = HashMap<String, TextLayoutResult>()
        compose.setContent {
            for (preset in presets) {
                CompositionLocalProvider(LocalDensity provides Density(preset.density, 1f)) {
                    val measurer = rememberTextMeasurer()
                    val body = IslandLayouts.target(testPopUp, preset, hugging).body
                    drawn[preset.name] = measureAtWords(measurer, "This is how new alerts appear", SceneType.Body, 1, body.width.roundToInt())
                }
            }
        }
        compose.waitForIdle()
        for (preset in presets) {
            val layout = IslandLayouts.target(testPopUp, preset, hugging)
            val d = preset.density
            val line = drawn.getValue(preset.name)
            assertFalse("${preset.name}: the line is cut short", line.isLineEllipsized(0))
            val left = layout.body.left - layout.pill.left
            val right = layout.pill.right - layout.body.left - line.size.width
            assertEquals("${preset.name}: 16 dp before the line", 16f * d, left, 0.5f)
            assertTrue("${preset.name}: ${right / d} dp after the line against ${left / d} dp before it", right - left in 0f..2.5f * d)
            // Balanced, the line starts at the same 16 dp and the body ends no sooner after it.
            val balanced = IslandLayouts.target(testPopUp, preset, IslandSettings())
            assertEquals("${preset.name}: 16 dp before the line, balanced", 16f * d, balanced.body.left - balanced.pill.left, 0.5f)
            assertTrue("${preset.name}: the balanced body cuts the line", balanced.body.width >= layout.body.width - 0.5f)
        }
    }

    /** True where the frame shows something brighter than the black body and its hairline. */
    private fun lit(bitmap: Bitmap, x: Int, y: Int): Boolean {
        if (x !in 0 until bitmap.width || y !in 0 until bitmap.height) return false
        val pixel = bitmap.getPixel(x, y)
        return max(pixel shr 16 and 0xFF, max(pixel shr 8 and 0xFF, pixel and 0xFF)) > 48
    }

    /** The columns between [from] and [to] with something drawn in them between [top] and [bottom]. */
    private fun inkColumns(bitmap: Bitmap, from: Float, to: Float, top: Float, bottom: Float): List<Int> =
        (from.roundToInt()..to.roundToInt()).filter { x -> (top.roundToInt()..bottom.roundToInt()).any { y -> lit(bitmap, x, y) } }

    @Test
    fun theFarSideOfTheCameraSaysNowOnTheTestPopUp() {
        start(testPopUp, DevicePresets.pixel9ProXl)
        for (preset in listOf(DevicePresets.pixel9ProXl, DevicePresets.centerHole, DevicePresets.centerPill)) {
            show(testPopUp, on = preset)
            val layout = IslandLayouts.target(testPopUp, preset, IslandSettings())
            val stage = resolveStage(testPopUp, layout, locked = false)!!
            assertTrue("${preset.name}: nothing to say on the far side", stage.plan!!.ago)
            val d = preset.density
            val sensor = layout.sensor!!
            val bitmap = capture()
            val ink = inkColumns(bitmap, sensor.right + 2f * d, layout.pill.right - 2f * d, layout.trailing.top, layout.trailing.bottom)
            bitmap.recycle()
            assertTrue("${preset.name}: the row after the camera is empty", ink.isNotEmpty())
            // "now" in 12 sp: right aligned on the edge every row under it ends at.
            assertTrue("${preset.name}: ${(layout.body.right - ink.last()) / d} dp short of the right edge", layout.body.right - ink.last() in -1f..2.5f * d)
            assertTrue("${preset.name}: ${(ink.last() - ink.first()) / d} dp of ink", (ink.last() - ink.first()) / d in 12f..IslandCards.AGO_DP)
        }
    }

    @Test
    fun aNotePastTheCameraEndsWhereTheTimeStartsOnTheRightEdge() {
        // The review measured "lena@studio.example" ending 61 dp short of the edge.
        val rich = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = dev.luinbytes.dynamicisland.core.IslandAlert("case:rich", Cases.richNotification()))
        val preset = DevicePresets.pixel9ProXl
        start(rich, preset)
        val layout = IslandLayouts.target(rich, preset, IslandSettings())
        val d = preset.density
        val sensor = layout.sensor!!
        val bitmap = capture()
        val ink = inkColumns(bitmap, sensor.right + 2f * d, layout.pill.right - 2f * d, layout.trailing.top, layout.trailing.bottom)
        bitmap.recycle()
        assertTrue("nothing after the camera", ink.isNotEmpty())
        assertTrue("${(layout.body.right - ink.last()) / d} dp short of the right edge", layout.body.right - ink.last() in -1f..2.5f * d)
        // The note, the dot and the time are one run of text: no stretch of black wider than the dot's own spacing.
        val widest = ink.zipWithNext { a, b -> b - a }.max()
        assertTrue("a gap of ${widest / d} dp inside the trailing header", widest <= 10f * d)
        assertTrue("the note is not there: ${(ink.last() - ink.first()) / d} dp of ink", ink.last() - ink.first() >= 100f * d)
        assertTrue("the header runs into the camera", ink.first() >= sensor.right + IslandSizing.HEADER_GAP_DP * d - 1f)
    }

    @Test
    fun aButtonOnItsOwnStartsAtTheSharedLeftEdgeAndHugsItsLabel() {
        val oneButton = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.shortAlertWithButton)
        start(oneButton, DevicePresets.pixel9ProXl)
        val presets = listOf(
            DevicePresets.pixel9ProXl, DevicePresets.centerHole, DevicePresets.centerPill, DevicePresets.wideNotch,
            DevicePresets.tallNotch, DevicePresets.leftHole, DevicePresets.noCutout, DevicePresets.foldableInner,
        )
        for (preset in presets) {
            show(oneButton, on = preset)
            val layout = IslandLayouts.target(oneButton, preset, IslandSettings())
            val d = preset.density
            val y = layout.body.bottom - IslandCards.TOUCH_ROW_DP * d / 2f
            val bitmap = capture()
            val ink = inkColumns(bitmap, layout.pill.left + 2f * d, layout.pill.right - 2f * d, y - 1f, y + 1f)
            bitmap.recycle()
            assertTrue("${preset.name}: no button", ink.isNotEmpty())
            assertEquals("${preset.name}: the button does not start where the text starts", layout.body.left, ink.first().toFloat(), 1.5f * d)
            val width = (ink.last() - ink.first() + 1) / d
            assertTrue("${preset.name}: the button is $width dp wide", width >= IslandCards.LONE_BUTTON_MIN_DP - 1f && width <= 92f)
            assertTrue("${preset.name}: one unbroken button", ink.last() - ink.first() + 1 == ink.size)
            // Where the card is wider than the button, the button does not float at its far end.
            if (layout.body.width > 130f * d) assertTrue(preset.name, ink.last() < layout.body.right - 30f * d)
            // The finger still gets the whole 48 dp row.
            val node = compose.onNodeWithContentDescription("Reply").fetchSemanticsNode()
            assertTrue("${preset.name}: touch target ${node.size.height}px tall", node.size.height >= IslandCards.TOUCH_ROW_DP * d - 1f)
        }
    }

    @Test
    fun theButtonOfAWingKeepsFourDpOfBlackAboveAndBelowIt() {
        val wing = Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.torchWithActions))
        start(wing, DevicePresets.centerHole)
        val presets = listOf(
            DevicePresets.noCutout, DevicePresets.wideNotch, DevicePresets.tallNotch, DevicePresets.teardrop,
            DevicePresets.foldableInner, DevicePresets.pixel9ProXl, DevicePresets.centerHole, DevicePresets.leftHole, DevicePresets.compactPhone,
        )
        for (preset in presets) {
            show(wing, on = preset)
            val layout = IslandLayouts.target(wing, preset, IslandSettings())
            val d = preset.density
            val pill = layout.pill
            // A column through the button, 14 dp in from the end of the row it sits at.
            val x = (layout.trailing.right - 14f * d).roundToInt()
            val bitmap = capture()
            val rows = ((pill.top + 1.5f * d).roundToInt()..(pill.bottom - 1.5f * d).roundToInt()).filter { y -> lit(bitmap, x, y) }
            bitmap.recycle()
            assertTrue("${preset.name}: no button in the column", rows.isNotEmpty())
            val height = (rows.last() - rows.first() + 1) / d
            val below = (pill.bottom - rows.last() - 1) / d
            val above = (rows.first() - pill.top) / d
            assertTrue("${preset.name}: the button is $height dp tall", height >= IslandCards.CHIP_MIN_DP - 0.75f && height <= IslandCards.CHIP_DP + 0.75f)
            assertTrue("${preset.name}: $below dp of black under the button", below >= IslandCards.CHIP_CLEAR_DP - 0.75f)
            // A body joined to the top edge has no rim above the button, only the black of the notch.
            if (!layout.cutout.attachedToTop) assertTrue("${preset.name}: $above dp of black over the button", above >= IslandCards.CHIP_CLEAR_DP - 0.75f)
        }
    }

    @Test
    fun aBubbleThatShowsACountHasNoProgressRing() {
        val amount = dev.luinbytes.dynamicisland.core.IslandProgress.Fraction(0.4f)
        assertFalse(bubbleHasRing(amount, BubbleBadge.CONTENT))
        assertTrue(bubbleHasRing(amount, BubbleBadge.CORNER))
        assertTrue(bubbleHasRing(amount, BubbleBadge.NONE))
        assertFalse("music has no amount to show", bubbleHasRing(null, BubbleBadge.NONE))
        assertFalse(bubbleHasRing(dev.luinbytes.dynamicisland.core.IslandProgress.Indeterminate, BubbleBadge.CORNER))

        // The same state on every display: the download is the last bubble and carries the count.
        val several = Cases.snapshot(
            IslandPresentation.MULTIPLE,
            listOf(IslandSamples.call(), IslandSamples.media(), IslandSamples.download()),
            queued = 2,
        )
        start(several, DevicePresets.noCutout)
        var counted = 0
        for (preset in listOf(DevicePresets.noCutout, DevicePresets.wideNotch, DevicePresets.tallNotch, DevicePresets.teardrop, DevicePresets.compactPhone)) {
            show(several, on = preset)
            val layout = IslandLayouts.target(several, preset, IslandSettings())
            val placed = minOf(several.bubbleIds.size, layout.bubbles.size)
            if (placed == 0) continue
            val bubble = layout.bubbles[placed - 1]
            if (bubbleBadge(undrawnActivities(several, placed), bubble.width / layout.density) != BubbleBadge.CONTENT) continue
            counted++
            val bitmap = capture()
            // Walk the circle a ring would be drawn on: nothing in the download's blue is there.
            val radius = (bubble.width - 6f * layout.density) / 2f - layout.density
            var blue = 0
            for (step in 0 until 360 step 4) {
                val x = (bubble.centerX + radius * Math.cos(Math.toRadians(step.toDouble()))).roundToInt()
                val y = (bubble.centerY + radius * Math.sin(Math.toRadians(step.toDouble()))).roundToInt()
                val pixel = bitmap.getPixel(x, y)
                if ((pixel and 0xFF) > 150 && (pixel and 0xFF) - (pixel shr 16 and 0xFF) > 70) blue++
            }
            // And the count itself is drawn.
            val ink = inkColumns(bitmap, bubble.left + 4f * layout.density, bubble.right - 4f * layout.density, bubble.centerY - 2f, bubble.centerY + 2f)
            bitmap.recycle()
            assertEquals("${preset.name}: a ring around the count", 0, blue)
            assertTrue("${preset.name}: no count in the bubble", ink.isNotEmpty())
        }
        assertTrue("no display showed a count bubble: the check proves nothing", counted >= 2)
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
        val presets = listOf(DevicePresets.pixel9ProXl, DevicePresets.centerHole, DevicePresets.compactPhone, DevicePresets.wideNotch)
        // The text scales the Island follows: a pop up is cut to its text at every one of them.
        val scales = listOf(IslandSizing.MIN_FONT_SCALE, 1f, IslandSizing.MAX_FONT_SCALE)
        val widths = HashMap<String, Int>()
        compose.setContent {
            for (preset in presets) {
                for (scale in scales) {
                    CompositionLocalProvider(LocalDensity provides Density(preset.density, scale)) {
                        val measurer = rememberTextMeasurer()
                        for (string in strings) {
                            widths[preset.name + scale + string] = measurer.measure(string, SceneType.Body, maxLines = 1, constraints = Constraints()).size.width
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        for (preset in presets) {
            val measure = PlatformTextWidth.at(preset.density)
            for (scale in scales) {
                for (string in strings) {
                    val drawn = widths.getValue(preset.name + scale + string) / preset.density
                    val measured = measure.widthDp(string, IslandSizing.TEXT_SP, scale, medium = false, display = false)
                    assertTrue("${preset.name} at $scale: \"$string\" is drawn $drawn dp wide and measured $measured", abs(drawn - measured) <= 1f)
                    // What a pop up reserves for the line is never less than the line.
                    assertTrue("${preset.name} at $scale: \"$string\" does not fit in what is reserved", drawn <= measured + IslandCards.MEASURE_SLACK_DP)
                }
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
        // A hyphen joins two words: the cut goes back to it, and the hyphen goes with the cut.
        val caller = "Alexandria Montgomery-Whitfield"
        assertEquals("Alexandria Montgomery\u2026", trimToWord(caller, 0, caller.indexOf("Whitfield") + 4))
        assertEquals("Alexandria Montgomery\u2026", trimToWord(caller, 0, caller.indexOf("Whitfield")))
        assertEquals("Alexandria\u2026", trimToWord(caller, 0, caller.indexOf("Montgomery") + 8))
        assertEquals("North/South\u2026", trimToWord("North/South/Eastbound", 0, 15))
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
        // The rule changed: the button keeps 4 dp of black above and below it, where it used to keep 1 dp.
        assertEquals("a 40 dp row", 32f, IslandCards.chipHeightDp(40f), 0f)
        assertEquals("a 38 dp row", 30f, IslandCards.chipHeightDp(38f), 0f)
        assertEquals("a row taller than the button needs", 32f, IslandCards.chipHeightDp(44f), 0f)
        assertEquals("the shortest row that carries a button", 24f, IslandCards.chipHeightDp(IslandCards.CHIP_ROW_DP), 0f)
        assertEquals("never under 24 dp: a shorter row grows instead", 24f, IslandCards.chipHeightDp(30f), 0f)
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


    @Test
    fun aTitleGivesUpLessOfItsLineThanBodyTextBeforeItIsCutInsideAWord() {
        // "Alexandria Montgome" is where the line ran out: going back to the space keeps 10 of 19.
        val caller = "Alexandria Montgomery"
        val cut = caller.indexOf("Montgomery") + 8
        assertEquals("body text prefers the whole word", "Alexandria\u2026", trimToWord(caller, 0, cut))
        assertNull("a title keeps its letters", trimToWord(caller, 0, cut, MIN_TITLE_KEPT))
        // Where little is lost, a title is cut between words like anything else.
        val long = "Quarterly planning review and budget"
        val late = long.indexOf("budget") + 2
        assertEquals("Quarterly planning review and\u2026", trimToWord(long, 0, late, MIN_TITLE_KEPT))
        assertTrue(MIN_TITLE_KEPT > MIN_LINE_KEPT)
    }

    @Test
    fun aHeaderNoteIsShortenedToTwoWholeWordsAndNoFurther() {
        assertEquals("Wireless", shortestNote("Wireless"))
        assertEquals("Pixel Buds", shortestNote(" Pixel Buds "))
        assertEquals("Pixel Buds\u2026", shortestNote("Pixel Buds Pro 2"))
        assertEquals("Bose QuietComfort\u2026", shortestNote("Bose  QuietComfort Ultra Headphones"))
    }

    @Test
    fun aRowOfButtonsIsEqualWhereEveryLabelFitsItsShare() {
        assertEquals(PillRowShare.Equal, pillRowShare(listOf(40f, 44f, 50f), 300f, gapDp = 8f, padDp = 12f))
        // One button, no width yet, or no row: nothing to share.
        assertEquals(PillRowShare.Equal, pillRowShare(listOf(400f), 300f, gapDp = 8f, padDp = 12f))
        assertEquals(PillRowShare.Equal, pillRowShare(listOf(40f, 400f), Float.MAX_VALUE, gapDp = 8f, padDp = 12f))
        assertEquals(PillRowShare.Equal, pillRowShare(listOf(40f, 400f), 0f, gapDp = 8f, padDp = 12f))
    }

    @Test
    fun aLongLabelTakesItsRoomFromButtonsWithRoomToSpare() {
        // Archive, Delete, Mark as read at a large font: equal thirds would cut the third.
        val labels = listOf(52f, 46f, 92f)
        val width = 296f
        val gap = 8f
        val pad = 12f
        val share = pillRowShare(labels, width, gap, pad)
        val weights = requireNotNull(share.weights)
        assertEquals("the type stays its size while the row has room", 1f, share.textScale, 0f)
        val room = width - 2 * gap
        assertEquals(room, weights.sum(), 0.01f)
        for ((index, label) in labels.withIndex()) {
            assertTrue("label $index is whole", weights[index] >= label + 2 * pad)
        }
        // The spare width is split evenly, so the short ones still look like a set.
        val spare = weights.mapIndexed { index, weight -> weight - labels[index] }
        assertEquals(spare[0], spare[1], 0.01f)
        assertEquals(spare[1], spare[2], 0.01f)
    }

    @Test
    fun labelsTooWideTogetherAreMadeSmallerOnlyAsFarAsTwelveSp() {
        val gap = 8f
        val pad = 12f
        // A little too wide: the type shrinks just enough and every label is whole.
        val labels = listOf(70f, 70f, 110f)
        val share = pillRowShare(labels, 320f, gap, pad)
        assertTrue(share.textScale < 1f && share.textScale >= PILL_TEXT_MIN_SCALE)
        val weights = requireNotNull(share.weights)
        assertEquals(320f - 2 * gap, weights.sum(), 0.01f)
        for ((index, label) in labels.withIndex()) {
            assertTrue("label $index is whole", weights[index] >= label * share.textScale + 2 * pad)
        }
        // Far too wide: never below the floor, and the row is still exactly filled.
        val wide = pillRowShare(listOf(160f, 160f, 160f), 320f, gap, pad)
        assertEquals(PILL_TEXT_MIN_SCALE, wide.textScale, 0f)
        assertEquals(12f / 14f, PILL_TEXT_MIN_SCALE, 0f)
        assertEquals(320f - 2 * gap, requireNotNull(wide.weights).sum(), 0.01f)
    }
}
