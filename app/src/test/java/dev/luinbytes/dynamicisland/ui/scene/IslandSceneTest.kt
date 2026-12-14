package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.drawable.Icon
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.core.IslandIcon
import org.robolectric.Shadows.shadowOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class IslandSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.centerHole)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var settings by mutableStateOf(IslandSettings())
    private var locked by mutableStateOf(false)
    private var generation by mutableStateOf(0)
    private var fontScale by mutableStateOf(1f)
    private val actions = RecordingActions()
    private val settled = ArrayList<IslandLayout>()

    private fun start(initial: IslandSnapshot, on: DisplaySpec = DevicePresets.centerHole) {
        compose.mainClock.autoAdvance = false
        display = on
        snapshot = initial
        compose.setContent {
            key(generation) {
                SceneFrame(display, snapshot, settings, actions, locked, backdrop = false, fontScale = fontScale) { settled += it }
            }
        }
        rest()
    }

    /** Lets pending state changes reach the composition, then runs the clock. */
    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    @Test
    fun everySampleComposesOnEveryDisplayAndSettlesOnce() {
        start(IslandSamples.snapshot(SampleState.IDLE))
        for (preset in DevicePresets.all + DevicePresets.landscape(DevicePresets.centerHole)) {
            for (sample in SampleState.entries) {
                settled.clear()
                display = preset
                snapshot = IslandSamples.snapshot(sample)
                generation++
                rest(1_500L)
                assertEquals("${preset.name} / $sample settle count", 1, settled.size)
            }
        }
    }

    @Test
    fun calmMotionAndLargeTextStillSettleOnce() {
        settings = IslandSettings(reduceMotion = true, showIdlePill = true)
        fontScale = 2f
        start(IslandSamples.snapshot(SampleState.IDLE), DevicePresets.tallNotch)
        // Start from idle, visit every other state, and end back at idle.
        var previous = IslandLayouts.target(snapshot, display, settings)
        for (sample in SampleState.entries.drop(1) + SampleState.IDLE) {
            settled.clear()
            snapshot = IslandSamples.snapshot(sample)
            rest(600L)
            // Two cards of the same size share a layout, and an unchanged layout is not reported again.
            val target = IslandLayouts.target(snapshot, display, settings)
            assertEquals("$sample settle count", if (target == previous) 0 else 1, settled.size)
            previous = target
        }
    }

    @Test
    fun iconsFromOtherAppsLoadOrFallBackWithoutCrashing() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val icons = listOf(
            IslandIcon.App(context.packageName),
            IslandIcon.App("not.an.installed.app"),
            IslandIcon.Platform(Icon.createWithResource(context, R.drawable.ic_island), context.packageName),
            IslandIcon.Platform(Icon.createWithResource("not.an.installed.app", 12345), "not.an.installed.app"),
            IslandIcon.Image(Cases.picture(0xFF112233.toInt(), 0xFF445566.toInt()).apply { recycle() }),
        )
        start(IslandSamples.snapshot(SampleState.IDLE))
        for (icon in icons) {
            for (presentation in listOf(IslandPresentation.COMPACT, IslandPresentation.EXPANDED, IslandPresentation.MULTIPLE)) {
                val content = Cases.message.copy(icon = icon)
                snapshot = Cases.snapshot(presentation, listOf(content, content))
                rest(400L)
                Thread.sleep(40L)
                shadowOf(Looper.getMainLooper()).idle()
                rest(400L)
            }
        }
    }

    @Test
    fun tapHoldAndSwipeEachReportOnce() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        val body = compose.onNode(state("Compact"))

        body.performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("tap"), actions.events)

        actions.events.clear()
        body.performTouchInput { down(center) }
        rest(1_000L)
        body.performTouchInput { up() }
        rest(100L)
        assertEquals(listOf("longPress"), actions.events)

        actions.events.clear()
        body.performTouchInput { swipeLeft(startX = right - 4f, endX = left - 120f) }
        rest(400L)
        assertEquals(listOf("swipe:LEFT"), actions.events)
    }

    @Test
    fun buttonsReportTheirActionAndNeverATap() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_MEDIA))
        compose.onNodeWithContentDescription("Pause").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:sample:media:toggle"), actions.events)

        actions.events.clear()
        compose.onNodeWithContentDescription("Playback position").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("seek:sample:media"), actions.events)
    }

    @Test
    fun aTouchIsReportedWhenItLandsAndWhenItLifts() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_MEDIA))
        val bar = compose.onNodeWithContentDescription("Playback position")

        bar.performTouchInput { down(center) }
        rest(100L)
        assertEquals("held, and nothing sought yet", listOf(true), actions.touches)
        assertEquals(emptyList<String>(), actions.events)

        bar.performTouchInput { moveBy(Offset(20f, 0f)) }
        rest(100L)
        bar.performTouchInput { up() }
        rest(100L)
        assertEquals(listOf(true, false), actions.touches)
        assertEquals(listOf("seek:sample:media"), actions.events)
    }

    @Test
    fun bubblesReportTheirOwnActivity() {
        start(IslandSamples.snapshot(SampleState.MULTIPLE))
        compose.onNodeWithContentDescription("Pasta").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("bubble:sample:timer"), actions.events)
    }

    @Test
    fun lockedDeviceShowsOnlyWhoASensitiveActivityIsFrom() {
        locked = true
        start(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.messageWithActions)))
        compose.onNode(state("Expanded") and hasContentDescription("Messages")).assertExists()
        compose.onAllNodes(hasContentDescription("Reply")).assertCountEquals(0)
    }

    @Test
    fun settlesAgainAfterItGoesAway() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_TIMER))
        settled.clear()
        snapshot = IslandSamples.snapshot(SampleState.IDLE)
        rest()
        assertEquals(1, settled.size)
        assertTrue(!settled.single().visible)
        compose.onAllNodes(state("Expanded")).assertCountEquals(0)
    }
}
