package dev.luinbytes.dynamicisland.statusbar

import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.geometry.CutoutKind
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.GeometryTuning
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandSizing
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
        return IslandGeometry.layout(on, tuning, LayoutRequest(mode, trailingDp = trailingDp, bubbleCount = bubbles, status = StatusBarPlan.request(facts, activity, on.fontScale)))
    }

    /** The three bubbles with nothing in the middle one, which the other states are measured against. */
    private fun bare(facts: BarFacts, tuning: GeometryTuning = GeometryTuning(showIdlePill = true), on: DisplaySpec = phone) =
        IslandGeometry.layout(on, tuning, LayoutRequest(IslandPresentation.IDLE, status = StatusBarPlan.request(facts, false, on.fontScale).copy(resting = emptyList())))

    private val IslandLayout.stack get() = status?.resting as? AppStack
    private val IslandLayout.clock get() = status?.resting as? RestingClock

    private fun apps(count: Int) = List(count) { "app$it" }

    private fun assertSound(name: String, layout: IslandLayout, display: DisplaySpec, moved: Boolean = false) {
        val status = layout.status ?: return
        val parts = status.capsules + layout.bubbles + layout.pill
        for ((a, one) in parts.withIndex()) for (two in parts.drop(a + 1)) assertFalse("$name: $one over $two", one.intersects(two))
        assertTrue("$name: ${layout.bounds} on screen", layout.bounds.left >= 0f && layout.bounds.right <= display.widthPx)
        val sensor = layout.sensor ?: return
        if (moved) return
        assertTrue("$name covers the camera", sensor.left >= layout.pill.left && sensor.right <= layout.pill.right)
        for (part in status.capsules) assertFalse("$name: $part on the camera $sensor", part.intersects(sensor))
    }

    /** What the resting pill carries is whole, inside the pill and beside the camera. */
    private fun assertRestingSound(name: String, layout: IslandLayout, moved: Boolean = false) {
        val slots = when (val resting = layout.status?.resting) {
            null -> return
            is AppStack -> listOf(layout.leading to resting.widthDp)
            is RestingClock -> listOf(layout.leading to resting.widthDp) + listOfNotNull(resting.extras?.let { layout.trailing to it.widthDp })
        }
        for ((at, widthDp) in slots) {
            assertTrue("$name: $at holds $widthDp dp", at.width >= widthDp * layout.density - 0.5f)
            assertTrue("$name: $at in ${layout.pill}", at.left >= layout.pill.left && at.right <= layout.pill.right && at.top >= layout.pill.top && at.bottom <= layout.pill.bottom)
            if (!moved) layout.sensor?.let { assertFalse("$name: $at on the camera $it", at.intersects(it)) }
        }
        if (slots.size == 2) {
            assertTrue("$name: the clock comes before its extras", layout.leading.right < layout.trailing.left)
            assertTrue("$name: and touches part between them", layout.middle > layout.leading.right && layout.middle < layout.trailing.left)
        }
    }

    @Test
    fun atRestTheClockAndTheBatteryStandBesideThePillThatIsThereWithoutThem() {
        for (display in DevicePresets.all) {
            val plain = IslandGeometry.layout(display, GeometryTuning(showIdlePill = true), LayoutRequest(IslandPresentation.IDLE))
            assertEquals("$display", plain.pill, bare(quiet, on = display).pill)
        }
        val (clock, battery) = bare(quiet).status!!.capsules
        val pill = bare(quiet).pill
        val gap = IslandSizing.BUBBLE_GAP_DP * phone.density
        assertEquals("as far as beside an activity", gap, pill.left - clock.right, 0.5f)
        assertEquals(gap, battery.left - pill.right, 0.5f)
        for (part in listOf(clock, battery)) assertEquals("one line, one height", pill.top to pill.bottom, part.top to part.bottom)
    }

    @Test
    fun theAppIconsGoLeftOfTheCameraAndChangeNothingInTheTwoBubbles() {
        val rest = bare(quiet).status!!
        assertNull(rest.start!!.apps)
        assertTrue("${rest.end!!.items}", rest.end!!.items.containsAll(listOf(BarItem.NETWORK, BarItem.SIGNAL, BarItem.BATTERY)))
        for ((count, stack) in listOf(1 to (1 to 0), 2 to (2 to 0), 3 to (3 to 0), 4 to (2 to 2), 30 to (2 to 28))) for (balanced in listOf(true, false)) {
            val layout = layout(quiet.copy(apps = apps(count)), activity = false, tuning = GeometryTuning(showIdlePill = true, balancedSides = balanced))
            val status = layout.status!!
            assertEquals("$count apps", stack, layout.stack!!.faces to layout.stack!!.more)
            assertEquals(rest.start, status.start)
            assertEquals(rest.end, status.end)
            val camera = layout.sensor!!
            assertTrue(layout.leading.right < camera.left)
            assertEquals("touches part at the camera", camera.centerX, layout.middle, 0.5f)
            val left = camera.centerX - layout.pill.left
            val right = layout.pill.right - camera.centerX
            assertTrue("$count apps balanced=$balanced: it ends at the camera", right < left)
        }
    }

    @Test
    fun withNoAppIconToShowTheClockAndTheExtrasGoAroundTheCamera() {
        val gap = IslandSizing.BUBBLE_GAP_DP * phone.density
        val abroad = quiet.copy(ringer = BarRinger.NORMAL, vpn = true, roaming = true)
        val cases = listOf(
            "Wi-Fi" to abroad.copy(wifi = 3, roaming = false) to (listOf(BarItem.BLUETOOTH, BarItem.VPN, BarItem.SIGNAL) to listOf(BarItem.WIFI, BarItem.BATTERY)),
            "mobile" to abroad to (listOf(BarItem.BLUETOOTH, BarItem.VPN) to listOf(BarItem.NETWORK, BarItem.ROAMING, BarItem.SIGNAL, BarItem.BATTERY)),
            "airplane" to abroad.copy(airplane = true) to (listOf(BarItem.BLUETOOTH, BarItem.VPN) to listOf(BarItem.AIRPLANE, BarItem.BATTERY)),
            "Wi-Fi in airplane mode" to abroad.copy(airplane = true, wifi = 3) to (listOf(BarItem.BLUETOOTH, BarItem.VPN, BarItem.AIRPLANE) to listOf(BarItem.WIFI, BarItem.BATTERY)),
            "no service" to abroad.copy(noService = true) to (listOf(BarItem.BLUETOOTH, BarItem.VPN) to listOf(BarItem.SIGNAL, BarItem.BATTERY)),
            "nothing" to BarFacts("22:41", BarBattery(30)) to (null to listOf(BarItem.BATTERY)),
        )
        for ((case, items) in cases) for (balanced in listOf(true, false)) {
            val (name, facts) = case
            val (extras, kept) = items
            val layout = layout(facts, activity = false, tuning = GeometryTuning(showIdlePill = true, balancedSides = balanced))
            val status = layout.status!!
            assertNull("$name: no bubble of the clock", status.start)
            assertEquals(name, extras, layout.clock!!.extras?.items)
            assertEquals(name, kept, status.end!!.items)
            val camera = layout.sensor!!
            assertTrue("$name: the clock is left of the camera", layout.leading.right < camera.left)
            assertEquals("$name: touches part at the camera", camera.centerX, layout.middle, 0.5f)
            assertEquals("$name: one gap", gap, status.endCapsule!!.left - layout.pill.right, 0.5f)
            assertEquals("$name: one height", layout.pill.top to layout.pill.bottom, status.endCapsule!!.top to status.endCapsule!!.bottom)
            if (extras == null) assertTrue("$name: it ends at the camera", layout.pill.right - camera.right < camera.left - layout.pill.left)
        }
        assertNotNull("with notification icons switched off", layout(busy.copy(showApps = false), activity = false).clock)
        assertNull("not beside an activity", layout(quiet, activity = true).clock)
    }

    @Test
    fun theExtrasGiveWayByRankAndTheConnectionNever() {
        val crowded = quiet.copy(doNotDisturb = true, alarmAt = 1L, vpn = true, hotspot = true, dataSaver = true, roaming = true)
        val ranked = crowded.extras.sortedBy(BarItem::rank)
        val kept = listOf(1f, 1.3f, 2f).map { font ->
            val layout = layout(crowded, activity = false, on = phone.copy(fontScale = font))
            assertEquals(crowded.connection + BarItem.BATTERY, layout.status!!.end!!.items.toSet())
            val extras = layout.clock!!.extras?.items.orEmpty()
            assertEquals(ranked.take(extras.size).toSet(), extras.toSet())
            extras.size
        }
        assertEquals("larger text costs icons", kept.sortedDescending(), kept)
        assertTrue("$kept", kept.first() in 2 until ranked.size)
    }

    @Test
    fun withoutACameraTheWholePillBelongsToTheAppIcons() {
        for (display in listOf(DevicePresets.noCutout, DevicePresets.leftHole)) {
            val layout = layout(busy, activity = false, on = display)
            assertEquals("$display", layout.pill.right, layout.middle, 0.5f)
        }
        val right = layout(busy, activity = false, on = DevicePresets.rightHole)
        assertEquals(right.sensor!!.centerX, right.middle, 0.5f)
    }

    @Test
    fun besideAnActivityItMovesToACapsuleOnEachSideAndLeavesThePillAlone() {
        val music = layout(busy, activity = true)
        val plain = IslandGeometry.layout(phone, GeometryTuning(showIdlePill = true), LayoutRequest(IslandPresentation.COMPACT, trailingDp = 23f))
        assertEquals(plain.pill, music.pill)
        val (clock, battery) = music.status!!.capsules
        assertTrue(clock.right < music.pill.left && battery.left > music.pill.right)
        assertEquals(1, music.status!!.start!!.apps!!.faces)
        assertEquals(3, music.status!!.start!!.apps!!.more)
        assertEquals(listOf(BarItem.NETWORK, BarItem.BATTERY), music.status!!.end!!.items)
        assertTrue("${music.bounds.width / phone.widthPx}", music.bounds.width <= phone.widthPx * 0.76f)
    }

    @Test
    fun bubblesStayNextToThePillAndTheClockAndBatteryStayOutsideThem() {
        val two = layout(busy, activity = true, bubbles = 2)
        assertEquals(2, two.bubbles.size)
        val (clock, battery) = two.status!!.capsules
        assertTrue(two.bubbles.all { it.left > clock.right && it.right < battery.left })
        assertNull(two.status!!.start!!.apps)
        assertEquals(listOf(BarItem.BATTERY), two.status!!.end!!.items)
    }

    @Test
    fun aWideReadingCostsTheAppAndTheNetworkButNotTheClockOrTheBattery() {
        val long = layout(busy, activity = true, trailingDp = 72f)
        assertNull(long.status!!.start!!.apps)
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
                for (part in status.capsules) {
                    assertTrue("left=$left activity=$activity bubbles=$bubbles offset=$offset: $part, $dot", part.right <= dot.left || part.left >= dot.right)
                }
            }
        }
    }

    @Test
    fun nothingOverlapsOnAnyPhone() {
        for (display in DevicePresets.all) for (bubbles in 0..2) for (balanced in listOf(true, false)) {
            val layout = layout(busy, activity = true, bubbles, tuning = GeometryTuning(showIdlePill = true, balancedSides = balanced), on = display)
            assertSound("$display bubbles=$bubbles balanced=$balanced", layout, display)
        }
    }

    @Test
    fun atRestEveryBubbleHasItsPlaceOnEveryPhoneHoweverItIsSet() {
        val crowded = quiet.copy(wifi = 3, doNotDisturb = true, alarmAt = 1L, vpn = true, hotspot = true, dataSaver = true, roaming = true)
        var stacks = 0
        var clocks = 0
        for (upright in DevicePresets.all) for (display in listOf(upright, DevicePresets.landscape(upright), DevicePresets.landscapeReversed(upright)))
            for (fontScale in listOf(0.85f, 1f, 1.3f, 2f)) for (placement in IslandPlacement.entries) for (offset in listOf(-60, 0, 25)) for (balanced in listOf(true, false))
                for (facts in listOf(quiet, crowded)) {
                    val on = display.copy(fontScale = fontScale)
                    val tuning = GeometryTuning(placement, offsetXDp = offset, showIdlePill = true, balancedSides = balanced, landscapeMode = LandscapeMode.FULL)
                    val bare = bare(facts, tuning, on)
                    for (count in listOf(0, 1, 3, 12)) {
                        val layout = layout(facts.copy(apps = apps(count)), activity = false, tuning = tuning, on = on)
                        val name = "${on.name} font=$fontScale $placement offset=$offset balanced=$balanced icons=${facts.items.size} apps=$count"
                        assertTrue("$name: the battery shows", BarItem.BATTERY in layout.status?.end?.items.orEmpty())
                        val clock = layout.clock
                        if (clock != null) {
                            clocks++
                            assertEquals("$name: only without apps", 0, count)
                            assertNull("$name: one clock", layout.status!!.start)
                            if (clock.extras != null) assertEquals("$name: the connection is whole", facts.connection + BarItem.BATTERY, layout.status!!.end!!.items.toSet())
                            assertTrue("$name: the connection shows", layout.status!!.end!!.items.any(facts.connection::contains))
                        } else {
                            // Moved by hand towards a side, a wide notch can leave no room for both.
                            if (offset == 0 || layout.cutout.kind != CutoutKind.WIDE_NOTCH) assertNotNull("$name: the clock shows", layout.status?.start)
                            assertEquals("$name: the bubbles keep what they hold", bare.status!!.start to bare.status!!.end, layout.status!!.start to layout.status!!.end)
                            if (count == 0) assertEquals("$name: only for want of room", CutoutKind.WIDE_NOTCH, layout.cutout.kind)
                        }
                        assertSound(name, layout, on, moved = offset != 0)
                        assertRestingSound(name, layout, moved = offset != 0)
                        val lens = IslandGeometry.classify(on).sensor
                        if (offset == 0 && lens != null) for (part in layout.status!!.capsules) assertFalse("$name: $part under the camera", part.intersects(lens))
                        if (layout.stack != null) stacks++
                    }
                }
        assertTrue("hardly any app icons: $stacks", stacks > 5000)
        assertTrue("hardly any clock in the pill: $clocks", clocks > 3000)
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
            for (part in status?.capsules.orEmpty() + layout.bubbles) assertFalse("$case: $part under the camera $lens", part.intersects(lens))
            assertNotNull("$case: the battery still shows", status?.end)
            assertEquals("$case: no bubble is lost", bubbles, layout.bubbles.size)
            assertSound(case, layout, display)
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
