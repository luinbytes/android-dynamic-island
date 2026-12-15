package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a screen reader is told, and when: the phone's own pop ups as they arrive, and nothing twice. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class ScreenReaderSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var settings by mutableStateOf(IslandSettings())
    private var locked by mutableStateOf(false)

    private fun start(initial: IslandSnapshot) {
        compose.mainClock.autoAdvance = false
        snapshot = initial
        compose.setContent {
            SceneFrame(DevicePresets.centerHole, snapshot, settings, RecordingActions(), locked, backdrop = false)
        }
        rest()
    }

    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)
    private val liveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    private fun body(stateText: String) = compose.onNode(state(stateText)).fetchSemanticsNode().config

    private fun described(stateText: String): String =
        body(stateText)[SemanticsProperties.ContentDescription].joinToString(", ")

    private val charging = IslandAlert("device:charging", IslandSamples.chargingAlert(), announce = true)

    private fun popUp(alert: IslandAlert) = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = alert)

    @Test
    fun aPopUpOfThePhonesOwnIsReadOutPolitelyWithItsValue() {
        start(popUp(charging))
        val config = body("Pop up")
        assertEquals(LiveRegionMode.Polite, config.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals("Charging, 54%", described("Pop up"))
        compose.onAllNodes(liveRegion).assertCountEquals(1)
    }

    @Test
    fun anAppsPopUpIsNotReadOutASecondTime() {
        start(popUp(Cases.messageAlert))
        compose.onNode(state("Pop up")).assertExists()
        compose.onAllNodes(liveRegion).assertCountEquals(0)
        // The same pop up from the phone itself would be: only the mark differs.
        snapshot = popUp(Cases.messageAlert.copy(announce = true))
        rest()
        compose.onAllNodes(liveRegion).assertCountEquals(1)
    }

    @Test
    fun aPillAndACardAreNeverReadOutOnTheirOwn() {
        start(IslandSamples.snapshot(SampleState.COMPACT_TIMER))
        compose.onAllNodes(liveRegion).assertCountEquals(0)
        snapshot = IslandSamples.snapshot(SampleState.EXPANDED_TIMER)
        rest()
        compose.onNode(state("Expanded")).assertExists()
        compose.onAllNodes(liveRegion).assertCountEquals(0)
        snapshot = IslandSamples.snapshot(SampleState.MULTIPLE)
        rest()
        compose.onAllNodes(liveRegion).assertCountEquals(0)
    }

    @Test
    fun aLockedPrivatePopUpIsDescribedByItsAppAndNothingItSays() {
        locked = true
        start(popUp(Cases.messageAlert.copy(content = Cases.message)))
        val words = described("Pop up")
        assertEquals("Messages, 1 new", words)
        assertFalse(words.contains("Priya") || words.contains("late"))
        compose.onAllNodes(liveRegion).assertCountEquals(0)
    }
}
