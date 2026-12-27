package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.StatusBarPlan
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** With "Balanced sides" off, the shorter side of a pill grows by half of the difference and its content goes with the edge. */
class SoftPaddingTest {
    private val phone = DevicePresets.pixel9ProXl
    private val d = phone.density
    private val off = GeometryTuning(balancedSides = false, showIdlePill = true)
    private val bar = BarFacts(time = "3:01", battery = BarBattery(45), signal = 4, network = "5G+", bluetooth = true)

    private fun compact(leadingDp: Float, trailingDp: Float, tuning: GeometryTuning = off, bubbles: Int = 0, on: DisplaySpec = phone) =
        IslandGeometry.layout(
            on,
            tuning,
            LayoutRequest(if (bubbles > 0) IslandPresentation.MULTIPLE else IslandPresentation.COMPACT, leadingDp, trailingDp, bubbles),
        )

    private fun resting(facts: BarFacts, tuning: GeometryTuning = off, on: DisplaySpec = phone) =
        IslandGeometry.layout(on, tuning, LayoutRequest(IslandPresentation.IDLE, status = StatusBarPlan.request(facts, activity = false, 1f)))

    /** How far each side of a compact pill reaches from the camera without soft padding: its content and the black around it. */
    private fun IslandLayout.contentSides(): Pair<Float, Float> {
        val around = sensor!!.width / 2f + (IslandSizing.SENSOR_GAP_DP + IslandSizing.END_PAD_DP) * density
        return leading.width + around to trailing.width + around
    }

    private fun IslandLayout.sides() = sensor!!.centerX.let { it - pill.left to pill.right - it }

    /** The pill's two sides reach [left] and [right] px past their content, and that content is at the pill's ends. */
    private fun assertGrown(name: String, layout: IslandLayout, left: Float, right: Float) {
        val end = IslandSizing.END_PAD_DP * layout.density
        assertEquals("$name: left side", layout.contentSides().first + left, layout.sides().first, 0.5f)
        assertEquals("$name: right side", layout.contentSides().second + right, layout.sides().second, 0.5f)
        assertEquals("$name: leading at the end", layout.pill.left + end, layout.leading.left, 0.5f)
        assertEquals("$name: trailing at the end", layout.pill.right - end, layout.trailing.right, 0.5f)
    }

    @Test
    fun theShortSideGrowsByHalfOfTheDifferenceAndItsContentGoesWithTheEdge() {
        assertGrown("short left", compact(leadingDp = 20f, trailingDp = 80f), left = 30f * d, right = 0f)
        assertGrown("short right", compact(leadingDp = 80f, trailingDp = 20f), left = 0f, right = 30f * d)
    }

    @Test
    fun evenAndNearlyEvenSidesAreLeftAlone() {
        for (trailing in listOf(40f, 41f, 47f, 33f)) assertGrown("$trailing", compact(leadingDp = 40f, trailingDp = trailing), 0f, 0f)
        assertGrown("past the threshold", compact(leadingDp = 40f, trailingDp = 50f), left = 5f * d, right = 0f)
    }

    @Test
    fun aWingIsAPillToo() {
        val wing = IslandGeometry.layout(phone, off, LayoutRequest(IslandPresentation.ALERT, leadingDp = 74f, trailingDp = 28f))
        assertGrown("wing", wing, left = 0f, right = 23f * d)
    }

    @Test
    fun theClockOrTheBatterySitsAtTheEndOfTheRestingPillAsWithTheSidesBalanced() {
        val gap = IslandSizing.CONTENT_GAP_DP * d
        val pad = IslandSizing.STATUS_PAD_DP * d
        val shortClock = bar.copy(apps = listOf("a"))
        val shortBattery = bar.copy(apps = listOf("a", "b", "c", "d"), signal = null, network = "", bluetooth = false)
        for ((clockIsShort, facts) in listOf(true to shortClock, false to shortBattery)) {
            val soft = resting(facts)
            val hard = resting(facts, off.copy(balancedSides = true))
            val sensor = soft.sensor!!
            for (layout in listOf(soft, hard)) {
                assertEquals("the clock is at the pill's end", layout.pill.left + pad, layout.status!!.startRect.left, 0.5f)
                assertEquals("so is the battery", layout.pill.right - pad, layout.status!!.endRect.right, 0.5f)
            }
            val left = sensor.width / 2f + gap + soft.status!!.startRect.width + pad
            val right = sensor.width / 2f + gap + soft.status!!.endRect.width + pad
            assertEquals("the case is what it says", clockIsShort, left < right)
            assertEquals(if (clockIsShort) (left + right) / 2f else left, soft.sides().first, 0.5f)
            assertEquals(if (clockIsShort) right else (left + right) / 2f, soft.sides().second, 0.5f)
            if (clockIsShort) {
                assertEquals("the long side stays against the camera", sensor.right + gap, soft.status!!.endRect.left, 0.5f)
                assertTrue("further out balanced", hard.status!!.startRect.left < soft.status!!.startRect.left)
            } else {
                assertEquals("the long side stays against the camera", sensor.left - gap, soft.status!!.startRect.right, 0.5f)
                assertTrue("further out balanced", hard.status!!.endRect.left > soft.status!!.endRect.left)
            }
            assertEquals("touches still part at the camera", sensor.centerX, soft.middle, 0.5f)
        }
    }

    @Test
    fun theWidestPillStopsTheGrowth() {
        val most = phone.widthPx * IslandSizing.STATUS_REST_SHARE
        val clamped = compact(leadingDp = 20f, trailingDp = 165f)
        val room = most - clamped.contentSides().toList().sum()
        assertTrue("half the difference would be too wide, and there is some room", room > 0f && room < 72.5f * d)
        assertGrown("clamped", clamped, left = room, right = 0f)

        // A pill that is already that wide stays as it is.
        val full = compact(leadingDp = 110f, trailingDp = 165f)
        assertTrue(full.contentSides().toList().sum() > most)
        assertGrown("full", full, 0f, 0f)
    }

    @Test
    fun aBubbleOnTheShortSideStopsTheGrowthAndOneOnTheLongSideDoesNot() {
        val blocked = compact(leadingDp = 80f, trailingDp = 20f, bubbles = 1)
        assertTrue(blocked.bubbles.single().left > blocked.pill.right)
        assertGrown("blocked", blocked, 0f, 0f)
        assertGrown("free", compact(leadingDp = 20f, trailingDp = 80f, bubbles = 1), left = 30f * d, right = 0f)
    }

    @Test
    fun balancedSidesOnAndACornerCameraKnowNothingOfIt() {
        val balanced = compact(leadingDp = 20f, trailingDp = 80f, tuning = off.copy(balancedSides = true))
        assertEquals(balanced.sides().first, balanced.sides().second, 0.5f)
        assertEquals("an activity still hugs the camera there", balanced.sensor!!.left - IslandSizing.SENSOR_GAP_DP * d, balanced.leading.right, 0.5f)

        for (display in DevicePresets.all.filter { IslandGeometry.classify(it).side != CutoutSide.CENTER }) {
            val on = compact(leadingDp = 20f, trailingDp = 80f, tuning = off.copy(balancedSides = true), on = display)
            assertEquals(display.name, on, compact(leadingDp = 20f, trailingDp = 80f, on = display))
        }
    }

    @Test
    fun cardsAndTheirHeadersAreNotPills() {
        // Without a width to hug, a card is the same whichever way the setting is.
        for (mode in listOf(IslandPresentation.EXPANDED, IslandPresentation.ALERT)) {
            val request = LayoutRequest(mode, leadingDp = 40f, trailingDp = 120f, bodyHeightDp = 60f)
            assertEquals("$mode", IslandGeometry.layout(phone, off.copy(balancedSides = true), request), IslandGeometry.layout(phone, off, request))
        }
        // One cut to its content ends where that content does, however lopsided that is.
        val popUp = IslandGeometry.layout(phone, off, LayoutRequest(IslandPresentation.ALERT, leadingDp = 40f, trailingDp = 120f, bodyHeightDp = 60f, hugWidthDp = 120f))
        assertEquals(popUp.pill.left + IslandSizing.cardPadDp(phone) * d + 40f * d + IslandSizing.HEADER_GAP_DP * d, popUp.sensor!!.left, 0.5f)
    }

    @Test
    fun movedByHandTheClockStillStaysClearOfThePrivacyDot() {
        val strip = 40f * d
        val height = 48f * d
        for (left in listOf(true, false)) for (offset in -60..60 step 10) {
            val bounds = if (left) RectPx(0f, 0f, strip, height) else RectPx(phone.widthPx - strip, 0f, phone.widthPx.toFloat(), height)
            val inUse = phone.copy(privacyIndicator = bounds, sensorsInUse = true)
            val dot = IslandGeometry.privacyDot(inUse)!!
            for (facts in listOf(bar, bar.copy(apps = listOf("a")), bar.copy(apps = listOf("a", "b", "c", "d"), signal = null, network = "", bluetooth = false))) {
                val status = resting(facts, off.copy(offsetXDp = offset), inUse).status ?: continue
                for (part in listOf(status.startRect, status.endRect).filterNot(RectPx::isEmpty)) {
                    assertTrue("left=$left offset=$offset: $part, $dot", part.right <= dot.left || part.left >= dot.right)
                }
            }
        }
    }

    @Test
    fun onEveryDisplayItKeepsToTheScreenTheWidestPillAndClearOfItsNeighbours() {
        val displays = DevicePresets.all + GeometryFixtures.randomDisplays()
        val tunings = listOf(off, off.copy(offsetXDp = 30), off.copy(offsetXDp = -60), off.copy(widthScale = 1.4f))
        val facts = bar.copy(apps = listOf("a", "b", "c"))
        val rows = GeometryFixtures.requests.filter { it.bodyHeightDp == 0f }
        val requests = rows + rows.filterNot { it.isWing }.map { it.copy(status = StatusBarPlan.request(facts, it.mode != IslandPresentation.IDLE, 1f)) }
        var grown = 0
        for (display in displays) for (tuning in tunings) for (request in requests) {
            val layout = IslandGeometry.layout(display, tuning, request)
            val sensor = layout.sensor ?: continue
            if (layout.cutout.side != CutoutSide.CENTER) continue
            val where = GeometryFixtures.describe(display, tuning, request)
            val inPill = layout.status?.takeIf { it.padPx == null }
            val left = inPill?.startRect ?: layout.leading
            val right = inPill?.endRect ?: layout.trailing
            for (part in listOf(left, right).filterNot(RectPx::isEmpty)) {
                assertTrue("$where: $part outside ${layout.pill}", part.left >= layout.pill.left - 0.5f && part.right <= layout.pill.right + 0.5f)
                if (tuning.offsetXDp == 0) assertFalse("$where: $part over the camera", part.inset(0.5f, 0.5f).intersects(sensor))
            }
            for (other in layout.bubbles + layout.status?.capsules.orEmpty()) {
                val apart = max(other.left - layout.pill.right, layout.pill.left - other.right)
                assertTrue("$where: $other is $apart from the pill", apart >= IslandSizing.BUBBLE_GAP_DP * display.density - 0.5f)
            }
            val margin = IslandSizing.SCREEN_MARGIN_DP * display.density
            assertTrue("$where: past the left edge", layout.pill.left >= min(margin, sensor.left) - 0.5f)
            assertTrue("$where: past the right edge", layout.pill.right <= max(display.widthPx - margin, sensor.right) + 0.5f)
            // Room left between the two halves of a pill, over what the camera takes, is what it grew by.
            if (layout.leading.isEmpty || layout.trailing.isEmpty || layout.leading.top >= sensor.bottom - 0.5f) continue
            val extra = layout.trailing.left - layout.leading.right - sensor.width - 2f * IslandSizing.SENSOR_GAP_DP * display.density
            if (extra <= 0.5f) continue
            grown++
            assertTrue("$where: grew by $extra", extra <= abs(layout.leading.width - layout.trailing.width) / 2f + 0.5f)
            val most = max(display.widthPx * IslandSizing.STATUS_REST_SHARE, sensor.width + 2f * IslandSizing.STATUS_MIN_SIDE_DP * display.density)
            assertTrue("$where: ${layout.pill.width} is wider than $most", layout.pill.width <= most + 0.5f)
        }
        assertTrue("hardly any pill grew: $grown", grown > 1000)
    }
}
