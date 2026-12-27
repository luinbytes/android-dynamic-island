package dev.luinbytes.dynamicisland.statusbar

import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.GeometryTuning
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.LayoutRequest
import dev.luinbytes.dynamicisland.geometry.RectPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusBarPlanTest {
    private val phone = DevicePresets.pixel9ProXl
    private val quiet = BarFacts(time = "22:41", battery = BarBattery(30, charging = true), signal = 4, network = "5G+", bluetooth = true, ringer = BarRinger.VIBRATE)
    private val busy = quiet.copy(apps = listOf("a", "b", "c", "d"))

    private fun layout(facts: BarFacts, activity: Boolean, bubbles: Int = 0, trailingDp: Float = 23f, tuning: GeometryTuning = GeometryTuning(showIdlePill = true), on: DisplaySpec = phone): IslandLayout {
        val mode = if (!activity) IslandPresentation.IDLE else if (bubbles > 0) IslandPresentation.MULTIPLE else IslandPresentation.COMPACT
        return IslandGeometry.layout(on, tuning, LayoutRequest(mode, trailingDp = trailingDp, bubbleCount = bubbles, status = StatusBarPlan.request(facts, activity, 1f)))
    }

    private fun assertSound(name: String, layout: IslandLayout, widthPx: Int) {
        val status = layout.status ?: return
        val inPill = status.capsules.isEmpty()
        val parts = if (inPill) listOf(status.startRect, status.endRect).filterNot(RectPx::isEmpty) else status.capsules + layout.bubbles + layout.pill
        if (inPill) for (part in parts) {
            assertTrue("$name: $part in ${layout.pill}", part.left >= layout.pill.left && part.right <= layout.pill.right)
            layout.sensor?.let { assertFalse("$name: $part on the camera $it", part.intersects(it)) }
        }
        for ((a, one) in parts.withIndex()) for (two in parts.drop(a + 1)) assertFalse("$name: $one over $two", one.intersects(two))
        assertTrue("$name: ${layout.bounds} on screen", layout.bounds.left >= 0f && layout.bounds.right <= widthPx)
        layout.sensor?.let { assertTrue("$name covers the camera", it.left >= layout.pill.left && it.right <= layout.pill.right) }
    }

    @Test
    fun withNoNotificationsThePillStillCarriesTheConnection() {
        val layout = layout(quiet, activity = false)
        assertEquals(0, layout.status!!.start!!.faces)
        assertTrue("${layout.status!!.end!!.items}", layout.status!!.end!!.items.containsAll(listOf(BarItem.NETWORK, BarItem.SIGNAL, BarItem.BATTERY)))
        assertTrue("never the whole width: ${layout.pill.width / phone.widthPx}", layout.pill.width <= phone.widthPx * 0.65f)
    }

    @Test
    fun withNotificationsItHoldsTheStackAndTheRestOfTheBarButNeverTheWholeWidth() {
        val layout = layout(busy, activity = false)
        assertEquals(2, layout.status!!.start!!.faces)
        assertEquals(2, layout.status!!.start!!.more)
        assertTrue(layout.status!!.end!!.items.containsAll(listOf(BarItem.NETWORK, BarItem.SIGNAL, BarItem.BATTERY)))
        assertTrue(layout.pill.width <= phone.widthPx * 0.65f)
    }

    @Test
    fun besideAnActivityItMovesToACapsuleOnEachSideAndLeavesThePillAlone() {
        val music = layout(busy, activity = true)
        val plain = IslandGeometry.layout(phone, GeometryTuning(showIdlePill = true), LayoutRequest(IslandPresentation.COMPACT, trailingDp = 23f))
        assertEquals(plain.pill, music.pill)
        val (clock, battery) = music.status!!.capsules
        assertTrue(clock.right < music.pill.left && battery.left > music.pill.right)
        assertEquals(1, music.status!!.start!!.faces)
        assertEquals(3, music.status!!.start!!.more)
        assertEquals(listOf(BarItem.NETWORK, BarItem.BATTERY), music.status!!.end!!.items)
        assertTrue("${music.bounds.width / phone.widthPx}", music.bounds.width <= phone.widthPx * 0.76f)
    }

    @Test
    fun bubblesStayNextToThePillAndTheClockAndBatteryStayOutsideThem() {
        val two = layout(busy, activity = true, bubbles = 2)
        assertEquals(2, two.bubbles.size)
        val (clock, battery) = two.status!!.capsules
        assertTrue(two.bubbles.all { it.left > clock.right && it.right < battery.left })
        assertEquals(0, two.status!!.start!!.faces)
        assertEquals(listOf(BarItem.BATTERY), two.status!!.end!!.items)
    }

    @Test
    fun aWideReadingCostsTheAppAndTheNetworkButNotTheClockOrTheBattery() {
        val long = layout(busy, activity = true, trailingDp = 72f)
        assertEquals(0, long.status!!.start!!.faces)
        assertTrue(BarItem.BATTERY in long.status!!.end!!.items)
    }

    @Test
    fun theClockAndTheBatteryStayClearOfThePrivacyDot() {
        val bar = 48f * phone.density
        val strip = 40f * phone.density
        for (left in listOf(false, true)) {
            val bounds = if (left) RectPx(0f, 0f, strip, bar) else RectPx(phone.widthPx - strip, 0f, phone.widthPx.toFloat(), bar)
            val inUse = phone.copy(privacyIndicator = bounds, sensorsInUse = true)
            val dot = IslandGeometry.privacyDot(inUse)!!
            for (activity in listOf(false, true)) for (bubbles in 0..(if (activity) 2 else 0)) for (offset in listOf(-60, 0, 60)) {
                val layout = layout(busy, activity, bubbles, tuning = GeometryTuning(showIdlePill = true, offsetXDp = offset), on = inUse)
                val status = layout.status ?: continue
                for (part in status.capsules.ifEmpty { listOf(status.startRect, status.endRect) }.filterNot(RectPx::isEmpty)) {
                    assertTrue("left=$left activity=$activity bubbles=$bubbles offset=$offset: $part, $dot", part.right <= dot.left || part.left >= dot.right)
                }
            }
        }
    }

    @Test
    fun nothingOverlapsOnAnyPhone() {
        for (display in DevicePresets.all) for (activity in listOf(false, true)) for (bubbles in 0..(if (activity) 2 else 0)) for (balanced in listOf(true, false)) {
            val layout = layout(busy, activity, bubbles, tuning = GeometryTuning(showIdlePill = true, balancedSides = balanced), on = display)
            assertSound("$display activity=$activity bubbles=$bubbles balanced=$balanced", layout, display.widthPx)
            if (!display.isLandscape && !activity) assertNotNull("$display has a clock", layout.status?.start)
        }
    }

    @Test
    fun centrePlacementKeepsTheStatusBarAndTheBubblesOffAWideCornerCamera() {
        val display = DevicePresets.rightPill
        val lens = display.cutouts.single()
        val centred = GeometryTuning(showIdlePill = true, placement = IslandPlacement.CENTER)
        for (facts in listOf(quiet, busy)) for (activity in listOf(false, true)) for (bubbles in 0..(if (activity) 2 else 0)) for (trailingDp in listOf(23f, 40f, 72f)) {
            val layout = layout(facts, activity, bubbles, trailingDp, centred, display)
            val case = "activity=$activity bubbles=$bubbles trailing=$trailingDp apps=${facts.apps.size}"
            val status = layout.status
            val drawn = status?.capsules?.ifEmpty { listOf(status.startRect, status.endRect) }.orEmpty() + layout.bubbles
            for (part in drawn.filterNot(RectPx::isEmpty)) assertFalse("$case: $part under the camera $lens", part.intersects(lens))
            assertNotNull("$case: the battery still shows", status?.end)
            assertEquals("$case: no bubble is lost", bubbles, layout.bubbles.size)
            assertSound(case, layout, display.widthPx)
        }
    }

    @Test
    fun besideACornerCameraTheIconsGiveWayToTheClock() {
        val crowded = quiet.copy(wifi = 3, doNotDisturb = true, alarmAt = 1L, vpn = true, hotspot = true, dataSaver = true)
        for (display in DevicePresets.all.filterNot(DisplaySpec::isLandscape)) for (facts in listOf(crowded, crowded.copy(apps = listOf("a", "b")))) {
            val status = layout(facts, activity = false, on = display).status
            assertNotNull("$display apps=${facts.apps.size}: the clock shows", status?.start)
            assertNotNull("$display apps=${facts.apps.size}: the battery shows", status?.end)
        }
    }

    @Test
    fun cardsAndPopUpsDoWithoutIt() = assertNull(
        IslandGeometry.layout(phone, GeometryTuning(), LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 80f, status = StatusBarPlan.request(busy, true, 1f))).status,
    )

    @Test
    fun theLeastImportantIconsGoFirst() {
        val offers = StatusBarPlan.request(busy, activity = false, fontScale = 1f).ends
        assertEquals(busy.items, offers.first().items.toSet())
        assertEquals(listOf(BarItem.BATTERY), offers.last().items)
        assertFalse(BarItem.BLUETOOTH in offers[1].items)
    }

    @Test
    fun onlyAnUprightPhoneWhoseBarIsShowingWhereTheIslandMayDraw() {
        fun replaces(on: Boolean = true, available: Boolean = true, drawable: Boolean = true, screenOn: Boolean = true, landscape: Boolean = false, barHidden: Boolean = false) =
            StatusBarRule.replaces(on, available, drawable, screenOn, landscape, barHidden)
        assertTrue(replaces())
        assertFalse(replaces(on = false))
        assertFalse(replaces(available = false))
        assertFalse(replaces(screenOn = false))
        assertFalse("as on the lock screen without the System layer", replaces(drawable = false))
        assertFalse(replaces(landscape = true))
        assertFalse(replaces(barHidden = true))
    }
}
