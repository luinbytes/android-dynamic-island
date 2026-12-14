package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandSwipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeRulesTest {
    // One pixel per dp keeps the numbers readable.
    private val rules = SwipeRules(swipeX = 24f, swipeY = 20f, deliberateX = 56f, flingX = 800f)

    @Test
    fun aShortSidewaysSwipeSwitchesWhenThereIsSomethingToSwitchTo() {
        assertEquals(IslandSwipe.LEFT, rules.onMove(-30f, 2f, deliberate = false))
        assertEquals(IslandSwipe.RIGHT, rules.onMove(30f, 2f, deliberate = false))
    }

    @Test
    fun hidingTheOnlyActivityNeedsALongerTravel() {
        assertNull(rules.onMove(-40f, 2f, deliberate = true))
        assertEquals(IslandSwipe.LEFT, rules.onMove(-56f, 2f, deliberate = true))
    }

    @Test
    fun orAFlingInTheSameDirection() {
        assertEquals(IslandSwipe.RIGHT, rules.onLift(30f, 2f, velocityX = 1200f, deliberate = true))
        assertNull("too slow", rules.onLift(30f, 2f, velocityX = 300f, deliberate = true))
        assertNull("flung back the other way", rules.onLift(30f, 2f, velocityX = -1200f, deliberate = true))
        assertNull("not far enough to be sideways", rules.onLift(10f, 2f, velocityX = 1200f, deliberate = true))
    }

    @Test
    fun aPullDownStillWinsWhileASidewaysSwipeIsUndecided() {
        assertNull(rules.onMove(-30f, 10f, deliberate = true))
        assertEquals(IslandSwipe.DOWN, rules.onMove(-30f, 35f, deliberate = true))
    }

    @Test
    fun liftingAfterAnUndecidedSidewaysMoveIsNotATap() {
        assertFalse(rules.isTap(-30f, 0f))
        assertTrue(rules.isTap(5f, 5f))
    }
}
