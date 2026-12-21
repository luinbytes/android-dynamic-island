package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** A still Island: nothing on the pill moves on its own, its clock changes once a minute, and an open card keeps the seconds. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class StillSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val still = IslandSettings(motion = IslandMotion.STILL)
    private val full = IslandSettings(motion = IslandMotion.FULL)
    private val display = DevicePresets.centerHole

    private var snapshot by mutableStateOf<IslandSnapshot?>(null)
    private var settings by mutableStateOf(IslandSettings())

    private fun start(shown: IslandSnapshot, drawnWith: IslandSettings) {
        compose.mainClock.autoAdvance = false
        snapshot = shown
        settings = drawnWith
        compose.setContent { snapshot?.let { SceneFrame(display, it, settings, RecordingActions(), backdrop = false) } }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(3_000L)
    }

    /** Lets [millis] go by on the phone's clock and on the scene's alike. */
    private fun pass(millis: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(millis))
        compose.mainClock.advanceTimeBy(millis)
    }

    /** The top of the window, where the pill and an open card are drawn. */
    private fun window(height: Int = 200): IntArray {
        val bitmap = Bitmap.createBitmap(1_200, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, 1_200, height), bitmap, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val out = IntArray(1_200 * height)
        bitmap.getPixels(out, 0, 1_200, 0, 0, 1_200, height)
        bitmap.recycle()
        return out
    }

    private fun pill(content: dev.luinbytes.dynamicisland.core.IslandContent) = Cases.snapshot(IslandPresentation.COMPACT, listOf(content))

    @Test
    fun aStillTimerChangesOnlyWhenItsMinuteDoes() {
        // 8:42 left reads "9 min" until 8:00 is left, 42 seconds from now.
        start(pill(IslandSamples.timer(SystemClock.elapsedRealtime())), still)
        val nine = window()
        pass(1_000L)
        assertTrue("a second later", nine.contentEquals(window()))
        pass(35_000L)
        assertTrue("36 seconds later", nine.contentEquals(window()))
        pass(10_000L)
        assertFalse("8 min, once the minute has gone", nine.contentEquals(window()))
    }

    @Test
    fun aTimerWithFullMotionCountsTheSeconds() {
        start(pill(IslandSamples.timer(SystemClock.elapsedRealtime())), full)
        val before = window()
        pass(1_000L)
        assertFalse(before.contentEquals(window()))
    }

    @Test
    fun aStillCallClockChangesOnlyWhenItsMinuteDoes() {
        // 1:23 in, it reads "1 min" until 2:00, 37 seconds from now.
        start(pill(IslandSamples.call(SystemClock.elapsedRealtime())), still)
        val one = window()
        pass(30_000L)
        assertTrue(one.contentEquals(window()))
        pass(10_000L)
        assertFalse("2 min", one.contentEquals(window()))
    }

    @Test
    fun theStillPillHasRoomForItsMinutes() {
        val timer = pill(IslandSamples.timer(SystemClock.elapsedRealtime()))
        val minutes = IslandLayouts.target(timer, display, still).trailing.width
        val seconds = IslandLayouts.target(timer, display, full).trailing.width
        assertTrue("\"9 min\" takes more room than \"8:42\"", minutes > seconds)
    }

    @Test
    fun musicBarsAndAnUnknownAmountStandStillOnAStillPill() {
        val playing = pill(IslandSamples.media(SystemClock.elapsedRealtime()))
        val unknown = pill(IslandSamples.download().copy(accessory = IslandAccessory.Ring(IslandProgress.Indeterminate)))
        start(playing, full)
        for (shown in listOf(playing, unknown)) {
            settings = full
            snapshot = shown
            compose.waitForIdle()
            pass(1_000L)
            val moving = window()
            pass(400L)
            assertFalse("with Full motion it moves", moving.contentEquals(window()))
            settings = still
            compose.waitForIdle()
            pass(1_000L)
            val resting = window()
            pass(400L)
            assertTrue("still", resting.contentEquals(window()))
            pass(5_000L)
            assertTrue("and stays so", resting.contentEquals(window()))
        }
    }

    @Test
    fun theUnreadFacesStandStillBesideStillMusic() {
        start(IslandSamples.withUnread(IslandSamples.unreadStack(), beside = IslandSamples.media(SystemClock.elapsedRealtime())), still)
        pass(1_000L)
        val resting = window()
        pass(5_000L)
        assertTrue(resting.contentEquals(window()))
    }

    @Test
    fun nothingOnTheUnreadStacksOwnPillMovesAtAnyMotion() {
        start(IslandSamples.withUnread(IslandSamples.unreadStack(photo = true)), full)
        for (motion in IslandMotion.entries) {
            settings = IslandSettings(motion = motion)
            compose.waitForIdle()
            pass(1_000L)
            val resting = window()
            pass(2_000L)
            assertTrue("$motion", resting.contentEquals(window()))
        }
    }

    @Test
    fun theGlowSwitchChangesNothingOnAStillIsland() {
        val label = pill(IslandSamples.chargingAlert().copy(accessory = IslandAccessory.Label("54%")))
        start(label, full.copy(accentGlow = true))
        val glowing = window()
        settings = full
        compose.waitForIdle()
        pass(1_000L)
        assertFalse("the glow shows with Full motion", glowing.contentEquals(window()))

        settings = still.copy(accentGlow = true)
        compose.waitForIdle()
        pass(1_000L)
        val stillWithGlow = window()
        settings = still
        compose.waitForIdle()
        pass(1_000L)
        assertTrue(stillWithGlow.contentEquals(window()))
    }

    @Test
    fun aStillPillIsALittleDimmer() {
        fun brightest(pixels: IntArray) = pixels.maxOf { maxOf(it shr 16 and 0xFF, it shr 8 and 0xFF, it and 0xFF) }
        val label = pill(IslandSamples.chargingAlert().copy(accessory = IslandAccessory.Label("54%")))
        start(label, full)
        val bright = brightest(window())
        settings = still
        compose.waitForIdle()
        pass(1_000L)
        val dim = brightest(window())
        assertTrue("$dim against $bright", dim < bright && dim >= bright * 0.7f)
    }

    @Test
    fun anOpenTimerCardStillCountsTheSeconds() {
        val now = SystemClock.elapsedRealtime()
        start(Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.timer(now))), still)
        val before = window(height = 700)
        pass(1_000L)
        assertFalse(before.contentEquals(window(height = 700)))
    }
}
