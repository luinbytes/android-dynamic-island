package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.geometry.GeometryFixtures.EPS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/**
 * "Phone turned sideways": Hide, Slim and Full on a phone turned on its side, with the camera on the left
 * edge and on the right, for every preset and several hundred generated displays.
 */
class LandscapeSlimTest {
    private val portrait = GeometryFixtures.portraitPresets + GeometryFixtures.randomDisplays()
    private val turned = portrait.flatMap { listOf(DevicePresets.landscape(it), DevicePresets.landscapeReversed(it)) }
    private val phones = turned.filter { it.isLandscape }

    private val slim = GeometryTuning(landscapeMode = LandscapeMode.SLIM)

    /** Slim with every other setting moved: none of them may move the capsule. */
    private val slimTunings = GeometryFixtures.allTunings.map { it.copy(landscapeMode = LandscapeMode.SLIM) }

    private fun RectPx.containsRect(other: RectPx) =
        other.left >= left - EPS && other.top >= top - EPS && other.right <= right + EPS && other.bottom <= bottom + EPS

    private val holePresets = listOf(
        DevicePresets.centerHole,
        DevicePresets.pixel9ProXl,
        DevicePresets.centerHoleCoarse,
        DevicePresets.smallCenterHole,
        DevicePresets.compactPhone,
        DevicePresets.leftHole,
        DevicePresets.rightHole,
    )

    @Test
    fun aPunchHolePresetHasASideHoleOnTheEdgeItWasTurnedTo() {
        for (preset in holePresets) {
            val left = IslandGeometry.sideCutout(DevicePresets.landscape(preset))
            val right = IslandGeometry.sideCutout(DevicePresets.landscapeReversed(preset))
            assertNotNull(preset.name, left)
            assertNotNull(preset.name, right)
            assertEquals(preset.name, CutoutSide.LEFT, left!!.side)
            assertEquals(preset.name, CutoutSide.RIGHT, right!!.side)
            // The same hole the upright phone wraps, turned with the display.
            val upright = IslandGeometry.classify(preset).sensor!!
            assertEquals(preset.name, upright.width, left.sensor.height, EPS)
            assertEquals(preset.name, upright.height, left.sensor.width, EPS)
            assertEquals(preset.name, upright.top, left.sensor.left, EPS)
            assertEquals(preset.name, upright.top, DevicePresets.landscapeReversed(preset).widthPx - right.sensor.right, EPS)
            assertEquals(preset.name, upright.left, right.sensor.top, EPS)
            assertEquals(preset.name, preset.widthPx - upright.right, left.sensor.top, EPS)
        }
    }

    @Test
    fun aHoleWhoseReportReachesTheEdgeIsFoundAsItIsUpright() {
        val turned = DevicePresets.landscape(DevicePresets.centerHoleCoarse)
        // Reported from the edge inwards, 96 px deep and 72 px along the edge.
        assertEquals(0f, turned.cutouts.single().left, 0f)
        val hole = IslandGeometry.sideCutout(turned)!!.sensor
        assertEquals(72f, hole.width, EPS)
        assertEquals(72f, hole.height, EPS)
        assertEquals(96f, hole.right, EPS)
    }

    @Test
    fun notchesPillsTwoCamerasAndNoCameraGiveNoSideHole() {
        val none = listOf(
            DevicePresets.centerPill,
            DevicePresets.rightPill,
            DevicePresets.teardrop,
            DevicePresets.wideNotch,
            DevicePresets.tallNotch,
            DevicePresets.noCutout,
            DevicePresets.dualHoles,
        )
        for (preset in none) {
            assertNull(preset.name, IslandGeometry.sideCutout(DevicePresets.landscape(preset)))
            assertNull(preset.name, IslandGeometry.sideCutout(DevicePresets.landscapeReversed(preset)))
        }
        // Every preset is in one list or the other, apart from the one that is no phone.
        assertEquals(DevicePresets.all.size - 1, none.size + holePresets.size)
    }

    @Test
    fun onlyAPhoneOnItsSideHasASideHole() {
        for (preset in DevicePresets.all) assertNull(preset.name, IslandGeometry.sideCutout(preset))
        // A tablet or an unfolded foldable is wide as it stands and never counts as landscape.
        val foldable = DevicePresets.landscape(DevicePresets.foldableInner)
        assertFalse(foldable.isLandscape)
        assertNull(IslandGeometry.sideCutout(foldable))
        assertFalse(IslandGeometry.isSlim(foldable, slim))
    }

    @Test
    fun aCameraOnBothEdgesOrAwayFromThemIsNotASideHole() {
        val base = DevicePresets.landscape(DevicePresets.centerHole)
        val hole = base.cutouts.single()
        val mirrored = RectPx(base.widthPx - hole.right, hole.top, base.widthPx - hole.left, hole.bottom)
        assertNull(IslandGeometry.sideCutout(base.copy(cutouts = listOf(hole, mirrored), cutoutPathBounds = null)))
        val middle = hole.offset(base.widthPx / 2f, 0f)
        assertNull(IslandGeometry.sideCutout(base.copy(cutouts = listOf(middle), cutoutPathBounds = middle)))
        assertNull(IslandGeometry.sideCutout(base.copy(cutouts = emptyList(), cutoutPathBounds = null)))
        // Joined to the edge with a path that says so: a notch, not a hole.
        val joined = RectPx(0f, hole.top, hole.width, hole.bottom)
        assertNull(IslandGeometry.sideCutout(base.copy(cutouts = listOf(joined), cutoutPathBounds = joined)))
        // Too long to be one camera.
        val long = RectPx(hole.left, hole.top - 60f, hole.right, hole.bottom + 60f)
        assertNull(IslandGeometry.sideCutout(base.copy(cutouts = listOf(long), cutoutPathBounds = long)))
    }

    @Test
    fun hideShowsNothingAndFullFloatsAsBefore() {
        for (display in phones) {
            for (request in GeometryFixtures.requests) {
                val hidden = IslandGeometry.layout(display, GeometryTuning(showIdlePill = true), request)
                assertFalse(display.name, hidden.visible)
                assertFalse(display.name, hidden.isVertical)
                val full = IslandGeometry.layout(display, GeometryTuning(landscapeMode = LandscapeMode.FULL, showIdlePill = true), request)
                assertTrue(display.name, full.visible)
                assertFalse(display.name, full.isVertical)
                assertNull(display.name, full.sensor)
                assertEquals(display.name, display.widthPx / 2f, full.pill.centerX, EPS)
                // Hide is Full that is not drawn: the same rectangles, so nothing else changed.
                assertEquals(display.name, full.copy(visible = false), hidden)
            }
        }
    }

    @Test
    fun theDefaultIsHide() {
        assertEquals(LandscapeMode.HIDE, GeometryTuning().landscapeMode)
        assertTrue(GeometryTuning().hideInLandscape)
        assertFalse(GeometryTuning(landscapeMode = LandscapeMode.SLIM).hideInLandscape)
        assertFalse(GeometryTuning(landscapeMode = LandscapeMode.FULL).hideInLandscape)
    }

    @Test
    fun slimIsAnUprightCapsuleAroundTheHoleOrNothingAtAll() {
        var capsules = 0
        var hiddenWithHole = 0
        for (display in phones) {
            val hole = IslandGeometry.sideCutout(display)?.sensor
            for (tuning in slimTunings) {
                for (request in GeometryFixtures.requests) {
                    val layout = IslandGeometry.layout(display, tuning, request)
                    val what = "${display.name} $tuning $request"
                    val d = display.density
                    if (!layout.isVertical) {
                        // No hole to stand around, or no room around it: nothing, never a lopsided body.
                        assertFalse(what, layout.visible)
                        assertFalse(what, IslandGeometry.isSlim(display, tuning))
                        if (hole != null) hiddenWithHole++
                        continue
                    }
                    assertTrue(what, IslandGeometry.isSlim(display, tuning))
                    assertNotNull(what, hole)
                    hole!!
                    assertEquals(what, hole, layout.sensor)
                    assertTrue(what, layout.bubbles.isEmpty())
                    assertTrue(what, layout.body.isEmpty)
                    assertEquals(what, d, layout.density, 0f)
                    val pill = layout.pill
                    // Concentric, whatever the fine adjustment and the size settings say.
                    assertEquals(what, hole.centerX, pill.centerX, EPS)
                    assertEquals(what, hole.centerY, pill.centerY, EPS)
                    assertTrue(what, pill.left >= d - EPS && pill.top >= d - EPS)
                    assertTrue(what, pill.right <= display.widthPx - d + EPS && pill.bottom <= display.heightPx - d + EPS)
                    if (request.mode == IslandPresentation.IDLE) {
                        // At rest: not drawn, and the ring around the hole that the capsule grows out of.
                        assertFalse(what, layout.visible)
                        assertEquals(what, IslandPresentation.IDLE, layout.mode)
                        assertTrue(what, pill.containsRect(hole))
                        continue
                    }
                    capsules++
                    assertTrue(what, layout.visible)
                    // One shape for everything: a card or a pop up asked for comes out as the capsule.
                    assertEquals(what, IslandPresentation.COMPACT, layout.mode)
                    assertEquals(what, layout, IslandGeometry.layout(display, tuning, LayoutRequest(IslandPresentation.COMPACT)))
                    assertTrue(what, pill.height > pill.width)
                    assertTrue(what, pill.width >= IslandGeometry.SLIM_MIN_WIDTH_DP * d - EPS)
                    assertEquals(what, pill.width / 2f, layout.topRadiusPx, EPS)
                    assertEquals(what, pill.width / 2f, layout.bottomRadiusPx, EPS)
                    // At least 4 dp of black all the way round the hole.
                    assertTrue(what, pill.inset(4f * d, 4f * d).containsRect(hole))
                    val leading = layout.leading
                    val trailing = layout.trailing
                    for (slot in listOf(leading, trailing)) {
                        assertTrue(what, pill.containsRect(slot))
                        assertFalse(what, slot.intersects(hole))
                        assertTrue(what, slot.height >= 20f * d - EPS)
                        assertTrue(what, slot.width >= 20f * d - EPS)
                        assertEquals(what, hole.centerX, slot.centerX, EPS)
                        // Inside the straight part or the shoulder of the round end, never past it.
                        assertTrue(what, slot.top >= pill.top + 4f * d - EPS && slot.bottom <= pill.bottom - 4f * d + EPS)
                    }
                    assertTrue(what, leading.bottom <= hole.top + EPS)
                    assertTrue(what, trailing.top >= hole.bottom - EPS)
                    // The same black above the hole as below it.
                    assertEquals(what, hole.top - leading.bottom, trailing.top - hole.bottom, EPS)
                    assertEquals(what, leading.top - pill.top, pill.bottom - trailing.bottom, EPS)
                }
            }
        }
        assertTrue("no capsule was checked", capsules > 1_000)
        assertTrue("no hole without room for a capsule was checked", hiddenWithHole > 0)
    }

    @Test
    fun aHoleNearACornerOfTheTurnedPhoneGetsNoCapsule() {
        for (preset in listOf(DevicePresets.leftHole, DevicePresets.rightHole)) {
            for (display in listOf(DevicePresets.landscape(preset), DevicePresets.landscapeReversed(preset))) {
                assertNotNull(display.name, IslandGeometry.sideCutout(display))
                assertFalse(display.name, IslandGeometry.isSlim(display, slim))
                assertFalse(display.name, IslandGeometry.layout(display, slim, LayoutRequest(IslandPresentation.COMPACT)).visible)
            }
        }
    }

    @Test
    fun theCapsuleOnTheOwnersPhone() {
        val display = DevicePresets.landscape(DevicePresets.pixel9ProXl)
        val layout = IslandGeometry.layout(display, slim, LayoutRequest(IslandPresentation.COMPACT))
        val d = display.density
        // A 92 px hole 54 px from the edge: 5 dp of black either side, a 20 dp slot above and below.
        assertEquals(RectPx(54f, 626f, 146f, 718f), layout.sensor)
        assertEquals(92f + 10f * d, layout.pill.width, EPS)
        assertEquals(92f + 2f * 28f * d, layout.pill.height, EPS)
        assertEquals(100f, layout.pill.centerX, EPS)
        assertEquals(672f, layout.pill.centerY, EPS)
        assertEquals(3f * d, layout.sensor!!.top - layout.leading.bottom, EPS)
        assertEquals(5f * d, layout.leading.top - layout.pill.top, EPS)
    }

    @Test
    fun slimChangesNothingOnAPhoneHeldUprightOrOnATablet() {
        val wide = turned.filterNot { it.isLandscape }
        assertTrue(wide.isNotEmpty())
        for (display in portrait + wide) {
            for (request in GeometryFixtures.requests) {
                for (base in listOf(GeometryTuning(), GeometryTuning(placement = IslandPlacement.CENTER, showIdlePill = true))) {
                    val expected = IslandGeometry.layout(display, base, request)
                    assertEquals(display.name, expected, IslandGeometry.layout(display, base.copy(landscapeMode = LandscapeMode.SLIM), request))
                    assertEquals(display.name, expected, IslandGeometry.layout(display, base.copy(landscapeMode = LandscapeMode.FULL), request))
                }
            }
        }
    }

    @Test
    fun theCapsuleIsTheSameOnEitherEdge() {
        for (preset in holePresets) {
            val left = IslandGeometry.layout(DevicePresets.landscape(preset), slim, LayoutRequest(IslandPresentation.COMPACT))
            val reversed = DevicePresets.landscapeReversed(preset)
            val right = IslandGeometry.layout(reversed, slim, LayoutRequest(IslandPresentation.COMPACT))
            assertEquals(preset.name, left.visible, right.visible)
            if (!left.visible) continue
            assertEquals(preset.name, left.pill.width, right.pill.width, EPS)
            assertEquals(preset.name, left.pill.height, right.pill.height, EPS)
            assertEquals(preset.name, left.pill.left, reversed.widthPx - right.pill.right, EPS)
            assertTrue(preset.name, abs(max(left.pill.centerY, right.pill.centerY) - reversed.heightPx / 2f) < reversed.heightPx / 2f)
        }
    }
}
