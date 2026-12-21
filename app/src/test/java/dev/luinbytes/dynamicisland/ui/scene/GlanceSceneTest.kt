package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSelectionOrigin
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.PRIVATE_EVENT_TITLE
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The pull down glance in the scene: the camera answers a pull and a hold when nothing is
 * live, even with no resting pill drawn, and the open card says what it shows.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class GlanceSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf<DisplaySpec>(DevicePresets.centerHole)
    private var snapshot by mutableStateOf(idle(null))
    private var settings by mutableStateOf(IslandSettings())
    private var locked by mutableStateOf(false)
    private val actions = RecordingActions()

    private fun start(initial: IslandSnapshot) {
        compose.mainClock.autoAdvance = false
        snapshot = initial
        compose.setContent { SceneFrame(display, snapshot, settings, actions, locked, backdrop = false) }
        rest()
    }

    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    private fun dp(value: Float): Float = value * display.density

    @Test
    fun aPullOnTheCameraGrowsTheGlanceOutOfItWithNoPillDrawn() {
        start(idle(glance))
        val camera = compose.onNodeWithContentDescription(GLANCE_SPOKEN)
        val resting = camera.fetchSemanticsNode().size.height
        camera.performTouchInput {
            down(center)
            moveBy(Offset(0f, dp(30f)))
        }
        rest(50L)
        assertTrue("the body follows the finger out of the camera", camera.fetchSemanticsNode().size.height > resting)
        camera.performTouchInput {
            moveBy(Offset(0f, dp(60f)))
            up()
        }
        rest(100L)
        assertEquals(listOf("commit", "swipe:DOWN"), actions.events)
    }

    @Test
    fun aShortPullSpringsBackAndDoesNothing() {
        start(idle(glance))
        val camera = compose.onNodeWithContentDescription(GLANCE_SPOKEN)
        val resting = camera.fetchSemanticsNode().size.height
        camera.performTouchInput {
            down(center)
            moveBy(Offset(0f, dp(12f)))
            up()
        }
        rest()
        assertEquals(emptyList<String>(), actions.events)
        assertEquals(resting, camera.fetchSemanticsNode().size.height)
    }

    @Test
    fun aHoldOnTheCameraOpensItToo() {
        start(idle(glance))
        compose.onNodeWithContentDescription(GLANCE_SPOKEN).performTouchInput { down(center) }
        rest(1_000L)
        assertEquals(listOf("longPress"), actions.events)
        compose.onNodeWithContentDescription(GLANCE_SPOKEN).performTouchInput { up() }
    }

    @Test
    fun aScreenReaderOpensItAsAPullDoes() {
        start(idle(glance))
        compose.onNodeWithContentDescription(GLANCE_SPOKEN).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("swipe:DOWN"), actions.events)
    }

    @Test
    fun withNoGlanceTheCameraAnswersNothing() {
        start(idle(null))
        compose.onAllNodesWithContentDescription(GLANCE_SPOKEN).assertCountEquals(0)
    }

    @Test
    fun theOpenCardSaysTheDateTheEventAndEachBattery() {
        start(open(glance))
        val label = cardLabel()
        assertTrue(label, label.startsWith("Mon 21 Dec, Standup at 10:30"))
        assertTrue(label, label.contains("Phone 82%"))
        assertTrue(label, label.contains("Headphones 18%, low"))
    }

    @Test
    fun aLockedPhoneSaysOnlyWhenAPrivateEventStarts() {
        locked = true
        start(open(glance.copy(event = IslandGlance.Event("Doctor", "16:00", private = true))))
        val label = cardLabel()
        assertTrue(label, label.contains("$PRIVATE_EVENT_TITLE at 16:00"))
        assertFalse(label, label.contains("Doctor"))
    }

    @Test
    fun itOpensAndClosesInEveryMotion() {
        start(idle(glance))
        for (motion in IslandMotion.entries) {
            settings = IslandSettings(motion = motion)
            snapshot = open(glance)
            rest()
            assertTrue("$motion opens", cardLabel().startsWith("Mon 21 Dec"))
            snapshot = idle(glance)
            rest()
            compose.onAllNodesWithContentDescription("Mon 21 Dec", substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun theCardIsAsSmallAsTheMockupAndCoversTheCamera() {
        start(open(glance))
        val target = IslandLayouts.target(snapshot, display, settings)
        val wide = target.pill.width / target.density
        assertTrue("$wide dp", wide < 260f)
        val sensor = target.sensor!!
        assertTrue(target.pill.left <= sensor.left && target.pill.right >= sensor.right)
    }

    private fun cardLabel(): String =
        compose.onNodeWithContentDescription("Mon 21 Dec", substring = true).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()

    private companion object {
        val glance = IslandGlance(
            date = "Mon 21 Dec",
            event = IslandGlance.Event("Standup", "10:30"),
            batteries = listOf(
                IslandGlance.Battery(IslandGlance.Device.PHONE, 82),
                IslandGlance.Battery(IslandGlance.Device.HEADPHONES, 18),
            ),
        )

        fun idle(glance: IslandGlance?) = IslandSnapshot(
            version = 1L,
            policyVersion = IslandStateEngine.POLICY_VERSION,
            sourcesById = emptyMap(),
            visibleIds = emptyList(),
            selectedId = null,
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
            presentation = IslandPresentation.IDLE,
            expandedSourceId = null,
            alert = null,
            queuedCount = 0,
            glance = glance?.source(1L),
        )

        fun open(glance: IslandGlance): IslandSnapshot = idle(glance).pulledOpen(locked = false)!!
    }
}
