package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each named preset must be recognised as the cutout family its description promises. */
class CutoutClassificationTest {

    private fun assertCutout(
        display: DisplaySpec,
        kind: CutoutKind,
        side: CutoutSide,
        attached: Boolean,
        sensor: RectPx?,
    ) {
        val info = IslandGeometry.classify(display)
        assertEquals("${display.name}: kind", kind, info.kind)
        assertEquals("${display.name}: side", side, info.side)
        assertEquals("${display.name}: attached", attached, info.attachedToTop)
        assertEquals("${display.name}: sensor", sensor, info.sensor)
    }

    @Test
    fun centreHoles() {
        assertCutout(DevicePresets.centerHole, CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, RectPx(503f, 30f, 577f, 104f))
        // The outline is tighter than the bounding box and is the one to trust.
        assertCutout(DevicePresets.smallCenterHole, CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, RectPx(684f, 32f, 756f, 104f))
        assertCutout(DevicePresets.compactPhone, CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, RectPx(336f, 14f, 384f, 62f))
    }

    @Test
    fun coarseCentreHoleIsRefinedToAFloatingHole() {
        // Reported as a 72 x 96 box from the top edge: the round hole is the square at its bottom.
        assertCutout(DevicePresets.centerHoleCoarse, CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, RectPx(504f, 24f, 576f, 96f))
    }

    @Test
    fun centrePill() {
        assertCutout(DevicePresets.centerPill, CutoutKind.CENTER_PILL, CutoutSide.CENTER, false, RectPx(402f, 33f, 777f, 144f))
    }

    @Test
    fun dualHolesMergeIntoOnePill() {
        assertCutout(DevicePresets.dualHoles, CutoutKind.CENTER_PILL, CutoutSide.CENTER, false, RectPx(430f, 34f, 620f, 114f))
    }

    @Test
    fun cornerHoles() {
        assertCutout(DevicePresets.leftHole, CutoutKind.CORNER_HOLE, CutoutSide.LEFT, false, RectPx(44f, 34f, 124f, 114f))
        assertCutout(DevicePresets.rightHole, CutoutKind.CORNER_HOLE, CutoutSide.RIGHT, false, RectPx(1262f, 36f, 1370f, 144f))
        assertCutout(DevicePresets.rightPill, CutoutKind.CORNER_HOLE, CutoutSide.RIGHT, false, RectPx(1130f, 34f, 1372f, 148f))
        assertCutout(DevicePresets.foldableInner, CutoutKind.CORNER_HOLE, CutoutSide.RIGHT, false, RectPx(1500f, 28f, 1570f, 98f))
    }

    @Test
    fun notches() {
        assertCutout(DevicePresets.teardrop, CutoutKind.NOTCH, CutoutSide.CENTER, true, RectPx(470f, 0f, 610f, 82f))
        assertCutout(DevicePresets.wideNotch, CutoutKind.WIDE_NOTCH, CutoutSide.CENTER, true, RectPx(267f, 0f, 903f, 96f))
        assertCutout(DevicePresets.tallNotch, CutoutKind.WIDE_NOTCH, CutoutSide.CENTER, true, RectPx(300f, 0f, 1140f, 171f))
    }

    @Test
    fun noCutout() {
        assertCutout(DevicePresets.noCutout, CutoutKind.NONE, CutoutSide.CENTER, false, null)
    }

    @Test
    fun everyPresetIsCoveredByThisTest() {
        assertEquals(14, DevicePresets.all.size)
        assertEquals("preset names are unique", DevicePresets.all.size, DevicePresets.all.map { it.name }.toSet().size)
        for (display in DevicePresets.all) {
            assertFalse(display.name, display.isLandscape)
            assertTrue(display.name, display.name.isNotBlank())
        }
    }

    @Test
    fun landscapeNeverWrapsACutout() {
        for (display in DevicePresets.all) {
            val turned = DevicePresets.landscape(display)
            // Only a phone on its side counts as landscape: tablets and unfolded foldables stay put.
            assertEquals(turned.name, turned.heightPx / turned.density < 600f, turned.isLandscape)
            assertEquals(1, turned.rotation)
            assertEquals(display.heightPx, turned.widthPx)
            assertEquals(display.cutouts.size, turned.cutouts.size)
            // A portrait top cutout ends up on the left edge.
            for (rect in turned.cutouts) assertTrue(turned.name, rect.right <= turned.widthPx * 0.25f)
            assertCutout(turned, CutoutKind.NONE, CutoutSide.CENTER, false, null)
        }
    }

    @Test
    fun centrePlacementDropsCornerCutoutsOnly() {
        for (display in DevicePresets.all) {
            val auto = IslandGeometry.classify(display)
            val centred = IslandGeometry.classify(display, IslandPlacement.CENTER)
            if (auto.side == CutoutSide.CENTER) {
                assertEquals(display.name, auto, centred)
            } else {
                assertEquals(display.name, CutoutKind.NONE, centred.kind)
                assertNull(display.name, centred.sensor)
            }
        }
    }

    private fun display(vararg cutouts: RectPx, path: RectPx? = null) = DisplaySpec(
        widthPx = 1080,
        heightPx = 2400,
        density = 3f,
        statusBarHeightPx = 90,
        cutouts = cutouts.toList(),
        cutoutPathBounds = path,
        name = "custom",
    )

    @Test
    fun cutoutsAwayFromTheTopAreIgnored() {
        // Bottom, side and empty rectangles, as `getBoundingRects` reports them for other edges.
        val spec = display(
            RectPx(500f, 2300f, 580f, 2400f),
            RectPx(0f, 1000f, 80f, 1400f),
            RectPx(1000f, 900f, 1080f, 1500f),
            RectPx(0f, 0f, 0f, 0f),
        )
        assertCutout(spec, CutoutKind.NONE, CutoutSide.CENTER, false, null)
    }

    @Test
    fun aTopCutoutIsFoundAmongOtherEdges() {
        val hole = RectPx(500f, 30f, 580f, 110f)
        assertCutout(display(RectPx(500f, 2300f, 580f, 2400f), hole), CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, hole)
    }

    @Test
    fun distantHolesAreNotMergedAndTheCentralOneWins() {
        val corner = RectPx(40f, 30f, 120f, 110f)
        val centre = RectPx(500f, 30f, 580f, 110f)
        assertCutout(display(corner, centre), CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, centre)
        assertCutout(display(centre, corner), CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, centre)
    }

    @Test
    fun anImplausibleOutlineIsIgnored() {
        val hole = RectPx(500f, 30f, 580f, 110f)
        // An outline for some other part of the display must not move the Island.
        assertCutout(display(hole, path = RectPx(0f, 2300f, 1080f, 2400f)), CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, hole)
        assertCutout(display(hole, path = RectPx(0f, 0f, 0f, 0f)), CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, hole)
        // Nor may a speck of an outline shrink the covered area to nothing.
        assertCutout(display(hole, path = RectPx(538f, 68f, 542f, 72f)), CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, hole)
    }

    @Test
    fun anOutlineRefinesACoarseBox() {
        val outline = RectPx(504f, 24f, 576f, 96f)
        assertCutout(display(RectPx(504f, 0f, 576f, 96f), path = outline), CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, outline)
    }

    @Test
    fun aCoarseCornerBoxIsRefinedToo() {
        assertCutout(
            display(RectPx(60f, 0f, 132f, 100f)),
            CutoutKind.CORNER_HOLE, CutoutSide.LEFT, false, RectPx(60f, 28f, 132f, 100f),
        )
    }

    @Test
    fun aShallowBoxAtTheEdgeIsARealNotch() {
        assertCutout(display(RectPx(480f, 0f, 600f, 80f)), CutoutKind.NOTCH, CutoutSide.CENTER, true, RectPx(480f, 0f, 600f, 80f))
    }

    @Test
    fun slightlyOffCentreStillCountsAsCentre() {
        val hole = RectPx(600f, 30f, 680f, 110f)
        assertCutout(display(hole), CutoutKind.CENTER_HOLE, CutoutSide.CENTER, false, hole)
        val far = RectPx(760f, 30f, 840f, 110f)
        assertCutout(display(far), CutoutKind.CORNER_HOLE, CutoutSide.RIGHT, false, far)
    }

    // Size hints: the renderer and the geometry must agree on these without measuring.

    private fun content(
        template: IslandTemplate,
        accessory: IslandAccessory = IslandAccessory.None,
        actions: Boolean = false,
        progress: IslandProgress? = null,
        subtitle: String? = null,
    ) = IslandContent(
        template = template,
        icon = IslandIcon.Glyph(IslandGlyph.APP),
        accent = 0,
        title = "Title",
        subtitle = subtitle,
        accessory = accessory,
        progress = progress,
        actions = if (actions) listOf(IslandAction("a", "Action")) else emptyList(),
    )

    @Test
    fun requestsCarryTheContentSizes() {
        val timer = content(IslandTemplate.TIMER, IslandAccessory.Countdown(0L))
        val compact = IslandSizing.request(IslandPresentation.COMPACT, timer, bubbleCount = 0)
        assertEquals(IslandSizing.ICON_DP, compact.leadingDp, 0f)
        assertEquals(46f, compact.trailingDp, 0f)
        assertEquals(0, compact.bubbleCount)

        val multiple = IslandSizing.request(IslandPresentation.MULTIPLE, timer, bubbleCount = 7)
        assertEquals("never more than two bubbles", 2, multiple.bubbleCount)
        assertEquals(0, IslandSizing.request(IslandPresentation.MULTIPLE, timer, bubbleCount = -3).bubbleCount)

        assertEquals(84f, IslandSizing.request(IslandPresentation.EXPANDED, timer, 0).bodyHeightDp, 0f)
        assertEquals(48f, IslandSizing.request(IslandPresentation.ALERT, timer, 0).bodyHeightDp, 0f)
        assertEquals(58f, IslandSizing.request(IslandPresentation.ALERT, content(IslandTemplate.STATUS, subtitle = "More"), 0).bodyHeightDp, 0f)
        assertEquals(IslandPresentation.IDLE, IslandSizing.request(IslandPresentation.IDLE, null, 0).mode)
        assertTrue(IslandSizing.request(IslandPresentation.EXPANDED, null, 0).bodyHeightDp > 0f)
    }

    @Test
    fun sizeHintsStayInsideTheRangesTheGeometryIsTestedWith() {
        val accessories = listOf(
            IslandAccessory.None,
            IslandAccessory.Label(""),
            IslandAccessory.Label("9"),
            IslandAccessory.Label("A very long label that cannot fit"),
            IslandAccessory.Countdown(0L),
            IslandAccessory.Stopwatch(0L),
            IslandAccessory.Frozen("1:23"),
            IslandAccessory.Frozen("12:34:56.789"),
            IslandAccessory.Ring(IslandProgress.Indeterminate),
            IslandAccessory.Waveform(true),
            IslandAccessory.Glyph(IslandGlyph.PLAY),
        )
        for (accessory in accessories) {
            val width = IslandSizing.accessoryWidthDp(accessory)
            assertTrue("$accessory -> $width", width in 0f..72f)
            if (accessory != IslandAccessory.None) assertTrue("$accessory -> $width", width >= 14f)
        }
        for (template in IslandTemplate.values()) {
            for (actions in listOf(false, true)) {
                for (progress in listOf(null, IslandProgress.Fraction(0.3f))) {
                    val height = IslandSizing.bodyHeightDp(content(template, actions = actions, progress = progress))
                    assertTrue("$template -> $height", height in 62f..152f)
                }
            }
        }
    }
}
