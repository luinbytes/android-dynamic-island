package dev.luinbytes.dynamicisland.statusbar

import dev.luinbytes.dynamicisland.core.BatteryStyle
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.GeometryTuning
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.LayoutRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** How wide the pill's battery is in each style, and that every pill has room for it. */
class BatteryShapeTest {
    private val scales = listOf(1f, 1.15f)

    /** Capitals and digits are about this much of the type size high. */
    private val digitEm = 0.72f

    private fun width(style: BatteryStyle, percent: Int, scale: Float, numbered: Boolean = true, charging: Boolean = false) =
        BatteryShape.widthDp(BarBattery(percent, charging, numbered = numbered, style = style), scale)

    @Test
    fun aNumberOnItsOwnTakesTheRoomOfItsDigitsAndAShapeAroundOneStaysPut() {
        for (scale in scales) {
            for (style in listOf(BatteryStyle.LINE, BatteryStyle.BESIDE, BatteryStyle.BADGE, BatteryStyle.NUMBER)) {
                val (one, two, three) = listOf(5, 36, 100).map { width(style, it, scale) }
                assertTrue("$style at $scale: $one $two $three", one <= two && two < three)
            }
            for (style in listOf(BatteryStyle.RING, BatteryStyle.CLASSIC)) for (percent in listOf(5, 36, 100)) assertEquals(24f, width(style, percent, scale), 0f)
        }
        for (style in listOf(BatteryStyle.LINE, BatteryStyle.BESIDE, BatteryStyle.BADGE, BatteryStyle.NUMBER)) {
            assertTrue("$style follows the text size", width(style, 100, 1.15f) > width(style, 100, 1f))
        }
    }

    @Test
    fun withoutItsNumberOnlyTheLevelIsLeftAndANumberStaysANumber() {
        for (percent in listOf(5, 36, 100)) for (scale in scales) for (style in BatteryStyle.entries) {
            val bare = width(style, percent, scale, numbered = false)
            if (style.numberOnly) assertEquals("$style", width(style, percent, scale), bare, 0f)
            else assertEquals("$style without a number is as wide at any level", width(style, 50, 1f, numbered = false), bare, 0f)
        }
    }

    @Test
    fun chargingAddsTheBoltToEveryStyle() {
        for (style in BatteryStyle.entries) assertEquals(BatteryShape.BOLT_DP, width(style, 36, 1f, charging = true) - width(style, 36, 1f), 0.001f)
    }

    @Test
    fun noNumberTouchesTheShapeThatShowsTheLevel() {
        for (scale in scales) for (percent in 0..100) {
            val ring = BarBattery(percent, style = BatteryStyle.RING)
            val corner = hypot(BatteryShape.numberDp(ring, scale) - 1f, BatteryShape.numberSp(ring) * digitEm * scale) / 2f
            assertTrue("$percent at $scale inside its ring", corner < BatteryShape.RING_DP / 2f - BatteryShape.RING_STROKE_DP)

            val digits = BatteryShape.NUMBER_SP * digitEm * scale
            val bar = BatteryShape.LINE_BOX_DP - BatteryShape.LINE_HEIGHT_DP
            assertTrue("$percent at $scale over its bar", (BatteryShape.LINE_BOX_DP + digits) / 2f + 1f <= bar)

            val badge = BarBattery(percent, style = BatteryStyle.BADGE)
            assertTrue("$percent at $scale on its badge", BatteryShape.numberDp(badge, scale) + 2f * BatteryShape.BADGE_PAD_DP <= BatteryShape.bodyDp(badge, scale))
        }
    }

    @Test
    fun everyStyleFitsTheLowestPill() {
        val lowest = IslandSizing.MIN_PILL_HEIGHT_DP - 4f
        for (height in listOf(BatteryShape.LINE_BOX_DP, BatteryShape.RING_DP, BatteryShape.BADGE_HEIGHT_DP)) assertTrue("$height", height <= lowest)
    }

    @Test
    fun theBatteryHasItsPlaceInEveryStyleOnEveryPhone() {
        for (display in DevicePresets.all) for (style in BatteryStyle.entries) for (percent in listOf(5, 36, 100)) for (scale in scales) for (activity in listOf(false, true)) for (balanced in listOf(true, false)) {
            if (display.isLandscape) continue
            val case = "$display $style $percent scale=$scale activity=$activity balanced=$balanced"
            fun layout(battery: BarBattery) = IslandGeometry.layout(
                display,
                GeometryTuning(showIdlePill = true, balancedSides = balanced),
                LayoutRequest(
                    if (activity) IslandPresentation.COMPACT else IslandPresentation.IDLE,
                    trailingDp = 23f,
                    status = StatusBarPlan.request(BarFacts("22:41", battery, signal = 4, apps = listOf("a")), activity, scale),
                ),
            ).status
            val battery = BarBattery(percent, charging = true, style = style)
            // Beside an activity there may be no room even for the battery as it always was.
            if (activity && layout(battery.copy(style = BatteryStyle.CLASSIC))?.end == null) continue
            val status = layout(battery)
            assertNotNull(case, status?.end)
            assertTrue(case, BarItem.BATTERY in status!!.end!!.items)
            assertTrue(case, status.endRect.width >= BatteryShape.widthDp(battery, scale) * display.density - 0.5f)
            val parts = if (activity) status.capsules else listOf(status.startRect, status.endRect)
            assertTrue("$case: clock and battery apart", parts.size < 2 || !parts[0].intersects(parts[1]))
            assertTrue("$case: on screen", parts.all { it.left >= 0f && it.right <= display.widthPx })
        }
    }
}
