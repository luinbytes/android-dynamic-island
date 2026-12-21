package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.sources.DeviceSource
import dev.luinbytes.dynamicisland.sources.device.AudioOutputKind
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertPolicy
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertToggles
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

/** The headphone pop up with its battery: the ring in the pill, amber when low, large once pulled open. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class HeadsetBatterySceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val display = DevicePresets.centerHole
    private var snapshot by mutableStateOf<IslandSnapshot?>(null)
    private var settings by mutableStateOf(IslandSettings())

    private fun start(shown: IslandSnapshot, drawnWith: IslandSettings = IslandSettings()) {
        compose.mainClock.autoAdvance = false
        snapshot = shown
        settings = drawnWith
        compose.setContent { snapshot?.let { SceneFrame(display, it, settings, RecordingActions(), backdrop = false) } }
        rest()
    }

    private fun rest(millis: Long = 3_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    /** The headphone pop up as the policy words it for a level of [percent], shut or pulled open. */
    private fun popUp(percent: Int, opened: Boolean = false): IslandSnapshot {
        val policy = DeviceAlertPolicy()
        val toggles = DeviceAlertToggles()
        policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, connected = true, toggles = toggles, nowMs = 0L)
        val alert: IslandAlert = DeviceSource.spokenAlert(policy.onAccessoryBattery("Pixel Buds", percent, toggles, 500L)!!)
        return Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = alert).copy(alertOpened = opened)
    }

    private fun window(height: Int = 300): IntArray {
        val bitmap = Bitmap.createBitmap(1_200, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, 1_200, height), bitmap, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val out = IntArray(1_200 * height)
        bitmap.getPixels(out, 0, 1_200, 0, 0, 1_200, height)
        bitmap.recycle()
        return out
    }

    private fun IntArray.count(area: RectPx, height: Int = 300, test: (r: Int, g: Int, b: Int) -> Boolean): Int {
        var n = 0
        for (y in area.top.toInt().coerceAtLeast(0) until area.bottom.toInt().coerceAtMost(height)) {
            for (x in area.left.toInt().coerceAtLeast(0) until area.right.toInt().coerceAtMost(1_200)) {
                val p = this[y * 1_200 + x]
                if (test(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF)) n++
            }
        }
        return n
    }

    /** Amber, IslandPalette.LOW_CHARGE, and the sky blue of the headphone pop up. */
    private val amber = { r: Int, g: Int, b: Int -> r > 220 && g in 140..205 && b < 130 }
    private val blue = { r: Int, g: Int, b: Int -> r < 150 && g > 170 && b > 220 }

    private fun layout(shown: IslandSnapshot) = IslandLayouts.target(shown, display, settings, nowElapsedRealtime = 0L)

    @Test
    fun theRingBesideTheCameraTurnsAmberAtTwentyPercentAndNotAbove() {
        val low = popUp(20)
        start(low)
        val trailing = layout(low).trailing
        val pixels = window()
        assertTrue("an amber ring at 20%", pixels.count(trailing, test = amber) > 20)
        assertEquals("and no blue one", 0, pixels.count(trailing, test = blue))

        snapshot = popUp(21)
        rest()
        val fine = window()
        assertEquals("no amber at 21%", 0, fine.count(layout(snapshot!!).trailing, test = amber))
        assertTrue("the pop up's own blue", fine.count(layout(snapshot!!).trailing, test = blue) > 20)
    }

    @Test
    fun aNewLevelRedrawsTheRingInPlace() {
        start(popUp(82))
        val trailing = layout(snapshot!!).trailing
        val full = window().count(trailing, test = blue)
        snapshot = popUp(30)
        rest()
        val emptier = window().count(trailing, test = blue)
        assertTrue("$emptier blue pixels at 30% against $full at 82%", emptier < full * 0.6f)
    }

    @Test
    fun pulledOpenTheRingIsDrawnLargeUnderTheCamera() {
        val shut = popUp(15)
        start(shut)
        val wing = layout(shut)
        assertTrue("shut, nothing is under the camera row", wing.body.isEmpty)
        val beside = window().count(wing.trailing, test = amber)

        val open = popUp(15, opened = true)
        snapshot = open
        rest()
        val card = layout(open)
        val pixels = window()
        val under = pixels.count(card.body, test = amber)
        assertTrue("$under amber pixels in the open card's ring, $beside in the pill's", under > beside * 2)
        assertEquals("and none beside the camera any more", 0, pixels.count(card.trailing, test = amber))
    }

    @Test
    fun withCalmMotionANewLevelIsDrawnAtOnceAndWithFullMotionItFillsOverTime() {
        start(popUp(82))
        for (motion in listOf(IslandMotion.FULL, IslandMotion.REDUCED, IslandMotion.STILL)) {
            settings = IslandSettings(motion = motion)
            snapshot = popUp(82)
            rest()
            snapshot = popUp(30)
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(200L)
            val early = window()
            rest()
            val settled = window()
            if (motion.calm) {
                assertTrue("$motion: settled within a fade", early.contentEquals(settled))
            } else {
                assertFalse("$motion: still on its way", early.contentEquals(settled))
            }
        }
    }

    @Test
    fun aScreenReaderHearsTheLevelShutAndPulledOpen() {
        fun described() = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Pop up"))
            .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(", ")
        start(popUp(82))
        assertEquals("Pixel Buds, 82%", described())
        snapshot = popUp(82, opened = true)
        rest()
        assertEquals("Pixel Buds, Connected, 82%", described())
    }

    @Test
    fun aStillIslandLeavesTheBatteryPopUpAlone() {
        start(popUp(15), IslandSettings(motion = IslandMotion.STILL))
        val first = window()
        rest(5_000L)
        assertTrue(first.contentEquals(window()))
    }
}
