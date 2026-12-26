package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.graphics.Rect
import android.view.PixelCopy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The phone's status bar in the resting pill and beside an activity. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class StatusEndsSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val display = DevicePresets.pixel9ProXl
    private val quiet = BarFacts("22:41", BarBattery(30, charging = true), signal = 4, network = "5G+", bluetooth = true)
    private val busy = quiet.copy(apps = listOf("a", "b", "c", "d"))

    @Test
    fun itStandsAtTheEndsOfThePillAndGoesWhileACardIsOpen() {
        var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), RecordingActions(), backdrop = false, status = busy) }
        fun rest() {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000L)
        }
        val start = "22:41, notifications from 4 apps"
        rest()
        val camera = display.widthPx / 2f
        assertTrue(compose.onNodeWithContentDescription(start).fetchSemanticsNode().boundsInRoot.right < camera)
        assertTrue(compose.onNodeWithContentDescription("Battery 30%, charging").fetchSemanticsNode().boundsInRoot.left > camera)

        snapshot = IslandSamples.snapshot(SampleState.EXPANDED_MEDIA)
        rest()
        compose.onAllNodesWithContentDescription(start).assertCountEquals(0)

        snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        rest()
        compose.onNodeWithContentDescription(start).assertExists()
        compose.onNodeWithContentDescription("Battery 30%, charging").assertExists()
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/pills.png`. */
    @Test
    fun renderPills() {
        assumeTrue("Pass -Pisland.gallery to render the pills", System.getProperty("island.gallery") == "true")
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        listOf(0xFF5865F2, 0xFF25D366, 0xFFE0457B, 0xFFF38020).forEachIndexed { index, colour ->
            packages.setApplicationIcon("abcd"[index].toString(), ColorDrawable(colour.toInt()))
        }
        val shots: List<Pair<IslandSnapshot, BarFacts>> = listOf(
            IslandSamples.snapshot(SampleState.IDLE) to quiet,
            IslandSamples.snapshot(SampleState.IDLE) to busy,
            IslandSamples.snapshot(SampleState.COMPACT_MEDIA) to busy,
            IslandSamples.snapshot(SampleState.COMPACT_TIMER) to busy.copy(battery = BarBattery(64)),
            IslandSamples.snapshot(SampleState.MULTIPLE) to busy.copy(battery = BarBattery(12)),
        )
        val row = 200
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Column {
                for ((snapshot, facts) in shots) {
                    Box(Modifier.height(row.dp).clipToBounds().wrapContentHeight(Alignment.Top, unbounded = true)) {
                        SceneFrame(display, snapshot, IslandSettings(), RecordingActions(), status = facts)
                    }
                }
            }
        }
        repeat(4) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_000L)
            Thread.sleep(100)
        }
        val window = compose.activity.window
        val bitmap = Bitmap.createBitmap(display.widthPx, row * shots.size, Bitmap.Config.ARGB_8888)
        PixelCopy.request(window, Rect(0, 0, bitmap.width, bitmap.height), bitmap, {}, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, "pills.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
