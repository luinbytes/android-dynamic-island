package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.RectPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sound output button, the volume bar of what is cast to, and the flashlight's brightness
 * bar, under a finger and under a screen reader.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class LevelSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.centerHole)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var locked by mutableStateOf(false)
    private val settings = IslandSettings()
    private val recorded = RecordingActions()
    private val events get() = recorded.events
    private val levels get() = events.filter { it.startsWith("level:") }.map { it.substringAfterLast(':').toInt() }

    /** Everything the scene reports, with the levels it sets added to the list. */
    private val actions = object : IslandSceneActions {
        override fun onTap() = recorded.onTap()
        override fun onLongPress() = recorded.onLongPress()
        override fun onBubbleTap(sourceId: String) = recorded.onBubbleTap(sourceId)
        override fun onSwipe(direction: IslandSwipe) = recorded.onSwipe(direction)
        override fun onAction(sourceId: String, actionId: String) = recorded.onAction(sourceId, actionId)
        override fun onSeek(sourceId: String, positionMs: Long) = recorded.onSeek(sourceId, positionMs)
        override fun onLevel(sourceId: String, value: Int) { recorded.events += "level:$sourceId:$value" }
        override fun onDragCommit() = recorded.onDragCommit()
        override fun onReach(bounds: RectPx?) = recorded.onReach(bounds)
    }

    private fun start(initial: IslandSnapshot, on: DisplaySpec = DevicePresets.centerHole) {
        compose.mainClock.autoAdvance = false
        display = on
        snapshot = initial
        compose.setContent { SceneFrame(display, snapshot, settings, actions, locked, backdrop = false) }
        rest()
    }

    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    private fun dp(value: Float): Float = value * display.density
    private fun card(content: dev.luinbytes.dynamicisland.core.IslandContent) = Cases.snapshot(IslandPresentation.EXPANDED, listOf(content))
    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)
    private fun heightOf(description: String) = compose.onNode(state(description)).fetchSemanticsNode().size.height

    // region Sound output button

    @Test
    fun theOutputButtonReportsItsActionAndNeverATap() {
        start(card(IslandSamples.mediaOnHeadphones()))
        compose.onNodeWithContentDescription("Sound output, Pixel Buds Pro").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:output"), events)
    }

    @Test
    fun theOutputButtonIsAtLeastFortyByFortyEightToTheFingerOnEveryDisplay() {
        start(card(IslandSamples.mediaOutput()))
        for (preset in DevicePresets.all) {
            display = preset
            rest()
            val size = compose.onNodeWithContentDescription("Sound output").fetchSemanticsNode().size
            assertTrue("${size.width} wide at density ${preset.density}", size.width >= dp(48f) - 1f)
            assertTrue("${size.height} tall at density ${preset.density}", size.height >= dp(40f) - 1f)
        }
    }

    @Test
    fun aCardPushedUpFromTheOutputButtonStillCloses() {
        start(card(IslandSamples.mediaOutput()))
        compose.onNodeWithContentDescription("Sound output").performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(-30f)))
            moveBy(Offset(dp(0f), dp(-90f)))
            up()
        }
        rest(100L)
        assertEquals(listOf("commit", "swipe:UP"), events)
    }

    @Test
    fun aMusicCardWithoutTheButtonHasNone() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_MEDIA))
        compose.onAllNodes(hasContentDescription("Sound output", substring = true)).assertCountEquals(0)
    }

    // endregion

    // region Volume of what is cast to

    @Test
    fun draggingTheVolumeBarSetsRisingLevelsAndIsNeverASwipeOrATap() {
        start(card(IslandSamples.mediaCasting()))
        val bar = compose.onNodeWithContentDescription("Volume")
        bar.performTouchInput { down(center) }
        rest(50L)
        assertEquals("nothing is set by a finger that only landed", emptyList<String>(), events)
        bar.performTouchInput {
            // Slowly enough that each step may be sent: a cast speaker is told at most every 100 ms.
            repeat(6) { moveBy(Offset(dp(20f), 0f), delayMillis = 150L) }
        }
        rest(50L)
        bar.performTouchInput { up() }
        rest(100L)
        assertTrue("only levels: $events", events.isNotEmpty() && events.all { it.startsWith("level:case:0:") })
        assertTrue("more than one step: $levels", levels.size >= 2)
        assertEquals("rising, no step twice: $levels", levels.sorted().distinct(), levels)
        assertTrue(levels.all { it in 0..20 })
    }

    @Test
    fun aFastDragOverTheVolumeBarStillEndsOnWhereTheFingerLifted() {
        start(card(IslandSamples.mediaCasting()))
        val bar = compose.onNodeWithContentDescription("Volume")
        bar.performTouchInput {
            down(Offset(dp(4f), centerY))
            // Every 5 ms: far faster than the speaker is told.
            repeat(20) { moveBy(Offset((width - dp(8f)) / 20f, 0f), delayMillis = 5L) }
            up()
        }
        rest(100L)
        assertTrue("fewer reports than steps: $levels", levels.size < 10)
        assertEquals("the last one is the top", 20, levels.last())
    }

    @Test
    fun aTapOnTheVolumeBarJumpsThereAndIsNotATapOnTheCard() {
        start(card(IslandSamples.mediaCasting()))
        compose.onNodeWithContentDescription("Volume").performTouchInput { click(Offset(width * 0.25f, centerY)) }
        rest(100L)
        assertEquals(listOf("level:case:0:5"), events)
    }

    @Test
    fun theBarHoldsTheChosenLevelUntilItsOwnerReportsOrGivesUp() {
        start(card(IslandSamples.mediaCasting()))
        val bar = compose.onNodeWithContentDescription("Volume")
        fun said() = bar.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("60 percent", said())
        bar.performTouchInput { click(Offset(width * 0.25f, centerY)) }
        rest(200L)
        assertEquals("25 percent", said())
        // The owner never answers: the bar goes back to where things really stand.
        rest(2_000L)
        rest(100L)
        assertEquals("60 percent", said())
    }

    @Test
    fun aSidewaysDragOnTheVolumeBarNeverHidesTheActivity() {
        start(card(IslandSamples.mediaCasting()))
        compose.onNodeWithContentDescription("Volume").performTouchInput {
            down(Offset(right - dp(10f), centerY))
            repeat(8) { moveBy(Offset(-dp(30f), 0f), delayMillis = 120L) }
            up()
        }
        rest(200L)
        assertTrue("no swipe in $events", events.none { it.startsWith("swipe") || it == "tap" })
        assertTrue(levels.isNotEmpty())
    }

    @Test
    fun aScreenReaderSetsTheVolume() {
        start(card(IslandSamples.mediaCasting()))
        val bar = compose.onNodeWithContentDescription("Volume")
        val range = bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0.6f, range.current, 0.001f)
        bar.performSemanticsAction(SemanticsActions.SetProgress) { it(0.8f) }
        rest(100L)
        bar.performSemanticsAction(SemanticsActions.SetProgress) { it(0.81f) }
        rest(100L)
        assertEquals("once for each whole step", listOf(16), levels)
    }

    @Test
    fun aLockedPhoneShowsNoVolumeBar() {
        locked = true
        start(card(IslandSamples.mediaCasting()))
        compose.onAllNodes(hasContentDescription("Volume")).assertCountEquals(0)
        compose.onNodeWithContentDescription("Sound output, Casting").assertExists()
    }

    // endregion

    // region Flashlight

    @Test
    fun theFlashlightCardHasABrightnessBarAndItsButton() {
        val snapshot = card(IslandSamples.flashlight(27, 45))
        start(snapshot)
        assertTrue("a card, not a wing", !IslandLayouts.target(snapshot, display, settings).body.isEmpty)
        val bar = compose.onNodeWithContentDescription("Brightness")
        assertEquals("60 percent", bar.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertEquals(0.6f, bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
        compose.onNodeWithContentDescription("Turn off").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:off"), events)
    }

    @Test
    fun draggingAlongTheBrightnessBarSetsEveryStepAndIsNotACardSwipe() {
        start(card(IslandSamples.flashlight(3, 45)))
        val bar = compose.onNodeWithContentDescription("Brightness")
        bar.performTouchInput {
            down(Offset(dp(6f), centerY))
            repeat(10) { moveBy(Offset((width - dp(12f)) / 10f, dp(1f))) }
            up()
        }
        rest(100L)
        assertTrue("only levels: $events", events.isNotEmpty() && events.all { it.startsWith("level:case:0:") })
        assertEquals("rising, no step twice: $levels", levels.sorted().distinct(), levels)
        assertTrue("every move that changed the level was sent: $levels", levels.size >= 9)
        assertTrue(levels.all { it in 1..45 })
    }

    @Test
    fun theBrightnessBarCannotBeDraggedToNothing() {
        start(card(IslandSamples.flashlight(20, 45)))
        compose.onNodeWithContentDescription("Brightness").performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(-dp(60f), 0f)) }
            up()
        }
        rest(100L)
        assertEquals("the faintest level, never off", 1, levels.last())
        assertTrue(levels.none { it < 1 })
    }

    @Test
    fun aDragUpThatStartsOnTheBrightnessBarStillClosesTheCard() {
        start(card(IslandSamples.flashlight()))
        val resting = heightOf("Expanded")
        val bar = compose.onNodeWithContentDescription("Brightness")
        bar.performTouchInput {
            down(center)
            moveBy(Offset(dp(2f), dp(-30f)))
        }
        rest(50L)
        assertTrue("the card shrinks under the finger", heightOf("Expanded") < resting)
        bar.performTouchInput {
            moveBy(Offset(dp(0f), dp(-90f)))
            up()
        }
        rest(100L)
        assertEquals("closed, and the brightness was never touched", listOf("commit", "swipe:UP"), events)
    }

    @Test
    fun aTapOnTheBrightnessBarJumpsThereAndIsNotATapOnTheCard() {
        start(card(IslandSamples.flashlight(40, 45)))
        compose.onNodeWithContentDescription("Brightness").performTouchInput { click(Offset(width * 0.2f, centerY)) }
        rest(100L)
        assertEquals(listOf("level:case:0:9"), events)
    }

    @Test
    fun aScreenReaderSetsTheBrightnessOncePerStep() {
        start(card(IslandSamples.flashlight(27, 45)))
        val bar = compose.onNodeWithContentDescription("Brightness")
        bar.performSemanticsAction(SemanticsActions.SetProgress) { it(0.2f) }
        rest(100L)
        bar.performSemanticsAction(SemanticsActions.SetProgress) { it(0.2f) }
        rest(100L)
        bar.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        rest(100L)
        assertEquals(listOf(9, 1), levels)
    }

    @Test
    fun theBarFollowsALevelSetSomewhereElse() {
        start(card(IslandSamples.flashlight(27, 45)))
        snapshot = card(IslandSamples.flashlight(9, 45))
        rest()
        assertEquals("20 percent", compose.onNodeWithContentDescription("Brightness").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun closedTheFlashlightIsAPillWithNoNumber() {
        start(Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.flashlight())))
        compose.onAllNodes(hasContentDescription("Brightness")).assertCountEquals(0)
    }

    @Test
    fun theCardsWithALevelFitEveryDisplayAtEveryTextSize() {
        for (content in listOf(IslandSamples.flashlight(), IslandSamples.mediaCasting(), IslandSamples.mediaOnHeadphones())) {
            val snapshot = card(content)
            for ((index, preset) in DevicePresets.all.withIndex()) {
                for (fontScale in listOf(1f, 1.5f)) {
                    val layout = IslandLayouts.target(snapshot, preset.copy(fontScale = fontScale), settings)
                    val what = "${content.title} on display $index at $fontScale"
                    assertTrue("$what: a card", !layout.body.isEmpty)
                    assertTrue("$what: on screen", layout.pill.left >= 0f && layout.pill.right <= preset.widthPx && layout.pill.top >= 0f)
                    assertTrue(
                        "$what: the rows are inside the card",
                        layout.body.bottom <= layout.pill.bottom && layout.body.left >= layout.pill.left && layout.body.right <= layout.pill.right,
                    )
                    assertTrue("$what: wide enough for a bar", layout.body.width >= 160f * preset.density)
                }
            }
        }
    }

    // endregion
}
