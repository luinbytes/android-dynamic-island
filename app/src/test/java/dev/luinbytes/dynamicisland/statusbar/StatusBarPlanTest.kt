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

    /** The app icons are whole, inside the pill and beside the camera. */
    private fun assertStackSound(name: String, layout: IslandLayout, moved: Boolean = false) {
        val stack = layout.status?.stack ?: return
        val at = layout.leading
        assertTrue("$name: $at holds $stack", at.width >= stack.widthDp * layout.density - 0.5f)
        assertTrue("$name: $at in ${layout.pill}", at.left >= layout.pill.left && at.right <= layout.pill.right && at.top >= layout.pill.top && at.bottom <= layout.pill.bottom)
        if (!moved) layout.sensor?.let { assertFalse("$name: $at on the camera $it", at.intersects(it)) }
    }

    @Test
    fun atRestTheClockAndTheBatteryStandBesideThePillThatIsThereWithoutThem() {
        for (display in DevicePresets.all) {
            val plain = IslandGeometry.layout(display, GeometryTuning(showIdlePill = true), LayoutRequest(IslandPresentation.IDLE))
            val rest = layout(quiet, activity = false, on = display)
            assertEquals("$display", plain.pill, rest.pill)
            assertNull(rest.status!!.stack)
        }
        val (clock, battery) = layout(quiet, activity = false).status!!.capsules
        val pill = layout(quiet, activity = false).pill
        val gap = IslandSizing.BUBBLE_GAP_DP * phone.density
        assertEquals("as far as beside an activity", gap, pill.left - clock.right, 0.5f)
        assertEquals(gap, battery.left - pill.right, 0.5f)
        for (part in listOf(clock, battery)) assertEquals("one line, one height", pill.top to pill.bottom, part.top to part.bottom)
    }

    @Test
    fun theAppIconsGoLeftOfTheCameraAndChangeNothingInTheTwoBubbles() {
        val rest = layout(quiet, activity = false).status!!
        assertNull(rest.start!!.apps)
        assertTrue("${rest.end!!.items}", rest.end!!.items.containsAll(listOf(BarItem.NETWORK, BarItem.SIGNAL, BarItem.BATTERY)))
        for ((count, stack) in listOf(1 to (1 to 0), 2 to (2 to 0), 3 to (3 to 0), 4 to (2 to 2), 30 to (2 to 28))) for (balanced in listOf(true, false)) {
            val layout = layout(quiet.copy(apps = apps(count)), activity = false, tuning = GeometryTuning(showIdlePill = true, balancedSides = balanced))
            val status = layout.status!!
            assertEquals("$count apps", stack, status.stack!!.faces to status.stack!!.more)
            assertEquals(rest.start, status.start)
            assertEquals(rest.end, status.end)
            val camera = layout.sensor!!
            assertTrue(layout.leading.right < camera.left)
            assertEquals("touches part at the camera", camera.centerX, layout.middle, 0.5f)
            val left = camera.centerX - layout.pill.left
            val right = layout.pill.right - camera.centerX
            if (balanced) assertEquals("$count apps: even sides", left, right, 0.5f) else assertTrue("$count apps: no wider than it needs", right < left)
        }
    }

    @Test
    fun balancedSidesTakeIconsOffTheStackBeforeTheyGiveWay() {
        val connected = BarFacts(time = "22:41", battery = BarBattery(93), signal = 4, network = "5G", bluetooth = true, hotspot = true, apps = apps(4))
        fun rest(widthDp: Int) = layout(
            connected,
            activity = false,
            on = phone.copy(widthPx = (widthDp * 3f).toInt(), cutouts = emptyList(), cutoutPathBounds = null).let {
                val lens = RectPx(it.widthPx / 2f - 46f, 54f, it.widthPx / 2f + 46f, 146f)
                it.copy(cutouts = listOf(lens), cutoutPathBounds = lens)
            },
        )
        fun IslandLayout.even() = kotlin.math.abs(pill.centerX - sensor!!.centerX) < 0.5f
        val wide = rest(448)
        assertTrue(wide.even() && wide.status!!.stack!!.faces == 2)
        val narrower = rest(430)
        assertTrue("one icon less, still even", narrower.even() && narrower.status!!.stack!!.faces == 1)
        val narrow = rest(280)
        assertTrue("no room for even sides", !narrow.even() && narrow.status!!.stack!!.faces == 1)
        for (layout in listOf(wide, narrower)) assertEquals(listOf(BarItem.BLUETOOTH, BarItem.HOTSPOT, BarItem.NETWORK, BarItem.SIGNAL, BarItem.BATTERY), layout.status!!.end!!.items)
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
        for (upright in DevicePresets.all) for (display in listOf(upright, DevicePresets.landscape(upright), DevicePresets.landscapeReversed(upright)))
            for (fontScale in listOf(0.85f, 1f, 1.3f, 2f)) for (placement in IslandPlacement.entries) for (offset in listOf(-60, 0, 25)) for (balanced in listOf(true, false))
                for (facts in listOf(quiet, crowded)) {
                    val on = display.copy(fontScale = fontScale)
                    val tuning = GeometryTuning(placement, offsetXDp = offset, showIdlePill = true, balancedSides = balanced, landscapeMode = LandscapeMode.FULL)
                    val bare = layout(facts, activity = false, tuning = tuning, on = on)
                    for (count in listOf(0, 1, 3, 12)) {
                        val layout = layout(facts.copy(apps = apps(count)), activity = false, tuning = tuning, on = on)
                        val name = "${on.name} font=$fontScale $placement offset=$offset balanced=$balanced icons=${facts.items.size} apps=$count"
                        // Moved by hand towards a side, a wide notch can leave no room for both.
                        if (offset == 0 || layout.cutout.kind != CutoutKind.WIDE_NOTCH) assertNotNull("$name: the clock shows", layout.status?.start)
                        assertTrue("$name: the battery shows", BarItem.BATTERY in layout.status?.end?.items.orEmpty())
                        assertEquals("$name: the bubbles keep what they hold", bare.status!!.start to bare.status!!.end, layout.status!!.start to layout.status!!.end)
                        assertSound(name, layout, on, moved = offset != 0)
                        assertStackSound(name, layout, moved = offset != 0)
                        val lens = IslandGeometry.classify(on).sensor
                        if (offset == 0 && lens != null) for (part in layout.status!!.capsules) assertFalse("$name: $part under the camera", part.intersects(lens))
                        if (layout.status!!.stack != null) stacks++
                    }
                }
        assertTrue("hardly any app icons: $stacks", stacks > 5000)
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
