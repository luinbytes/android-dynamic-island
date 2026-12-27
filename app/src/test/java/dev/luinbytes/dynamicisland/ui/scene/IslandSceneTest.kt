package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.drawable.Icon
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandIcon
import org.robolectric.Shadows.shadowOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayout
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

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
        settings = IslandSettings(motion = IslandMotion.REDUCED, showIdlePill = true)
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

    /** The scene lays out in display pixels, so distances a finger travels are scaled like the display. */
    private fun dp(value: Float): Float = value * display.density

    private fun heightOf(description: String): Int =
        compose.onNode(state(description)).fetchSemanticsNode().size.height

    @Test
    fun aPillPulledDownFollowsTheFingerAndOpensWhenLetGoPastTheCommitPoint() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        val body = compose.onNode(state("Compact"))
        val resting = heightOf("Compact")

        body.performTouchInput { down(center) }
        rest(50L)
        assertEquals("room for the drag is asked for as the finger lands", 1, actions.reaches.size)
        val room = actions.reaches.single()!!
        val card = IslandLayouts.target(IslandSamples.snapshot(SampleState.EXPANDED_TIMER), display, settings).pill
        assertTrue("and covers the card it can open", room.left <= card.left && room.right >= card.right && room.bottom > card.bottom)

        body.performTouchInput { moveBy(Offset(dp(0f), dp(20f))) }
        rest(50L)
        val early = heightOf("Compact")
        assertTrue("the body grows with the finger: $resting to $early", early > resting)
        assertEquals("nothing is decided yet", emptyList<String>(), actions.events)

        body.performTouchInput { moveBy(Offset(dp(0f), dp(60f))) }
        rest(50L)
        assertTrue(heightOf("Compact") > early)
        assertEquals("the tick comes at the commit point, with the finger still down", listOf("commit"), actions.events)

        body.performTouchInput { up() }
        rest(50L)
        assertEquals(listOf("commit", "swipe:DOWN"), actions.events)
        assertEquals(listOf(true, false), actions.touches)
        assertEquals(2, actions.reaches.size)
        assertEquals(null, actions.reaches.last())
    }

    @Test
    fun aPullLetGoEarlySpringsBackAndSettles() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        val body = compose.onNode(state("Compact"))
        val resting = heightOf("Compact")
        settled.clear()

        body.performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(24f)))
        }
        rest(50L)
        assertTrue(heightOf("Compact") > resting)
        assertEquals("a held body is not at rest", 0, settled.size)
        body.performTouchInput { up() }
        rest()
        assertEquals(emptyList<String>(), actions.events)
        assertEquals(resting, heightOf("Compact"))
        assertEquals("the host hears that the body is back", 1, settled.size)
    }

    @Test
    fun anOpenCardPushedUpClosesEvenWhenTheFingerStartsOnAButton() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_MEDIA))
        val resting = heightOf("Expanded")
        val button = compose.onNodeWithContentDescription("Pause")
        button.performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(-30f)))
        }
        rest(50L)
        assertTrue("the card shrinks under the finger", heightOf("Expanded") < resting)
        button.performTouchInput {
            moveBy(Offset(dp(0f), dp(-90f)))
            up()
        }
        rest(100L)
        assertEquals("the button was not pressed", listOf("commit", "swipe:UP"), actions.events)
    }

    @Test
    fun aPullOnAnOpenCardStretchesItAndDoesNothing() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_TIMER))
        val body = compose.onNode(state("Expanded"))
        val resting = heightOf("Expanded")
        body.performTouchInput {
            down(Offset(centerX, dp(4f)))
            moveBy(Offset(dp(0f), dp(120f)))
        }
        rest(50L)
        val stretched = heightOf("Expanded")
        assertTrue("it gives, but far less than the finger moved", stretched > resting && stretched < resting + dp(48f))
        body.performTouchInput { up() }
        rest()
        assertEquals(emptyList<String>(), actions.events)
        assertEquals(resting, heightOf("Expanded"))
    }

    @Test
    fun theLiftIsReportedAfterTheGestureItCompletes() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        val body = compose.onNode(state("Compact"))
        body.performTouchInput { click() }
        rest(100L)
        assertEquals("a tap", listOf("down", "tap", "lift"), actions.order)

        actions.order.clear()
        body.performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(40f)))
            moveBy(Offset(dp(0f), dp(60f)))
            up()
        }
        rest(100L)
        assertEquals("a pull", listOf("down", "swipe:DOWN", "lift"), actions.order)

        actions.order.clear()
        body.performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(-20f)))
            moveBy(Offset(dp(0f), dp(-40f)))
            up()
        }
        rest(100L)
        assertEquals("a swipe up", listOf("down", "swipe:UP", "lift"), actions.order)
    }

    @Test
    fun aTouchTakenAwayAfterAnArmedDragCompletesNothing() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        val body = compose.onNode(state("Compact"))
        val resting = heightOf("Compact")
        body.performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(40f)))
            moveBy(Offset(dp(0f), dp(60f)))
        }
        rest(50L)
        assertEquals("past the commit point", listOf("commit"), actions.events)
        body.performTouchInput { cancel() }
        rest()
        assertEquals("no swipe: the finger never let go", listOf("commit"), actions.events)
        assertEquals(listOf(true, false), actions.touches)
        assertEquals("the room is given back", null, actions.reaches.last())
        assertEquals("and the body springs back", resting, heightOf("Compact"))

        // The same for a swipe up, which would have hidden the activity.
        actions.events.clear()
        body.performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(-30f)))
            moveBy(Offset(dp(0f), dp(-40f)))
        }
        rest(50L)
        body.performTouchInput { cancel() }
        rest()
        assertEquals(listOf("commit"), actions.events)
    }

    @Test
    fun aFingerThatRestsOnAnOpenCardCanStillSwipeItClosed() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_TIMER))
        val body = compose.onNode(state("Expanded"))
        val resting = heightOf("Expanded")
        body.performTouchInput { down(Offset(centerX, dp(4f))) }
        rest(1_000L)
        assertEquals("a hold does nothing here, so it is not reported", emptyList<String>(), actions.events)
        body.performTouchInput { moveBy(Offset(dp(0f), dp(-30f))) }
        rest(50L)
        assertTrue("the card still follows the finger", heightOf("Expanded") < resting)
        body.performTouchInput {
            moveBy(Offset(dp(0f), dp(-200f)))
            up()
        }
        rest(100L)
        assertEquals(listOf("commit", "swipe:UP"), actions.events)
    }

    @Test
    fun aFingerThatRestsOnTheHiddenIslandCanStillPullItBack() {
        settings = IslandSettings(showIdlePill = true)
        val hidden = Cases.snapshot(IslandPresentation.IDLE, listOf(Cases.message))
        start(hidden.copy(visibleIds = emptyList(), selectedId = null, hiddenIds = hidden.sourcesById.keys))
        assertTrue("the case is the one the user is in", snapshot.idleBecauseHidden)
        val body = compose.onNodeWithContentDescription("Hidden by you")
        body.performTouchInput { down(center) }
        rest(1_000L)
        assertEquals(emptyList<String>(), actions.events)
        val room = actions.reaches.single()!!
        val pill = IslandLayouts.target(snapshot, display, settings).pill
        assertTrue("room for the body to stretch under the finger", room.bottom >= pill.bottom + dp(48f))
        body.performTouchInput {
            moveBy(Offset(dp(0f), dp(20f)))
            moveBy(Offset(dp(0f), dp(30f)))
            up()
        }
        rest(100L)
        assertEquals(listOf("commit", "swipe:DOWN"), actions.events)
    }

    @Test
    fun aTouchBesideAnOpenCardIsOutsideAndOneOnItIsNot() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_TIMER))
        val body = compose.onNode(state("Expanded"))
        body.performTouchInput { click(Offset(-dp(4f), centerY)) }
        rest(100L)
        assertEquals(1, actions.outsides)
        assertEquals("and it is nothing else", emptyList<String>(), actions.events)
        body.performTouchInput { click(Offset(centerX, height + dp(4f))) }
        rest(100L)
        assertEquals(2, actions.outsides)

        body.performTouchInput { click(Offset(centerX, dp(4f))) }
        rest(100L)
        assertEquals(2, actions.outsides)
        assertEquals(listOf("tap"), actions.events)
    }

    @Test
    fun aTouchOnABubbleOrInThePillsSlopIsNotOutside() {
        start(IslandSamples.snapshot(SampleState.MULTIPLE))
        compose.onNodeWithContentDescription("Pasta").performTouchInput { click() }
        // Just under the pill, clear of the bubbles on either side of it.
        compose.onNode(state("Compact")).performTouchInput { click(Offset(centerX, height + dp(4f))) }
        rest(100L)
        assertEquals(0, actions.outsides)
        assertEquals(listOf("bubble:sample:timer", "tap"), actions.events)
    }

    @Test
    fun aCardOpenedByATapIgnoresTheSecondTapOfADoubleTap() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        compose.onNode(state("Compact")).performTouchInput { click() }
        rest(50L)
        assertEquals(listOf("tap"), actions.events)
        // The host answers the tap with the open card. No pull and no hold was involved.
        snapshot = IslandSamples.snapshot(SampleState.EXPANDED_TIMER)
        rest(100L)
        actions.events.clear()

        val button = compose.onNodeWithContentDescription("Cancel")
        button.performTouchInput { click() }
        rest(1_500L)
        assertEquals("still opening", emptyList<String>(), actions.events)
        compose.onNode(state("Expanded")).performTouchInput { click(Offset(centerX, dp(4f))) }
        rest(50L)
        assertEquals("nor does the card take it for a tap", emptyList<String>(), actions.events)

        ShadowSystemClock.advanceBy(Duration.ofMillis(300L))
        button.performTouchInput { click() }
        rest(50L)
        assertEquals(listOf("action:sample:timer:clear"), actions.events)
    }

    @Test
    fun aCardThatWasAlreadyOpenTakesTapsAtOnce() {
        start(IslandSamples.snapshot(SampleState.EXPANDED_TIMER))
        compose.onNodeWithContentDescription("Cancel").performTouchInput { click() }
        rest(50L)
        assertEquals(listOf("action:sample:timer:clear"), actions.events)
    }

    @Test
    fun aPopUpSlidesWithTheFingerAndGoesWhenTakenFarEnough() {
        start(IslandSamples.snapshot(SampleState.ALERT))
        val body = compose.onNode(state("Pop up"))
        val left = body.fetchSemanticsNode().positionInRoot.x
        body.performTouchInput {
            down(center)
            moveBy(Offset(dp(-40f), dp(0f)))
        }
        rest(50L)
        assertEquals("it follows the finger, less the slop", left - dp(32f), body.fetchSemanticsNode().positionInRoot.x, 1f)
        body.performTouchInput {
            moveBy(Offset(dp(-30f), dp(0f)))
            up()
        }
        rest(100L)
        assertEquals(listOf("commit", "swipe:LEFT"), actions.events)
    }

    @Test
    fun aDragOnAPopUpThatEndsUnderTheFingerSpringsBackAndCompletesNothing() {
        // A swipe up armed on a pop up, and what it was for ends: the music pill takes its place.
        start(IslandSamples.snapshot(SampleState.COMPACT_MEDIA))
        val pill = heightOf("Compact")
        snapshot = IslandSamples.snapshot(SampleState.ALERT_MESSAGE)
        rest()
        val popUp = heightOf("Pop up")
        settled.clear()

        compose.onNode(state("Pop up")).performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(-30f)))
            moveBy(Offset(dp(0f), dp(-60f)))
        }
        rest(50L)
        assertEquals("past the commit point", listOf("commit"), actions.events)
        assertTrue("the pop up shrinks under the finger", heightOf("Pop up") < popUp)

        snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        rest()
        assertEquals("the body let go of the finger and went to the pill, with the finger still down", pill, heightOf("Compact"))
        assertTrue("and came to rest there", settled.isNotEmpty())

        compose.onRoot().performTouchInput { up() }
        rest()
        assertEquals("no swipe reached the music", listOf("commit"), actions.events)
        assertEquals(listOf(true, false), actions.touches)
        assertEquals("the room is given back", null, actions.reaches.last())
        assertEquals(pill, heightOf("Compact"))
    }

    @Test
    fun aTouchOnAPillThatIsReplacedUnderTheFingerIsNotATapOnTheNextOne() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        compose.onNode(state("Compact")).performTouchInput { down(center) }
        rest(50L)
        snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        rest(100L)
        compose.onRoot().performTouchInput { up() }
        rest(100L)
        assertEquals("neither a tap nor a hold", emptyList<String>(), actions.events)
        assertEquals(listOf(true, false), actions.touches)

        // The next touch is a new one, on what is there now.
        compose.onNode(state("Compact")).performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("tap"), actions.events)
    }

    @Test
    fun aStillFingerOnAPillThatIsReplacedGivesTheDragRoomBackAtOnce() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        compose.onNode(state("Compact")).performTouchInput { down(center) }
        rest(50L)
        assertEquals(1, actions.reaches.size)
        assertTrue(actions.reaches.single() != null)

        // The timer ends under a finger that does not move: no pointer event will come.
        snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        rest(100L)
        assertEquals("given back with the finger still down", 2, actions.reaches.size)
        assertEquals(null, actions.reaches.last())
        assertEquals(listOf(true), actions.touches)

        compose.onRoot().performTouchInput { up() }
        rest(100L)
        assertEquals("and only once", 2, actions.reaches.size)
        assertEquals(emptyList<String>(), actions.events)
        assertEquals(listOf(true, false), actions.touches)
    }

    @Test
    fun aDragOnAPillThatIsReplacedGivesTheDragRoomBackBeforeTheFingerMovesAgain() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        compose.onNode(state("Compact")).performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(40f)))
        }
        rest(50L)
        assertEquals(1, actions.reaches.size)
        snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        rest(100L)
        assertEquals(listOf(actions.reaches.first(), null), actions.reaches)
        compose.onRoot().performTouchInput {
            moveBy(Offset(dp(0f), dp(30f)))
            up()
        }
        rest()
        assertEquals("the touch that is still going asks for no more room", 2, actions.reaches.size)
    }

    @Test
    fun aPullTheHostDropsSpringsBackAtOnceAndShowsNoPreview() {
        // The lift commits a pull, and the host finds that what the finger landed on has gone.
        start(Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlertWithMore))
        val resting = heightOf("Pop up")
        val body = compose.onNode(state("Pop up"))
        body.performTouchInput {
            down(Offset(centerX, dp(4f)))
            moveBy(Offset(dp(0f), dp(40f)))
            moveBy(Offset(dp(0f), dp(60f)))
        }
        rest(600L)
        compose.onNodeWithContentDescription("Reply").assertExists()
        val pulled = heightOf("Pop up")
        assertTrue(pulled > resting)
        settled.clear()

        actions.takesSwipes = false
        body.performTouchInput { up() }
        rest(50L)
        assertEquals(listOf(IslandSwipe.DOWN), actions.droppedSwipes)
        assertEquals(listOf("commit"), actions.events)
        compose.onAllNodes(hasContentDescription("Reply")).assertCountEquals(0)
        rest(150L)
        val soon = heightOf("Pop up")
        assertTrue("already on its way back, not waiting for a goal: $pulled to $soon", soon < pulled)
        rest()
        assertEquals(resting, heightOf("Pop up"))
        assertEquals("and it settles once", 1, settled.size)
        assertEquals(null, actions.reaches.last())

        // A host that takes the next one gets it, and the body waits for it as before.
        actions.takesSwipes = true
        body.performTouchInput {
            down(Offset(centerX, dp(4f)))
            moveBy(Offset(dp(0f), dp(40f)))
            moveBy(Offset(dp(0f), dp(60f)))
            up()
        }
        rest(50L)
        assertEquals("swipe:DOWN", actions.events.last())
        compose.onNodeWithContentDescription("Reply").assertExists()
    }

    @Test
    fun aPullOnAPillThatIsReplacedUnderTheFingerOpensNothing() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        compose.onNode(state("Compact")).performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(40f)))
            moveBy(Offset(dp(0f), dp(60f)))
        }
        rest(50L)
        assertEquals(listOf("commit"), actions.events)
        snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        rest()
        val resting = heightOf("Compact")
        assertEquals(IslandLayouts.target(snapshot, display, settings).pill.height.toInt(), resting)
        // The finger moves on and lets go: none of it is for the music.
        compose.onRoot().performTouchInput {
            moveBy(Offset(dp(0f), dp(30f)))
            up()
        }
        rest()
        assertEquals(listOf("commit"), actions.events)
        assertEquals(resting, heightOf("Compact"))
    }

    @Test
    fun thePillAnswersATouchJustPastItsEdgeAndNotFurtherOut() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        val body = compose.onNode(state("Compact"))
        body.performTouchInput { click(Offset(-dp(6f), centerY)) }
        rest(100L)
        assertEquals(listOf("tap"), actions.events)

        actions.events.clear()
        actions.reaches.clear()
        body.performTouchInput { click(Offset(-dp(14f), centerY)) }
        rest(100L)
        assertEquals(emptyList<String>(), actions.events)
        assertEquals("and asks for no room", emptyList<RectPx?>(), actions.reaches)
    }

    @Test
    fun nothingAnswersATouchWhileTheIslandRests() {
        settings = IslandSettings(showIdlePill = true)
        start(IslandSamples.snapshot(SampleState.IDLE))
        compose.onRoot().performTouchInput {
            down(Offset(display.widthPx / 2f + dp(30f), dp(14f)))
            moveBy(Offset(dp(0f), dp(80f)))
            up()
        }
        rest(100L)
        assertEquals(emptyList<String>(), actions.events)
        assertEquals(emptyList<RectPx?>(), actions.reaches)
    }

    @Test
    fun aCardThatOpenedUnderAFingerIgnoresTapsUntilAQuarterSecondAfterItSettles() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        compose.onNode(state("Compact")).performTouchInput {
            down(center)
            moveBy(Offset(dp(0f), dp(40f)))
            moveBy(Offset(dp(0f), dp(60f)))
            up()
        }
        snapshot = IslandSamples.snapshot(SampleState.EXPANDED_TIMER)
        rest(100L)
        actions.events.clear()

        val button = compose.onNodeWithContentDescription("Cancel")
        button.performTouchInput { click() }
        rest(1_500L)
        assertEquals("still opening", emptyList<String>(), actions.events)
        button.performTouchInput { click() }
        rest(50L)
        assertEquals("only just settled", emptyList<String>(), actions.events)

        ShadowSystemClock.advanceBy(Duration.ofMillis(300L))
        button.performTouchInput { click() }
        rest(50L)
        assertEquals(listOf("action:sample:timer:clear"), actions.events)
    }

    @Test
    fun everyGestureHasAnActionForAScreenReader() {
        fun labels(description: String) = compose.onNode(state(description)).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].map { it.label }

        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        assertEquals(listOf("Expand", "Open", "Hide"), labels("Compact"))
        compose.onNode(state("Compact")).performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(listOf("longPress"), actions.events)

        snapshot = IslandSamples.snapshot(SampleState.MULTIPLE)
        rest()
        assertEquals(listOf("Expand", "Open", "Switch activity", "Hide"), labels("Compact"))

        snapshot = IslandSamples.snapshot(SampleState.EXPANDED_TIMER)
        rest()
        assertEquals(listOf("Collapse", "Open"), labels("Expanded"))
        actions.events.clear()
        val card = compose.onNode(state("Expanded")).fetchSemanticsNode()
        card.config[SemanticsActions.CustomActions].forEach { it.action() }
        assertEquals(listOf("swipe:UP", "open"), actions.events)

        // A pop up with nothing behind it and nothing more to show can only go.
        snapshot = IslandSamples.snapshot(SampleState.ALERT)
        rest()
        assertEquals(listOf("Dismiss"), labels("Pop up"))

        snapshot = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlertWithMore)
        rest()
        assertEquals(listOf("Expand", "Open", "Dismiss"), labels("Pop up"))
    }

    @Test
    fun aPopUpPulledOpenShowsItsButtonsAsSoonAsLettingGoWouldOpenIt() {
        start(Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlertWithMore))
        compose.onAllNodes(hasContentDescription("Reply")).assertCountEquals(0)
        val body = compose.onNode(state("Pop up"))
        body.performTouchInput {
            down(Offset(centerX, dp(4f)))
            moveBy(Offset(dp(0f), dp(40f)))
            moveBy(Offset(dp(0f), dp(60f)))
        }
        rest(600L)
        compose.onNodeWithContentDescription("Reply").assertExists()
        body.performTouchInput { up() }
        rest(50L)
        assertEquals(listOf("commit", "swipe:DOWN"), actions.events)

        // The host answers with the opened pop up, which is the same thing a little taller.
        snapshot = snapshot.copy(alertOpened = true)
        rest()
        compose.onNodeWithContentDescription("Reply").assertExists()
        assertTrue(snapshot.alertOpened && IslandLayouts.target(snapshot, display, settings).pill.height > IslandLayouts.target(snapshot.copy(alertOpened = false), display, settings).pill.height)
    }

    @Test
    fun theOneButtonOfAStatusRidesInTheWingAndReportsItsAction() {
        val snapshot = Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.torchWithActions))
        start(snapshot)
        val layout = IslandLayouts.target(snapshot, display, settings)
        assertTrue("a status with one button stays one row tall", layout.body.isEmpty)
        compose.onNodeWithContentDescription("Turn off").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:off"), actions.events)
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

    // region A first bubble that carries a reading

    /** The bubbles, which are the only things in the scene that offer "Show". */
    private val bubble = SemanticsMatcher("is a bubble") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == "Show"
    }

    private fun bubbleSizes() = compose.onAllNodes(bubble).fetchSemanticsNodes().map { it.size }

    @Test
    fun aTimerInTheFirstBubbleIsACapsuleWithItsCountdownAndStillSelects() {
        val several = IslandSamples.snapshot(SampleState.MULTIPLE)
        start(several)
        val target = IslandLayouts.target(several, display, settings)
        val first = target.bubbles[0]
        assertTrue("the layout widens the first bubble: $first", first.width > first.height * 1.5f)
        val timer = several.sourcesById.getValue(several.bubbleIds[0]).content
        assertEquals(timer.accessory, bubbleReading(timer.accessory, first, target.density))
        // Drawn at the size the layout gave it, and the second bubble beside it is still round.
        val sizes = bubbleSizes()
        assertEquals(2, sizes.size)
        assertEquals(first.width, sizes[0].width.toFloat(), 1f)
        assertEquals(first.height, sizes[0].height.toFloat(), 1f)
        assertEquals(sizes[1].height, sizes[1].width)
        // Tapped at its far end, where a circle would not have reached.
        compose.onNodeWithContentDescription("Pasta").performTouchInput { click(Offset(width - dp(6f), centerY)) }
        rest(100L)
        assertEquals(listOf("bubble:sample:timer"), actions.events)
    }

    @Test
    fun aPrivateActivityInTheFirstBubbleStaysACircleOnALockedPhone() {
        val several = Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(), IslandSamples.timer().copy(sensitive = true)))
        start(several)
        assertTrue(bubbleSizes().single().let { it.width > it.height })
        locked = true
        rest()
        val sizes = bubbleSizes()
        assertEquals(1, sizes.size)
        assertEquals("nothing of its reading is left to widen for", sizes[0].height, sizes[0].width)
        val round = IslandLayouts.target(several, display, settings, locked = true).bubbles[0]
        assertEquals(round.height, round.width, 0.5f)
    }

    @Test
    fun aBubbleShowsAReadingOnlyWhereItWasGivenTheRoom() {
        val round = RectPx(0f, 0f, 36f, 36f)
        val wide = RectPx(0f, 0f, 70f, 36f)
        val countdown = dev.luinbytes.dynamicisland.core.IslandAccessory.Countdown(60_000L)
        assertEquals(null, bubbleReading(countdown, round, 1f))
        assertEquals(countdown, bubbleReading(countdown, wide, 1f))
        // What a pill draws as a picture is never spelled out, however wide the bubble.
        assertEquals(null, bubbleReading(dev.luinbytes.dynamicisland.core.IslandAccessory.Waveform(animating = true), wide, 1f))
        assertEquals(null, bubbleReading(dev.luinbytes.dynamicisland.core.IslandAccessory.None, wide, 1f))
    }

    @Test
    fun aBubbleThatLosesItsReadingClosesIntoACircle() {
        val now = android.os.SystemClock.elapsedRealtime()
        val running = Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(now), IslandSamples.timer(now)))
        start(running)
        assertTrue(bubbleSizes().single().let { it.width > it.height })
        // Calm motion too: the width is simply there.
        snapshot = Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(now), IslandSamples.download()))
        rest()
        assertEquals(bubbleSizes().single().height, bubbleSizes().single().width)
        settings = settings.copy(motion = IslandMotion.REDUCED)
        snapshot = running
        rest(400L)
        assertTrue(bubbleSizes().single().let { it.width > it.height })
    }

    // endregion

    @Test
    fun lockedDeviceShowsOnlyWhoASensitiveActivityIsFrom() {
        locked = true
        start(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.messageWithActions)))
        // Read as it is drawn: the app's name and the "1 new" beside the camera.
        compose.onNode(state("Expanded") and hasContentDescription("Messages, 1 new")).assertExists()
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

    // region Pressed buttons that wait for their app

    private fun waiting(snapshot: IslandSnapshot, vararg actionIds: String) =
        snapshot.copy(pendingActions = actionIds.map { dev.luinbytes.dynamicisland.core.pendingKey("case:0", it) }.toSet())

    private val disabledButton = SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled)

    @Test
    fun aWaitingButtonSaysSoAndCannotBePressedAgain() {
        val card = Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.downloadWithActions))
        start(card)
        compose.onNodeWithContentDescription("Pause").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:pause"), actions.events)

        snapshot = waiting(card, "pause")
        rest(300L)
        compose.onNode(hasContentDescription("Pause") and state(PENDING_STATE) and disabledButton).assertExists()
        // The button beside it is as it was.
        compose.onNode(hasContentDescription("Cancel") and disabledButton).assertDoesNotExist()
        actions.events.clear()
        compose.onNodeWithContentDescription("Pause").performTouchInput { click() }
        compose.onNodeWithContentDescription("Pause").performTouchInput { click() }
        rest(100L)
        // Not passed on as a press, and not fallen through to the card as a tap either.
        assertEquals(emptyList<String>(), actions.events)
        compose.onNodeWithContentDescription("Cancel").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:cancel"), actions.events)

        // The app has answered: the button is a button again.
        snapshot = card
        rest(300L)
        compose.onNode(hasContentDescription("Pause") and disabledButton).assertDoesNotExist()
        actions.events.clear()
        compose.onNodeWithContentDescription("Pause").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:pause"), actions.events)
    }

    @Test
    fun aButtonThatIsSwitchedOffIsNotCalledWorking() {
        val off = Cases.downloadWithActions.let { it.copy(actions = it.actions.map { action -> action.copy(enabled = action.id != "pause") }) }
        start(waiting(Cases.snapshot(IslandPresentation.EXPANDED, listOf(off)), "pause"))
        compose.onNode(hasContentDescription("Pause") and disabledButton).assertExists()
        compose.onAllNodes(state(PENDING_STATE)).assertCountEquals(0)
    }

    @Test
    fun aLabelTheAppSwapsFadesInPlaceAndTheButtonKeepsWorking() {
        val card = Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.downloadWithActions))
        start(waiting(card, "pause"))
        val before = IslandLayouts.target(snapshot, display, settings)
        val resumed = Cases.downloadWithActions.let {
            it.copy(actions = it.actions.map { action -> if (action.id == "pause") action.copy(label = "Resume", glyph = IslandGlyph.PLAY) else action })
        }
        snapshot = Cases.snapshot(IslandPresentation.EXPANDED, listOf(resumed))
        rest(600L)
        assertEquals("the card does not change size for a new label", before.pill, IslandLayouts.target(snapshot, display, settings).pill)
        compose.onAllNodes(hasContentDescription("Pause")).assertCountEquals(0)
        compose.onNodeWithContentDescription("Resume").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:pause"), actions.events)
    }

    @Test
    fun theButtonAtTheEndOfAWingAndTheRoundOnesWaitTheSameWay() {
        val wing = Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.torchWithActions))
        start(waiting(wing, "off"))
        compose.onNode(hasContentDescription("Turn off") and state(PENDING_STATE) and disabledButton).assertExists()
        compose.onNodeWithContentDescription("Turn off").performTouchInput { click() }
        rest(100L)
        assertEquals(emptyList<String>(), actions.events)

        snapshot = waiting(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.incomingCall())), "answer")
        generation++
        rest()
        compose.onNode(hasContentDescription("Answer") and state(PENDING_STATE) and disabledButton).assertExists()
        compose.onNodeWithContentDescription("Answer").performTouchInput { click() }
        rest(100L)
        assertEquals(emptyList<String>(), actions.events)
        compose.onNodeWithContentDescription("Decline").performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("action:case:0:decline"), actions.events)
    }

    @Test
    fun aRingingCallsPopUpShowsItsWaitingButtonToo() {
        val ringing = IslandAlert("case:ring", Cases.incomingCall(), sourceId = "case:0")
        start(waiting(Cases.snapshot(IslandPresentation.ALERT, listOf(Cases.incomingCall()), alert = ringing), "answer"))
        compose.onNode(hasContentDescription("Answer") and state(PENDING_STATE) and disabledButton).assertExists()
    }

    @Test
    fun aPrivateCallKeepsItsButtonsAndHidesTheCallerOnALockedPhone() {
        val call = Cases.incomingCall().copy(sensitive = true)
        locked = true
        start(Cases.snapshot(IslandPresentation.ALERT, listOf(call), alert = IslandAlert("case:ring", call, sourceId = "case:0")))
        for (shown in listOf(snapshot, Cases.snapshot(IslandPresentation.EXPANDED, listOf(call)))) {
            snapshot = shown
            generation++
            rest()
            compose.onNodeWithContentDescription("Decline").assertExists()
            compose.onAllNodesWithText(call.title, substring = true).assertCountEquals(0)
            compose.onAllNodesWithContentDescription(call.title, substring = true).assertCountEquals(0)
            compose.onNodeWithContentDescription("Answer").performTouchInput { click() }
            rest(100L)
        }
        assertEquals(listOf("action:case:0:answer", "action:case:0:answer"), actions.events)

        // Without a button there is nothing to open a card for.
        snapshot = Cases.snapshot(IslandPresentation.EXPANDED, listOf(call.copy(actions = emptyList())))
        rest()
        assertTrue(settled.last().body.isEmpty)
    }

    @Test
    fun musicButtonsNeverWait() {
        // The player answers a press itself, and its row has no waiting look.
        val playing = IslandSamples.snapshot(SampleState.EXPANDED_MEDIA)
        val id = playing.expandedSourceId!!
        start(playing.copy(pendingActions = setOf(dev.luinbytes.dynamicisland.core.pendingKey(id, "toggle"))))
        compose.onAllNodes(state(PENDING_STATE)).assertCountEquals(0)
        compose.onNodeWithContentDescription("Pause").performTouchInput { click() }
        rest(100L)
        assertEquals(1, actions.events.size)
    }

    // endregion
}
