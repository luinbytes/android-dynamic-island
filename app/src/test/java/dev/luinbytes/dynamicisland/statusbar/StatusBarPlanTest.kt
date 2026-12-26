package dev.luinbytes.dynamicisland.statusbar

import dev.luinbytes.dynamicisland.geometry.RectPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusBarPlanTest {
    private fun zones(vararg obstacles: RectPx, dot: RectPx? = null) =
        StatusBarPlan.zones(1000f, 100f, padPx = 50f, gapPx = 10f, obstacles.toList(), dot)

    private val camera = RectPx(470f, 20f, 530f, 80f)

    @Test
    fun bothSidesEndAtTheIsland() {
        assertEquals(BarZone(50f, 460f) to BarZone(540f, 950f), zones(camera))
        assertEquals(BarZone(50f, 290f) to BarZone(710f, 950f), zones(camera, RectPx(300f, 10f, 700f, 90f)))
    }

    @Test
    fun bubblesTakeRoomToo() = assertEquals(640f, zones(camera, RectPx(560f, 10f, 630f, 90f)).second.left)

    @Test
    fun whatHangsBelowTheBarTakesNone() = assertEquals(zones(camera), zones(camera, RectPx(100f, 120f, 900f, 400f)))

    @Test
    fun aCardAcrossTheScreenLeavesNothing() {
        val (left, right) = zones(RectPx(20f, 10f, 980f, 500f))
        assertEquals(0f, left.width)
        assertEquals(0f, right.width)
    }

    @Test
    fun aCornerCameraLeavesRoomForBothSides() {
        for (corner in listOf(RectPx(40f, 20f, 100f, 80f), RectPx(900f, 20f, 960f, 80f))) {
            val (left, right) = zones(corner)
            assertTrue(left.width > 350f && right.width > 350f)
            assertFalse(listOf(left, right).any { it.left < corner.right && corner.left < it.right })
        }
    }

    @Test
    fun thePrivacyDotIsNeverDrawnOver() {
        val dot = RectPx(930f, 40f, 950f, 60f)
        assertEquals(BarZone(50f, 460f) to BarZone(540f, 920f), zones(camera, dot = dot))
    }

    @Test
    fun iconsThatDoNotFitBecomeADot() {
        fun left(width: Float, count: Int) = StatusBarPlan.left(BarZone(0f, width), clockPx = 100f, iconPx = 30f, gapPx = 10f, dotPx = 8f, count)
        assertEquals(LeftPlan(clock = true, icons = 3, dot = false), left(220f, 3))
        assertEquals(LeftPlan(clock = true, icons = 2, dot = true), left(220f, 4))
        assertEquals(LeftPlan(clock = true, icons = 0, dot = true), left(120f, 4))
        assertEquals(LeftPlan(clock = true, icons = 0, dot = false), left(105f, 4))
        assertEquals(LeftPlan(clock = false, icons = 0, dot = false), left(90f, 4))
    }

    @Test
    fun theBatteryStaysLongest() {
        val widths = mapOf(BarItem.BLUETOOTH to 30f, BarItem.NETWORK to 40f, BarItem.SIGNAL to 30f, BarItem.BATTERY to 50f)
        fun kept(width: Float) = StatusBarPlan.right(BarZone(500f, 500f + width), widths, gapPx = 5f)
        assertEquals(mapOf(BarItem.BATTERY to 615f, BarItem.SIGNAL to 580f, BarItem.NETWORK to 535f, BarItem.BLUETOOTH to 500f), kept(165f))
        assertEquals(setOf(BarItem.BATTERY, BarItem.SIGNAL, BarItem.NETWORK), kept(164f).keys)
        assertEquals(setOf(BarItem.BATTERY), kept(60f).keys)
        assertTrue(kept(40f).isEmpty())
    }

    @Test
    fun thePhonesOwnBarStaysOnTheLockScreenSidewaysAndInFullscreen() {
        fun replaces(
            on: Boolean = true,
            available: Boolean = true,
            screenOn: Boolean = true,
            locked: Boolean = false,
            landscape: Boolean = false,
            barHidden: Boolean = false,
        ) = StatusBarRule.replaces(on, available, screenOn, locked, landscape, barHidden)
        assertTrue(replaces())
        assertFalse(replaces(on = false))
        assertFalse(replaces(available = false))
        assertFalse(replaces(screenOn = false))
        assertFalse(replaces(locked = true))
        assertFalse(replaces(landscape = true))
        assertFalse(replaces(barHidden = true))
    }
}
