package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.frameSettings
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.random.Random

/** Digits that roll: same room as plain text, the same picture at rest, and no movement where none is wanted. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class RollingTextTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var text by mutableStateOf("1:00")
    private var calm by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var hero by mutableStateOf(false)
    private var generation by mutableStateOf(0)

    /** The rolling text above the plain text it stands in for, on the black both are drawn on. */
    private fun start(initial: String) {
        compose.mainClock.autoAdvance = false
        text = initial
        compose.setContent {
            CompositionLocalProvider(LocalMotion provides if (calm) IslandMotion.REDUCED else IslandMotion.FULL, LocalDensity provides Density(2f, fontScale)) {
                key(generation) {
                    val style = if (hero) SceneType.Hero else SceneType.Compact
                    Column(Modifier.fillMaxSize().background(Color.Black).padding(20.dp)) {
                        Box(Modifier.testTag("rolling")) { RollingText(text, style) }
                        Box(Modifier.padding(top = 20.dp).testTag("plain")) { SceneText(text, style) }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun show(next: String) {
        text = next
        compose.waitForIdle()
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** The pixels of one of the two texts, row by row. */
    private fun pixels(tag: String): IntArray {
        val window = Bitmap.createBitmap(900, 400, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, 900, 400), window, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val box = bounds(tag)
        val width = box.width.toInt()
        val height = box.height.toInt()
        val out = IntArray(width * height)
        window.getPixels(out, 0, width, box.left.toInt(), box.top.toInt(), width, height)
        window.recycle()
        return out
    }

    private fun assertSamePicture(message: String) {
        val rolling = pixels("rolling")
        assertTrue("$message: something is drawn", rolling.any { it != Color.Black.hashCode() && it != -0x1000000 })
        assertTrue(message, rolling.contentEquals(pixels("plain")))
    }

    @Test
    fun figuresAreReadAsTheNumbersTheyStandFor() {
        assertEquals(60L, figureValue("1:00"))
        assertEquals(59L, figureValue("0:59"))
        assertEquals(4_122L, figureValue("1:08:42"))
        assertEquals(54L, figureValue("54%"))
        assertEquals(null, figureValue("On"))
        assertEquals(null, figureValue("18:42 ETA"))
        assertEquals(null, figureValue("%"))
        assertEquals(null, figureValue("1,5"))
    }

    @Test
    fun aStepRollsInItsDirectionAndAJumpFades() {
        assertEquals(RollKind.NONE, rollKind("0:59", "0:59"))
        // A countdown falls, a stopwatch and a charging battery rise.
        assertEquals(RollKind.ROLL_DOWN, rollKind("1:00", "0:59"))
        assertEquals(RollKind.ROLL_DOWN, rollKind("10:00", "9:59"))
        assertEquals(RollKind.ROLL_UP, rollKind("0:59", "1:00"))
        assertEquals(RollKind.ROLL_UP, rollKind("9:59", "10:00"))
        assertEquals(RollKind.ROLL_UP, rollKind("54%", "55%"))
        assertEquals(RollKind.ROLL_UP, rollKind("99%", "100%"))
        assertEquals(RollKind.ROLL_DOWN, rollKind("20%", "19%"))
        // One digit changed by more than a step: a late frame, or a battery that jumped a little.
        assertEquals(RollKind.ROLL_DOWN, rollKind("0:18", "0:16"))
        assertEquals(RollKind.ROLL_UP, rollKind("50%", "58%"))
        // Several digits to unrelated values is a different number, not a step.
        assertEquals(RollKind.FADE, rollKind("12%", "80%"))
        assertEquals(RollKind.FADE, rollKind("8:42", "25:00"))
        assertEquals(RollKind.FADE, rollKind("1:00", "0:57"))
        // Losing the hours changes the shape of the clock, not just its digits.
        assertEquals(RollKind.FADE, rollKind("1:00:00", "59:59"))
        // Words never roll.
        assertEquals(RollKind.FADE, rollKind("On", "Off"))
        assertEquals(RollKind.FADE, rollKind("54%", "Full"))
        assertEquals(RollKind.FADE, rollKind("5:00", "5%"))
    }

    @Test
    fun onlyAPercentageLabelRolls() {
        for (yes in listOf("0%", "54%", "100%")) assertTrue(yes, isPercent(yes))
        for (no in listOf("On", "%", "54", "1000%", "5.5%", "54 %", "18:42", "-5%", "")) assertFalse(no, isPercent(no))
    }

    @Test
    fun itTakesExactlyTheRoomOfPlainText() {
        val random = Random(18)
        val strings = List(10) { formatClock(random.nextLong(0L, 40_000L)) } + List(10) { "${random.nextInt(0, 101)}%" }
        start(strings.first())
        for (scale in listOf(1f, 1.15f)) {
            for (large in listOf(false, true)) {
                fontScale = scale
                hero = large
                for (string in strings) {
                    generation++
                    show(string)
                    compose.mainClock.advanceTimeByFrame()
                    val rolling = bounds("rolling")
                    val plain = bounds("plain")
                    assertEquals("$string at $scale width", plain.width, rolling.width, 0f)
                    assertEquals("$string at $scale height", plain.height, rolling.height, 0f)
                }
            }
        }
    }

    @Test
    fun nothingMovesTheFirstTimeAndAtRestItIsThePlainText() {
        start("8:42")
        assertSamePicture("first frame")
        compose.mainClock.advanceTimeBy(90L)
        assertSamePicture("still the same a moment later")
    }

    @Test
    fun aSecondRollsAndEndsShowingExactlyTheNewTime() {
        start("1:00")
        show("0:59")
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(ROLL_MS / 2L)
        assertFalse("half way, digits are between two places", pixels("rolling").contentEquals(pixels("plain")))
        assertEquals("the room is the new text's from the first frame", bounds("plain").width, bounds("rolling").width, 0f)
        compose.mainClock.advanceTimeBy(ROLL_MS.toLong())
        assertSamePicture("after the roll")
        // And again, a second later, from rest.
        show("0:58")
        compose.mainClock.advanceTimeBy(ROLL_MS * 2L)
        assertSamePicture("after the next second")
    }

    @Test
    fun aJumpFadesAndEndsOnTheNewValue() {
        start("12%")
        show("80%")
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(ROLL_MS / 2L)
        assertFalse(pixels("rolling").contentEquals(pixels("plain")))
        compose.mainClock.advanceTimeBy(ROLL_MS.toLong())
        assertSamePicture("after the fade")
    }

    @Test
    fun aChangeInTheMiddleOfARollStillEndsOnTheLastValue() {
        start("0:10")
        show("0:09")
        compose.mainClock.advanceTimeBy(60L)
        show("0:08")
        compose.mainClock.advanceTimeBy(60L)
        show("0:07")
        compose.mainClock.advanceTimeBy(ROLL_MS * 2L)
        assertSamePicture("after three quick changes")
    }

    @Test
    fun withReduceMotionDigitsSimplyChange() {
        calm = true
        start("1:00")
        show("0:59")
        compose.mainClock.advanceTimeByFrame()
        assertSamePicture("the very next frame")
    }

    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var settings by mutableStateOf(IslandSettings())

    private fun charging(percent: Int): IslandSnapshot = Cases.snapshot(
        IslandPresentation.COMPACT,
        listOf(IslandSamples.chargingAlert().copy(accessory = IslandAccessory.Label("$percent%"))),
    )

    private fun window(): IntArray {
        val bitmap = Bitmap.createBitmap(1_200, 200, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, 1_200, 200), bitmap, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val out = IntArray(1_200 * 200)
        bitmap.getPixels(out, 0, 1_200, 0, 0, 1_200, 200)
        bitmap.recycle()
        return out
    }

    /** The pill a frame after its percentage went up by one, and the same pill once everything has come to rest. */
    private fun pillAfterAStep(drawnWith: IslandSettings): Pair<IntArray, IntArray> {
        compose.mainClock.autoAdvance = false
        settings = drawnWith
        snapshot = charging(54)
        generation++
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(3_000L)
        snapshot = charging(55)
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(ROLL_MS / 2L)
        val during = window()
        compose.mainClock.advanceTimeBy(3_000L)
        return during to window()
    }

    @Test
    fun aPhoneWithAnimationsRemovedStopsTheRollThoughIslandsOwnSwitchIsOff() {
        compose.setContent {
            key(generation) { SceneFrame(DevicePresets.centerHole, snapshot, settings, RecordingActions(), backdrop = false) }
        }
        val own = IslandSettings(motion = IslandMotion.FULL)
        val (rolling, rolled) = pillAfterAStep(frameSettings(own, systemReduced = false, powerSave = false))
        assertFalse("with animations on, the percentage is still rolling", rolling.contentEquals(rolled))
        val (calmDuring, calmAfter) = pillAfterAStep(frameSettings(own, systemReduced = true, powerSave = false))
        assertTrue("with animations removed it has simply changed", calmDuring.contentEquals(calmAfter))
        assertTrue("and it ends on the same picture either way", rolled.contentEquals(calmAfter))
    }
}
