package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.RectPx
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

/** The joint between the pill and a bubble on its way in or out: when it is drawn, and what it draws. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class LiquidMergeTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val alone: IslandSnapshot = Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.media()))
    private val several: IslandSnapshot = Cases.snapshot(IslandPresentation.MULTIPLE, listOf(IslandSamples.media(), IslandSamples.timer()))
    private var snapshot by mutableStateOf<IslandSnapshot>(alone)
    private var settings by mutableStateOf(IslandSettings())

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(DevicePresets.pixel9ProXl, snapshot, settings, RecordingActions(), backdrop = false) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2_000L)
    }

    /** How many joints are drawn [millis] into the bubble's way in or out. */
    private fun jointsAfter(next: IslandSnapshot, millis: Long): Int {
        snapshot = next
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        return compose.onAllNodesWithTag(LIQUID_JOINT_TAG).fetchSemanticsNodes().size
    }

    @Test
    fun aBubbleIsJoinedToThePillOnlyOnItsWayInAndOut() {
        start()
        compose.onAllNodesWithTag(LIQUID_JOINT_TAG).assertCountEquals(0)
        assertEquals("on its way in", 1, jointsAfter(several, 80L))
        compose.mainClock.advanceTimeBy(2_000L)
        compose.onAllNodesWithTag(LIQUID_JOINT_TAG).assertCountEquals(0)
        assertEquals("on its way out", 1, jointsAfter(alone, 80L))
        compose.mainClock.advanceTimeBy(2_000L)
        compose.onAllNodesWithTag(LIQUID_JOINT_TAG).assertCountEquals(0)
    }

    @Test
    fun reduceMotionKeepsThePlainScaleIn() {
        settings = IslandSettings(motion = IslandMotion.REDUCED)
        start()
        assertEquals(0, jointsAfter(several, 80L))
    }

    @Test
    fun theSwitchTurnsTheJointOff() {
        settings = IslandSettings(liquidMerge = false)
        start()
        assertEquals(0, jointsAfter(several, 80L))
    }

    @Test
    @Config(sdk = [30])
    fun beforeAndroid13ThereIsNoJoint() {
        start()
        assertEquals(0, jointsAfter(several, 80L))
        assertFalse(LiquidMerge.wanted(enabled = true, reduceMotion = false))
    }

    @Test
    fun theGateNeedsAndroid13TheSwitchAndMotion() {
        assertTrue(LiquidMerge.wanted(enabled = true, reduceMotion = false, sdkInt = 33))
        assertFalse(LiquidMerge.wanted(enabled = true, reduceMotion = false, sdkInt = 32))
        assertFalse(LiquidMerge.wanted(enabled = false, reduceMotion = false, sdkInt = 36))
        assertFalse(LiquidMerge.wanted(enabled = true, reduceMotion = true, sdkInt = 36))
        assertFalse(LiquidMerge.joining(0f))
        assertTrue(LiquidMerge.joining(0.5f))
        assertFalse(LiquidMerge.joining(1f))
        assertFalse("a spring that overshoots is free too", LiquidMerge.joining(1.03f))
    }

    @Test
    fun theShaderProgramCompiles() {
        // The same program a phone compiles. A mistake in it would otherwise only show there.
        // Building it compiles the program and throws on any mistake in it.
        LiquidMergePaint()
        assertFalse(LiquidMerge.broken)
    }

    // region The arithmetic the shader repeats

    private val pill = BodyShape(RectPx(100f, 10f, 200f, 46f), 18f, 18f)
    private val bubble = RectPx(206f, 10f, 242f, 46f)
    private val gap = 6f

    @Test
    fun atRestTheJointDrawsNothingAtAll() {
        // The reach has shrunk to the gap: the two shapes are on their own. What is left in the
        // soft edge of each is under one step of what a screen can show, and by then the joint
        // has faded and is no longer drawn at all.
        assertEquals(gap, LiquidMerge.reachPx(1f, gap, density = 1f), 0f)
        var x = 80f
        while (x <= 260f) {
            var y = 0f
            while (y <= 56f) {
                assertEquals("at $x, $y", 0f, LiquidMerge.cover(x, y, pill, bubble, gap), 1f / 255f)
                y += 0.5f
            }
            x += 0.5f
        }
    }

    @Test
    fun aBubbleThatStartsOutIsJoinedByANeckThatSnapsBeforeItArrives() {
        val between = 203f
        val middle = 28f
        val start = LiquidMerge.reachPx(0.1f, gap, 1f)
        assertTrue("joined in the middle of the gap", LiquidMerge.cover(between, middle, pill, LiquidMerge.scaled(bubble, 1f, 150f), start) > 0.99f)
        // A neck, not a bar: above and below it the background shows.
        assertEquals(0f, LiquidMerge.cover(between, 11f, pill, bubble, start), 0f)
        assertEquals(0f, LiquidMerge.cover(between, 45f, pill, bubble, start), 0f)
        // Snapped: nothing in the middle of the gap for the last part of the way.
        var freeFrom = -1f
        var s = 0f
        while (s <= 1f) {
            val joined = LiquidMerge.cover(between, middle, pill, bubble, LiquidMerge.reachPx(s, gap, 1f)) > 0f
            if (!joined && freeFrom < 0f) freeFrom = s
            if (joined) assertTrue("joined again at $s after it snapped at $freeFrom", freeFrom < 0f)
            s += 0.01f
        }
        assertTrue("snaps between half way and nearly there: $freeFrom", freeFrom in 0.5f..0.95f)
    }

    @Test
    fun theJointLeavesWhatThePillShowsAlone() {
        // Content starts 8 px in from the end of the pill, and a line of text takes the middle
        // 18 px of the row. Even at its strongest the joint does not reach it.
        val reach = LiquidMerge.reachPx(0f, gap, 1f)
        var y = 19f
        while (y <= 37f) {
            assertEquals("at row $y", 0f, LiquidMerge.cover(pill.rect.right - 8f, y, pill, bubble, reach), 0.01f)
            y += 1f
        }
        // And nothing far from the gap, on either shape or off them.
        assertEquals(0f, LiquidMerge.cover(150f, 28f, pill, bubble, reach), 0f)
        assertEquals(0f, LiquidMerge.cover(240f, 28f, pill, bubble, reach), 0f)
        assertEquals(0f, LiquidMerge.cover(203f, 80f, pill, bubble, reach), 0f)
    }

    @Test
    fun theJointFadesOverTheLastStretchAndKeepsToPills() {
        assertEquals(1f, LiquidMerge.strength(0.5f), 0f)
        assertEquals(0f, LiquidMerge.strength(1f), 0f)
        assertTrue(LiquidMerge.strength(0.95f) in 0.4f..0.6f)
        assertEquals(1f, LiquidMerge.pillLike(36f, 36f), 0f)
        assertEquals(1f, LiquidMerge.pillLike(44f, 36f), 0f)
        assertEquals("a card has no side for a drop to come out of", 0f, LiquidMerge.pillLike(120f, 36f), 0f)
        // Only the bubble next to the pill, not one stacked beyond another.
        assertTrue(LiquidMerge.beside(pill.rect, bubble, 1f))
        assertFalse(LiquidMerge.beside(pill.rect, bubble.offset(42f, 0f), 1f))
    }

    @Test
    fun aBubbleGrowsOutOfTheSideThatFacesThePill() {
        val right = LiquidMerge.scaled(bubble, 0.5f, pillCenterX = 150f)
        assertEquals(bubble.left, right.left, 0f)
        assertEquals(18f, right.width, 0.01f)
        assertEquals(bubble.centerY, right.centerY, 0.01f)
        val left = LiquidMerge.scaled(RectPx(58f, 10f, 94f, 46f), 0.5f, pillCenterX = 150f)
        assertEquals(94f, left.right, 0f)
        assertEquals(18f, left.width, 0.01f)
    }

    // endregion
}
