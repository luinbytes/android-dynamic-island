package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandReach
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The slim upright capsule beside the camera of a phone turned on its side, drawn and touched. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class SlimSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val slim = IslandSettings(landscapeMode = LandscapeMode.SLIM)
    private val turned = DevicePresets.landscape(DevicePresets.pixel9ProXl)

    private var display by mutableStateOf(turned)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var settings by mutableStateOf(slim)
    private var generation by mutableStateOf(0)
    private val actions = RecordingActions()
    private val settled = ArrayList<IslandLayout>()

    private fun start(initial: IslandSnapshot, on: DisplaySpec = turned) {
        compose.mainClock.autoAdvance = false
        display = on
        snapshot = initial
        compose.setContent {
            key(generation) {
                SceneFrame(display, snapshot, settings, actions, backdrop = false) { settled += it }
            }
        }
        rest()
    }

    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    private fun pill(content: dev.luinbytes.dynamicisland.core.IslandContent) = Cases.snapshot(IslandPresentation.COMPACT, listOf(content))

    private fun target(of: IslandSnapshot = snapshot) = IslandLayouts.target(of, display, settings)

    // region What it is sized for and what it shows

    @Test
    fun everythingThatCanShowComesOutAsTheOneCapsule() {
        val capsule = IslandLayouts.target(pill(IslandSamples.timer()), turned, slim)
        assertTrue(capsule.isVertical && capsule.visible)
        for (sample in SampleState.entries) {
            val layout = IslandLayouts.target(IslandSamples.snapshot(sample), turned, slim, sample.locked)
            if (IslandSamples.snapshot(sample).presentation == IslandPresentation.IDLE) {
                assertFalse("$sample", layout.visible)
            } else {
                // A card, a pop up, a wing, several at once: no body, no bubbles, the same rectangle.
                assertEquals("$sample", capsule, layout)
            }
        }
    }

    @Test
    fun nothingRestsBesideASideCameraEvenWithTheRestingPillOn() {
        val idle = IslandSamples.snapshot(SampleState.IDLE)
        assertFalse(IslandLayouts.target(idle, turned, slim.copy(showIdlePill = true)).visible)
        assertFalse(IslandLayouts.home(turned, slim.copy(showIdlePill = true)).visible)
    }

    @Test
    fun aDragLeadsNowhereSoNothingIsPreviewed() {
        for (sample in SampleState.entries) {
            assertEquals("$sample", IslandReach.None, IslandLayouts.reach(IslandSamples.snapshot(sample), turned, slim, sample.locked))
        }
        // Upright, the same settings preview as they always did.
        val upright = IslandLayouts.reach(IslandSamples.snapshot(SampleState.COMPACT_TIMER), DevicePresets.pixel9ProXl, slim)
        assertNotNull(upright.opened)
    }

    @Test
    fun theStageIsTheActivityOrForAsLongAsItLastsThePopUp() {
        val timer = pill(IslandSamples.timer())
        val compact = resolveStage(timer, target(timer), false)!!
        assertEquals(StageFamily.COMPACT, compact.family)
        assertEquals("case:0", compact.sourceId)
        assertNull(compact.plan)
        assertEquals(0, compact.uncounted)

        // A card that was open when the phone was turned is the same capsule, and the same thing.
        val card = Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.timer()))
        assertEquals(compact.key, resolveStage(card, target(card), false)!!.key)

        // A pop up takes the capsule for itself, with nothing of a card about it.
        val popUp = Cases.snapshot(IslandPresentation.ALERT, listOf(IslandSamples.media()), alert = Cases.messageAlert)
        val alert = resolveStage(popUp, target(popUp), false)!!
        assertEquals(StageFamily.COMPACT, alert.family)
        assertEquals(Cases.messageAlert.id, alert.id)
        assertEquals(Cases.messageAlert.content.icon, alert.content.icon)
        assertNull(alert.plan)
        assertFalse(alert.isWing)
        assertFalse(alert.composing)
        assertTrue(alert.key != compact.key)

        // Several activities: the selected one, and no count on it.
        val several = Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(), IslandSamples.timer()), queued = 3)
        assertEquals(0, resolveStage(several, target(several), false)!!.uncounted)

        assertNull(resolveStage(IslandSamples.snapshot(SampleState.IDLE), target(IslandSamples.snapshot(SampleState.IDLE)), false))
    }

    @Test
    fun aPrivateActivityOnALockedPhoneKeepsOnlyWhatMayBeSeen() {
        val private = pill(IslandSamples.timer().copy(sensitive = true))
        val stage = resolveStage(private, IslandLayouts.target(private, turned, slim, true), true)!!
        assertFalse(stage.content.title == IslandSamples.timer().title)
        assertEquals(IslandSamples.timer().copy(sensitive = true).let { it.icon }, stage.content.icon)
    }

    @Test
    fun onlyAPopUpBesideASideCameraPulsesAndOncePerPopUp() {
        val popUp = Cases.snapshot(IslandPresentation.ALERT, listOf(IslandSamples.media()), alert = Cases.messageAlert)
        assertEquals(Cases.messageAlert.id, slimPulseKey(popUp, target(popUp)))
        // The same pop up updating is the same key: no second pulse.
        assertEquals(slimPulseKey(popUp, target(popUp)), slimPulseKey(popUp.copy(version = 9L), target(popUp)))
        val timer = pill(IslandSamples.timer())
        assertNull(slimPulseKey(timer, target(timer)))
        // Upright, a pop up is a card and nothing pulses.
        assertNull(slimPulseKey(popUp, IslandLayouts.target(popUp, DevicePresets.pixel9ProXl, slim)))
        assertTrue(SLIM_PULSE_SCALE in 1.01f..1.1f)
    }

    @Test
    fun theSlotUnderTheCameraShowsARingOnlyForAnAmount() {
        val ring = IslandProgress.Fraction(0.4f)
        val base = IslandSamples.media().copy(progress = null, accessory = IslandAccessory.None)
        assertEquals(ring, slimRing(base.copy(accessory = IslandAccessory.Ring(ring))))
        assertEquals(ring, slimRing(base.copy(progress = ring)))
        val timed = IslandProgress.Timed(0L, 60_000L)
        assertEquals(timed, slimRing(base.copy(progress = timed, accessory = IslandAccessory.Countdown(60_000L))))
        // An activity's own ring wins over its bar.
        assertEquals(ring, slimRing(base.copy(progress = timed, accessory = IslandAccessory.Ring(ring))))
        // Words, clocks, bars that dance, an amount nobody knows and a track's position get the dot.
        assertNull(slimRing(base))
        assertNull(slimRing(base.copy(accessory = IslandAccessory.Label("54%"))))
        assertNull(slimRing(base.copy(accessory = IslandAccessory.Waveform(animating = true))))
        assertNull(slimRing(base.copy(progress = IslandProgress.Indeterminate)))
        assertNull(slimRing(base.copy(progress = IslandProgress.Playback(1_000L, 9_000L, 1f, 0L, true))))
    }

    // endregion

    // region Drawn and touched

    private fun body() = compose.onNode(state("Slim"))

    @Test
    fun theCapsuleIsDrawnWhereTheLayoutSaysAndSettlesOnce() {
        start(pill(IslandSamples.timer()))
        val layout = target()
        assertEquals(listOf(layout), settled)
        val bounds = body().fetchSemanticsNode().boundsInRoot
        assertEquals(layout.pill.left, bounds.left, 1f)
        assertEquals(layout.pill.top, bounds.top, 1f)
        assertEquals(layout.pill.width, bounds.width, 1f)
        assertEquals(layout.pill.height, bounds.height, 1f)
        // The ring or the dot sits in the slot under the camera.
        val mark = compose.onNodeWithTag(SLIM_MARK_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(layout.trailing.top, mark.top, 1f)
        assertEquals(layout.trailing.height, mark.height, 1f)
        // No bubbles, however many activities there are.
        snapshot = Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(), IslandSamples.timer(), IslandSamples.download()))
        rest()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).assertCountEquals(1)
    }

    @Test
    fun aTapOpensTheAppAndNeverExpands() {
        start(pill(IslandSamples.timer()))
        body().performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("open"), actions.events)
        // The finger was reported, and no room was asked for: nothing can be dragged.
        assertEquals(listOf(true, false), actions.touches)
        assertTrue(actions.reaches.isEmpty())
    }

    @Test
    fun aTapOnAPopUpInTheCapsuleOpensToo() {
        start(Cases.snapshot(IslandPresentation.ALERT, listOf(IslandSamples.media()), alert = Cases.messageAlert))
        body().performTouchInput { click() }
        rest(100L)
        assertEquals(listOf("open"), actions.events)
    }

    @Test
    fun aHoldAndEverySwipeDoNothing() {
        start(pill(IslandSamples.timer()))
        val d = turned.density
        body().performTouchInput { down(center) }
        rest(1_500L)
        body().performTouchInput { up() }
        rest(100L)
        // Resting is not a hold here; the lift is still the tap it started as.
        assertEquals(listOf("open"), actions.events)

        actions.events.clear()
        for (end in listOf(Offset(200f * d, 0f), Offset(-30f * d, 0f), Offset(0f, 120f * d), Offset(0f, -120f * d))) {
            body().performTouchInput {
                down(center)
                moveBy(end / 2f)
                moveBy(end / 2f)
                up()
            }
            rest(600L)
        }
        assertTrue("${actions.events}", actions.events.isEmpty())
        assertTrue(actions.droppedSwipes.isEmpty())
        // The body never followed a finger: it is where it was.
        assertEquals(target().pill.top, body().fetchSemanticsNode().boundsInRoot.top, 1f)
        assertEquals(target().pill.height, body().fetchSemanticsNode().boundsInRoot.height, 1f)
    }

    @Test
    fun aTouchBesideTheCapsuleIsNotItsOwn() {
        start(pill(IslandSamples.timer()))
        val pill = target().pill
        val d = turned.density
        compose.onRoot().performTouchInput { click(Offset(pill.right + 40f * d, pill.centerY)) }
        rest(100L)
        assertFalse(actions.events.contains("open"))
        // Just past the edge still counts: the capsule is narrower than a finger.
        compose.onRoot().performTouchInput { click(Offset(pill.right + 5f * d, pill.centerY)) }
        rest(100L)
        assertEquals(listOf("open"), actions.events)
    }

    @Test
    fun aScreenReaderGetsTheOneActionThereIs() {
        start(pill(IslandSamples.timer()))
        val node = body().fetchSemanticsNode()
        assertNull(node.config.getOrNull(SemanticsActions.CustomActions))
        assertNull(node.config.getOrNull(SemanticsActions.OnLongClick))
        assertEquals("Open", node.config[SemanticsActions.OnClick].label)
        body().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("open"), actions.events)
    }

    @Test
    fun turningThePhoneBackUprightBringsThePillBack() {
        start(pill(IslandSamples.timer()))
        body().assertExists()
        display = DevicePresets.pixel9ProXl
        generation++
        rest()
        compose.onNode(state("Compact")).assertExists()
        compose.onNode(state("Slim")).assertDoesNotExist()
    }

    @Test
    fun withoutASideHoleSlimDrawsNothing() {
        start(pill(IslandSamples.timer()), DevicePresets.landscape(DevicePresets.wideNotch))
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).assertCountEquals(0)
        assertNull(resolveStage(snapshot, target(), false))
    }

    @Test
    fun calmMotionAndAPopUpStillSettle() {
        settings = slim.copy(motion = IslandMotion.REDUCED)
        start(pill(IslandSamples.media()))
        settled.clear()
        snapshot = Cases.snapshot(IslandPresentation.ALERT, listOf(IslandSamples.media()), alert = Cases.messageAlert)
        rest()
        // The same rectangle, so nothing new to report, and nothing left running.
        assertTrue(settled.isEmpty())
        body().assertExists()
    }

    // endregion

    // region The host

    @Test
    fun theHostHidesInLandscapeOnlyWhereTheChoiceLeavesNothingToDraw() {
        val notch = DevicePresets.landscape(DevicePresets.wideNotch)
        val hide = IslandSettings()
        val full = IslandSettings(landscapeMode = LandscapeMode.FULL)
        for (display in listOf(turned, notch, DevicePresets.landscapeReversed(DevicePresets.pixel9ProXl))) {
            assertTrue(IslandOverlay.landscapeHides(display, hide))
            assertFalse(IslandOverlay.landscapeHides(display, full))
        }
        assertFalse(IslandOverlay.landscapeHides(turned, slim))
        assertFalse(IslandOverlay.landscapeHides(DevicePresets.landscapeReversed(DevicePresets.pixel9ProXl), slim))
        assertTrue(IslandOverlay.landscapeHides(notch, slim))
        // Upright, and on a screen too large to count, no choice hides anything.
        for (mode in LandscapeMode.entries) {
            val settings = IslandSettings(landscapeMode = mode)
            assertFalse(IslandOverlay.landscapeHides(DevicePresets.pixel9ProXl, settings))
            assertFalse(IslandOverlay.landscapeHides(DevicePresets.landscape(DevicePresets.foldableInner), settings))
        }
        assertEquals("Hidden in landscape", IslandOverlay.landscapeReason(hide))
        assertTrue(IslandOverlay.landscapeReason(slim).startsWith("Hidden in landscape. Slim needs"))
    }

    @Test
    fun theTouchTargetIsAtLeastAFingerWide() {
        val layout = target(pill(IslandSamples.timer()))
        val slop = slimHitSlop(layout.pill, turned.density)
        assertTrue(layout.pill.width + 2f * slop.x >= GestureRules.MIN_TARGET_DP * turned.density)
        assertEquals(GestureRules.HIT_SLOP_DP * turned.density, slop.y, 0.01f)
        // On the narrowest capsule there can be, 30 dp, the sideways reach is what makes it a finger wide.
        val narrow = dev.luinbytes.dynamicisland.geometry.RectPx(10f, 100f, 40f, 186f)
        assertEquals(9f, slimHitSlop(narrow, 1f).x, 0.01f)
    }

    // endregion

    @Test
    fun aPopUpOfThePhonesOwnIsReadOutFromTheCapsuleToo() {
        val charging = IslandAlert("device:charging", IslandSamples.chargingAlert(), announce = true)
        start(Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = charging))
        assertTrue(target().isVertical)
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertExists()
        snapshot = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlert)
        rest()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assertDoesNotExist()
    }
}
