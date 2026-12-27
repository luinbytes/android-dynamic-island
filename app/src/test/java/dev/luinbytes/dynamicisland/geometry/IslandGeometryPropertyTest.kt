package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.geometry.GeometryFixtures.EPS
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Invariants that must hold on every display the app can meet: every preset, every preset in
 * landscape, and several hundred generated displays, under every tuning and content size.
 */
class IslandGeometryPropertyTest {

    private val portrait = GeometryFixtures.portraitPresets + GeometryFixtures.randomDisplays()
    private val turned = portrait.map(DevicePresets::landscape)

    /** Phones on their side. Wide displays (tablets, unfolded foldables) are not landscape. */
    private val landscape = turned.filter { it.isLandscape }
    private val wideTurned = turned.filterNot { it.isLandscape }

    /** Collects violations so one run reports every broken case, not just the first. */
    private class Report {
        val failures = ArrayList<String>()
        var checked = 0

        fun expect(condition: Boolean, message: () -> String) {
            checked++
            if (!condition) failures += message()
        }

        fun assertClean() {
            assertTrue("no case was checked", checked > 0)
            if (failures.isNotEmpty()) {
                fail("${failures.size} of $checked checks failed. First ones:\n" + failures.take(12).joinToString("\n"))
            }
        }
    }

    private fun forEachLayout(
        displays: List<DisplaySpec>,
        tunings: List<GeometryTuning>,
        requests: List<LayoutRequest> = GeometryFixtures.requests,
        block: Report.(DisplaySpec, GeometryTuning, LayoutRequest, IslandLayout, () -> String) -> Unit,
    ) {
        val report = Report()
        for (display in displays) {
            for (tuning in tunings) {
                for (request in requests) {
                    val layout = IslandGeometry.layout(display, tuning, request)
                    report.block(display, tuning, request, layout) {
                        GeometryFixtures.describe(display, tuning, request) + "\n   -> pill=${layout.pill} sensor=${layout.sensor} " +
                            "leading=${layout.leading} trailing=${layout.trailing} body=${layout.body} bubbles=${layout.bubbles}"
                    }
                }
            }
        }
        report.assertClean()
    }

    private fun RectPx.containsRect(other: RectPx, eps: Float = EPS): Boolean =
        other.left >= left - eps && other.right <= right + eps && other.top >= top - eps && other.bottom <= bottom + eps

    /** True when the two overlap by more than rounding noise. */
    private fun RectPx.overlaps(other: RectPx): Boolean = inset(EPS, EPS).intersects(other)

    /** A card or pop up that drops a body. A wing is laid out as a pill and is checked as one. */
    private fun IslandLayout.isCard() = (mode == IslandPresentation.EXPANDED || mode == IslandPresentation.ALERT) && !body.isEmpty

    private fun LayoutRequest.isCard() = (mode == IslandPresentation.EXPANDED || mode == IslandPresentation.ALERT) && !isWing

    /** Everything laid out as one row around the sensor: activities and wings. */
    private fun LayoutRequest.isRow() = mode == IslandPresentation.COMPACT || mode == IslandPresentation.MULTIPLE || isWing

    private fun IslandLayout.isCompact() = mode == IslandPresentation.COMPACT || mode == IslandPresentation.MULTIPLE

    /**
     * The camera a layout has to respect: the sensor it wraps or, for a card under Centre
     * placement, the corner camera the pill ignores but the card still reaches.
     */
    private fun IslandLayout.camera(display: DisplaySpec): RectPx? =
        sensor ?: if (isCard()) IslandGeometry.classify(display).sensor else null

    @Test
    fun theSensorIsAlwaysCovered() {
        forEachLayout(portrait, GeometryFixtures.unshiftedTunings) { _, _, _, layout, describe ->
            val sensor = layout.sensor ?: return@forEachLayout
            expect(layout.sensor == layout.cutout.sensor) { "layout sensor differs from the classified one: ${describe()}" }
            if (layout.isCard()) {
                // A card may sit clear of a corner camera on a wide display, but must never
                // leave a camera half covered.
                if (layout.pill.inset(EPS, 0f).overlapsHorizontally(sensor)) {
                    expect(layout.pill.containsRect(sensor)) { "card leaves the sensor half covered: ${describe()}" }
                }
            } else {
                expect(layout.pill.containsRect(sensor)) { "body does not cover the sensor: ${describe()}" }
            }
        }
    }

    @Test
    fun cardsCoverACentredSensorOnEveryPhone() {
        // Stronger than the rule above: when the camera is near the middle, the card is always over it.
        forEachLayout(
            portrait,
            GeometryFixtures.unshiftedTunings,
            GeometryFixtures.requests.filter { it.isCard() },
        ) { _, _, _, layout, describe ->
            val sensor = layout.sensor ?: return@forEachLayout
            if (layout.cutout.side == CutoutSide.CENTER) {
                expect(layout.pill.containsRect(sensor)) { "card does not cover a centred sensor: ${describe()}" }
            }
        }
    }

    @Test
    fun theBodyStaysOnTheScreen() {
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings) { display, _, _, layout, describe ->
            val pill = layout.pill
            val margin = IslandSizing.SCREEN_MARGIN_DP * display.density
            val width = display.widthPx.toFloat()
            val sensor = layout.camera(display)
            // The margin yields only to a camera that itself sits inside it.
            var leftBound = if (sensor != null) min(margin, max(0f, sensor.left)) else margin
            var rightBound = if (sensor != null) max(width - margin, min(width, sensor.right)) else width - margin
            if (layout.isCard() && sensor != null) {
                // Cards stay centred, so a camera at one edge may pull both sides out equally.
                val symmetric = min(leftBound, width - rightBound)
                leftBound = symmetric
                rightBound = width - symmetric
            }
            expect(!pill.isEmpty) { "empty body: ${describe()}" }
            expect(pill.left >= leftBound - EPS) { "body past the left edge (bound $leftBound): ${describe()}" }
            expect(pill.right <= rightBound + EPS) { "body past the right edge (bound $rightBound): ${describe()}" }
            expect(pill.top >= -EPS) { "body above the screen: ${describe()}" }
            expect(pill.bottom <= display.heightPx + EPS) { "body below the screen: ${describe()}" }
            expect(pill.height <= display.heightPx) { "body taller than the screen: ${describe()}" }
            if (!layout.cutout.attachedToTop) {
                expect(pill.top >= display.density - EPS) { "floating body touches the top edge: ${describe()}" }
            }
            expect(layout.density == display.density) { "density lost: ${describe()}" }
        }
    }

    @Test
    fun layoutEchoesTheRequestedMode() {
        forEachLayout(portrait.take(40), GeometryFixtures.allTunings) { _, _, request, layout, describe ->
            expect(layout.mode == request.mode) { "mode changed: ${describe()}" }
        }
    }

    /**
     * The smallest width in which an icon or a short label is still readable: the 20 dp minimum
     * region, reduced only by the user's own "narrower" setting (0.8 at most, so 16 dp).
     */
    private fun usableWidth(display: DisplaySpec, tuning: GeometryTuning): Float =
        IslandSizing.MIN_REGION_DP * display.density * min(1f, tuning.widthScale)

    @Test
    fun compactContentFitsBesideTheSensor() {
        val compactRequests = GeometryFixtures.requests.filter { it.isRow() }
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings, compactRequests) { display, tuning, request, layout, describe ->
            val pill = layout.pill
            val leading = layout.leading
            val trailing = layout.trailing
            val usable = usableWidth(display, tuning)
            val shifted = tuning.offsetXDp != 0 || tuning.offsetYDp != 0

            expect(pill.containsRect(leading)) { "leading outside the body: ${describe()}" }
            expect(pill.containsRect(trailing)) { "trailing outside the body: ${describe()}" }
            expect(leading.right <= trailing.left + EPS) { "leading is not left of trailing: ${describe()}" }
            expect(!leading.overlaps(trailing)) { "leading and trailing overlap: ${describe()}" }
            expect(leading.width >= usable - EPS) { "leading narrower than ${usable}px: ${describe()}" }
            // An icon needs height as well as width.
            val usableHeight = 16f * display.density
            expect(leading.height >= usableHeight - EPS) { "leading too short: ${describe()}" }
            if (request.trailingDp > 0f) {
                expect(trailing.width >= usable - EPS) { "trailing narrower than ${usable}px: ${describe()}" }
                expect(trailing.height >= usableHeight - EPS) { "trailing too short: ${describe()}" }
            } else {
                // Nothing to show there, so no room is kept for it.
                expect(trailing.width <= EPS) { "room kept for a trailing side that shows nothing: ${describe()}" }
            }
            expect(layout.bubbles.isEmpty() || !request.isWing) { "a wing has bubbles: ${describe()}" }
            expect(layout.body.isEmpty) { "compact layout has a card body: ${describe()}" }

            val sensor = layout.sensor
            if (sensor != null && !shifted) {
                expect(!leading.overlaps(sensor)) { "leading is over the sensor: ${describe()}" }
                expect(!trailing.overlaps(sensor)) { "trailing is over the sensor: ${describe()}" }
            }
        }
    }

    @Test
    fun compactContentGetsTheWidthItAskedForWhenThereIsRoom() {
        // On the presets with a small centred hole there is always room for the widest content.
        val roomy = listOf(DevicePresets.centerHole, DevicePresets.centerHoleCoarse, DevicePresets.smallCenterHole, DevicePresets.noCutout)
        val compactRequests = GeometryFixtures.requests.filter { it.mode == IslandPresentation.COMPACT }
        forEachLayout(roomy, listOf(GeometryTuning(), GeometryTuning(widthScale = 1.4f)), compactRequests) { display, tuning, request, layout, describe ->
            val wantLeading = max(request.leadingDp, IslandSizing.MIN_REGION_DP) * display.density * tuning.widthScale
            val wantTrailing = if (request.trailingDp > 0f) {
                max(request.trailingDp, IslandSizing.MIN_REGION_DP) * display.density * tuning.widthScale
            } else {
                0f
            }
            expect(abs(layout.leading.width - wantLeading) <= EPS) { "leading squeezed: ${describe()}" }
            expect(abs(layout.trailing.width - wantTrailing) <= EPS) { "trailing squeezed: ${describe()}" }
        }
    }

    @Test
    fun thePillIsNeverWiderThanItsContentNeeds() {
        // Each side of a centred sensor is its content, 4 dp of black to the sensor and 8 dp to the
        // end of the pill. With nothing to show on a side, the sensor keeps only its own rim.
        // That is the hugging body; "Balanced sides" is checked on its own below. Soft padding
        // leaves the ends as they are and puts up to half of the difference between the sides
        // beside the camera, on the shorter one.
        val requests = GeometryFixtures.requests.filter { it.isRow() }
        forEachLayout(portrait, listOf(GeometryTuning(balancedSides = false)), requests) { display, _, request, layout, describe ->
            val d = display.density
            val sensor = layout.sensor
            val pill = layout.pill
            val leading = layout.leading
            val trailing = layout.trailing
            val wanted = { dp: Float -> max(dp, IslandSizing.MIN_REGION_DP) * d }
            expect(leading.width <= wanted(request.leadingDp) + EPS) { "leading wider than asked: ${describe()}" }
            expect(trailing.width <= (if (request.trailingDp > 0f) wanted(request.trailingDp) else 0f) + EPS) {
                "trailing wider than asked: ${describe()}"
            }
            if (sensor == null) {
                val between = if (request.trailingDp > 0f) IslandSizing.CONTENT_GAP_DP * d else 0f
                val needed = 2f * IslandSizing.END_PAD_DP * d + leading.width + between + trailing.width
                expect(abs(pill.width - needed) <= EPS) { "floating pill is not its content plus padding: ${describe()}" }
                return@forEachLayout
            }
            if (layout.cutout.side != CutoutSide.CENTER || leading.top >= sensor.bottom - EPS) return@forEachLayout
            val rim = max(IslandSizing.SENSOR_PAD_DP * d, (pill.height - min(sensor.width, sensor.height)) / 2f)
            val around = (IslandSizing.SENSOR_GAP_DP + IslandSizing.END_PAD_DP) * d
            val before = around + leading.width
            val after = if (request.trailingDp > 0f) around + trailing.width else rim
            val softBefore = sensor.left - pill.left - before
            val softAfter = pill.right - sensor.right - after
            expect(softBefore in -EPS..max(0f, after - before) / 2f + EPS) { "leading side reaches $softBefore too far: ${describe()}" }
            expect(softAfter in -EPS..max(0f, before - after) / 2f + EPS) { "trailing side reaches $softAfter too far: ${describe()}" }
            expect(abs(leading.left - pill.left - IslandSizing.END_PAD_DP * d) <= EPS) { "slack before the leading content: ${describe()}" }
            if (request.trailingDp > 0f) {
                expect(abs(pill.right - trailing.right - IslandSizing.END_PAD_DP * d) <= EPS) { "slack after the trailing content: ${describe()}" }
            }
        }
    }

    @Test
    fun balancedSidesPutACentredSensorInTheMiddleOfTheBody() {
        // Pills and wings on their own: nothing beside them can argue with the symmetry.
        val requests = GeometryFixtures.requests.filter { it.isRow() && it.bubbleCount == 0 }
        val tunings = GeometryFixtures.unshiftedTunings.filter { it.balancedSides }
        var centred = 0
        forEachLayout(portrait, tunings, requests) { display, _, request, layout, describe ->
            if (layout.cutout.side != CutoutSide.CENTER) return@forEachLayout
            val sensor = layout.sensor
            val pill = layout.pill
            val middle = sensor?.centerX ?: (display.widthPx / 2f)
            centred++
            expect(abs(pill.centerX - middle) < 1f) { "body is not centred on the camera: ${describe()}" }
            if (sensor == null || layout.leading.top >= sensor.bottom - EPS) return@forEachLayout
            // The content stays against the camera; the spare black goes to the ends.
            val d = display.density
            expect(abs(sensor.left - layout.leading.right - IslandSizing.SENSOR_GAP_DP * d) <= EPS) { "leading does not hug the sensor: ${describe()}" }
            if (request.trailingDp > 0f) {
                expect(abs(layout.trailing.left - sensor.right - IslandSizing.SENSOR_GAP_DP * d) <= EPS) { "trailing does not hug the sensor: ${describe()}" }
            }
            // No wider than twice the wider side.
            val widerSide = max(sensor.left - layout.leading.left, layout.trailing.right - sensor.right) + IslandSizing.END_PAD_DP * d
            val rim = max(IslandSizing.SENSOR_PAD_DP * d, (pill.height - min(sensor.width, sensor.height)) / 2f)
            expect(pill.width <= sensor.width + 2f * max(widerSide, rim) + EPS) { "body wider than its wider side needs: ${describe()}" }
        }
        assertTrue("no centred display was checked", centred > 0)
    }

    @Test
    fun balancedSidesChangeNothingBesideACornerSensor() {
        val requests = GeometryFixtures.requests.filter { it.isRow() }
        forEachLayout(portrait, listOf(GeometryTuning()), requests) { display, _, request, layout, describe ->
            if (layout.cutout.side == CutoutSide.CENTER) return@forEachLayout
            val hugging = IslandGeometry.layout(display, GeometryTuning(balancedSides = false), request)
            expect(layout == hugging) { "the setting moved a corner body: ${describe()}" }
        }
    }

    @Test
    fun balancedSidesKeepTheBubblesOfTheHuggingBody() {
        val multiple = GeometryFixtures.requests.filter { it.mode == IslandPresentation.MULTIPLE }
        forEachLayout(portrait, listOf(GeometryTuning(), GeometryTuning(widthScale = 1.4f)), multiple) { display, tuning, request, layout, describe ->
            val hugging = IslandGeometry.layout(display, tuning.copy(balancedSides = false), request)
            expect(layout.bubbles.size >= hugging.bubbles.size) { "balancing cost a bubble: ${describe()}" }
        }
        // On the common phone the row of several activities is balanced too.
        for (request in multiple) {
            val layout = IslandGeometry.layout(DevicePresets.centerHole, GeometryTuning(), request)
            assertEquals(layout.sensor!!.centerX, layout.pill.centerX, 1f)
        }
    }

    private fun bubbleCapacity(display: DisplaySpec, pill: RectPx, size: Float, slack: Float): Int {
        val margin = IslandSizing.SCREEN_MARGIN_DP * display.density
        val step = IslandSizing.BUBBLE_GAP_DP * display.density + size
        val left = floor((pill.left - margin + slack) / step).toInt().coerceAtLeast(0)
        val right = floor((display.widthPx - margin - pill.right + slack) / step).toInt().coerceAtLeast(0)
        return left + right
    }

    @Test
    fun bubblesSitBesideTheBodyAndOnTheScreen() {
        val compactRequests = GeometryFixtures.requests.filter { it.isRow() }
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings, compactRequests) { display, tuning, request, layout, describe ->
            val d = display.density
            val margin = IslandSizing.SCREEN_MARGIN_DP * d
            val gap = IslandSizing.BUBBLE_GAP_DP * d
            val wanted = if (request.isWing) 0 else min(request.bubbleCount, 2)
            val bubbles = layout.bubbles
            val pill = layout.pill
            val shifted = tuning.offsetXDp != 0 || tuning.offsetYDp != 0

            expect(bubbles.size <= wanted) { "more bubbles than asked for: ${describe()}" }
            for ((index, bubble) in bubbles.withIndex()) {
                expect(abs(bubble.width - bubble.height) <= EPS) { "bubble is not round: ${describe()}" }
                // 20 dp at the very least: the shortest body setting beside a shallow notch.
                val air = if (layout.cutout.attachedToTop) 4f else 0f
                expect(bubble.width >= (IslandSizing.MIN_PILL_HEIGHT_DP * min(1f, tuning.heightScale) - air) * d - EPS) {
                    "bubble too small to tap: ${describe()}"
                }
                expect(bubble.height <= pill.height + EPS) { "bubble taller than the body: ${describe()}" }
                expect(!bubble.overlaps(pill)) { "bubble overlaps the body: ${describe()}" }
                val clearance = max(pill.left - bubble.right, bubble.left - pill.right)
                expect(clearance >= gap - EPS) { "bubble closer than the gap: ${describe()}" }
                expect(bubble.left >= margin - EPS && bubble.right <= display.widthPx - margin + EPS) {
                    "bubble off the side of the screen: ${describe()}"
                }
                expect(bubble.top >= -EPS && bubble.bottom <= display.heightPx + EPS) { "bubble off the screen: ${describe()}" }
                expect(bubble.top >= pill.top - EPS && bubble.bottom <= pill.bottom + EPS) {
                    "bubble not level with the body: ${describe()}"
                }
                expect(abs(bubble.centerY - pill.centerY) <= EPS) { "bubble not centred on the body: ${describe()}" }
                val sensor = layout.sensor
                if (sensor != null && !shifted) expect(!bubble.overlaps(sensor)) { "bubble over the sensor: ${describe()}" }
                for (other in bubbles.drop(index + 1)) {
                    expect(!bubble.overlaps(other)) { "bubbles overlap: ${describe()}" }
                    val apart = max(other.left - bubble.right, bubble.left - other.right)
                    expect(apart >= gap - EPS) { "bubbles closer than the gap: ${describe()}" }
                }
            }
            if (bubbles.size == 2) {
                expect(abs(bubbles[0].width - bubbles[1].width) <= EPS) { "bubbles differ in size: ${describe()}" }
            }

            // Wherever a bubble fits beside the final body, at full or at the reduced size, it is placed.
            if (bubbles.size < wanted) {
                val fitting = if (layout.cutout.attachedToTop) pill.height - 4f * d else pill.height
                val full = min(fitting, IslandSizing.MAX_PILL_HEIGHT_DP * d)
                val small = min(full, IslandSizing.MIN_PILL_HEIGHT_DP * d)
                val capacity = max(bubbleCapacity(display, pill, full, -EPS), bubbleCapacity(display, pill, small, -EPS))
                expect(bubbles.size >= min(wanted, capacity)) {
                    "room for $capacity bubbles but only ${bubbles.size} placed: ${describe()}"
                }
            }
        }
    }

    // region A first bubble that carries a reading

    /** Rows with bubbles, each asking for a first bubble from a circle to wider than is ever granted. */
    private fun capsuleRequests(random: java.util.Random): List<LayoutRequest> = buildList {
        val fixed = listOf(0f, 20f, 36f, 44f, 52f, 61f, 69.4f, 71f, 72f, 72.5f, 96f, 120f)
        for (base in GeometryFixtures.requests.filter { it.isRow() && !it.isWing && it.bubbleCount > 0 }) {
            for (width in fixed) add(base.copy(firstBubbleWidthDp = width))
            repeat(4) { add(base.copy(firstBubbleWidthDp = random.nextFloat() * 120f)) }
        }
    }

    private fun checkCapsules(displays: List<DisplaySpec>, tunings: List<GeometryTuning>, seed: Long) {
        forEachLayout(displays, tunings, capsuleRequests(java.util.Random(seed))) { display, tuning, request, layout, describe ->
            val d = display.density
            val margin = IslandSizing.SCREEN_MARGIN_DP * d
            val gap = IslandSizing.BUBBLE_GAP_DP * d
            val circles = IslandGeometry.layout(display, tuning, request.copy(firstBubbleWidthDp = 0f))
            val bubbles = layout.bubbles
            val pill = layout.pill

            // A capsule that only had room on the other side of the body leaves soft padding other
            // room than the circle did. Before that padding the body is the same all the same.
            val sameSide = bubbles.zip(circles.bubbles).all { (one, other) -> (one.centerX > pill.centerX) == (other.centerX > circles.pill.centerX) }
            val same = if (tuning.balancedSides || sameSide) {
                pill == circles.pill && layout.leading == circles.leading && layout.trailing == circles.trailing
            } else {
                layout.middle == circles.middle && abs(layout.leading.width - circles.leading.width) <= EPS && abs(layout.trailing.width - circles.trailing.width) <= EPS
            }
            expect(same) { "asking for a capsule moved the body: ${describe()}" }
            expect(bubbles.size == circles.bubbles.size) { "asking for a capsule changed the number of bubbles: ${describe()}" }
            for ((index, bubble) in bubbles.withIndex()) {
                expect(bubble.height <= pill.height + EPS) { "bubble taller than the body: ${describe()}" }
                expect(abs(bubble.centerY - pill.centerY) <= EPS) { "bubble not centred on the body: ${describe()}" }
                expect(bubble.width >= bubble.height - EPS) { "bubble narrower than it is tall: ${describe()}" }
                expect(!bubble.overlaps(pill)) { "bubble overlaps the body: ${describe()}" }
                val clearance = max(pill.left - bubble.right, bubble.left - pill.right)
                expect(clearance >= gap - EPS) { "bubble closer than the gap: ${describe()}" }
                expect(bubble.left >= margin - EPS && bubble.right <= display.widthPx - margin + EPS) {
                    "bubble off the side of the screen: ${describe()}"
                }
                val shifted = tuning.offsetXDp != 0 || tuning.offsetYDp != 0
                val sensor = layout.sensor
                if (sensor != null && !shifted) expect(!bubble.overlaps(sensor)) { "bubble over the sensor: ${describe()}" }
                for (other in bubbles.drop(index + 1)) {
                    expect(!bubble.overlaps(other)) { "bubbles overlap: ${describe()}" }
                    val apart = max(other.left - bubble.right, bubble.left - other.right)
                    expect(apart >= gap - EPS) { "bubbles closer than the gap: ${describe()}" }
                    expect(abs(other.height - bubble.height) <= EPS) { "bubbles differ in height: ${describe()}" }
                }
                if (index > 0) expect(abs(bubble.width - bubble.height) <= EPS) { "only the first bubble may widen: ${describe()}" }
            }
            val first = bubbles.firstOrNull() ?: return@forEachLayout
            val widened = first.width > first.height + EPS
            if (!widened) {
                // Not granted: exactly the circles that would have been drawn anyway.
                expect(bubbles == circles.bubbles) { "a refused capsule moved the circles: ${describe()}" }
                return@forEachLayout
            }
            expect(abs(first.width - request.firstBubbleWidthDp * d) <= EPS) { "capsule is not the width asked for: ${describe()}" }
            expect(first.width <= IslandSizing.MAX_BUBBLE_CAPSULE_DP * d + EPS) { "capsule wider than 72 dp: ${describe()}" }
            expect(bubbles.size == min(request.bubbleCount, 2)) { "a capsule where an activity got no bubble: ${describe()}" }
            expect(abs(first.height - circles.bubbles[0].height) <= EPS) { "capsule is not as tall as the circle it replaces: ${describe()}" }
            if (layout.cutout.side == CutoutSide.CENTER) {
                val keepOut = IslandSizing.STATUS_KEEP_OUT_DP * d
                expect(first.left >= keepOut - EPS && first.right <= display.widthPx - keepOut + EPS) {
                    "capsule reaches into the clock or the status icons: ${describe()}"
                }
            }
        }
    }

    @Test
    fun aWidenedFirstBubbleKeepsEveryRuleOfTheCirclesOnEveryPreset() {
        checkCapsules(GeometryFixtures.portraitPresets + landscape, GeometryFixtures.allTunings, seed = 5L)
    }

    @Test
    fun aWidenedFirstBubbleKeepsEveryRuleOfTheCirclesOnRandomDisplays() {
        checkCapsules(GeometryFixtures.randomDisplays(count = 240), listOf(GeometryTuning(), GeometryTuning(balancedSides = false), GeometryTuning(offsetXDp = 30)), seed = 6L)
    }

    @Test
    fun theCommonPhonesWidenTheFirstBubbleForAShortClock() {
        // "0:00" beside the icon, next to a music pill, with a second activity on the other side.
        val width = IslandSizing.bubbleCapsuleWidthDp(IslandAccessory.Countdown(0L), nowElapsedRealtime = -300_000L)
        assertTrue("a short clock asks for a capsule: $width", width > IslandSizing.MAX_PILL_HEIGHT_DP && width <= 72f)
        for (display in listOf(DevicePresets.centerHole, DevicePresets.pixel9ProXl, DevicePresets.leftHole, DevicePresets.rightHole)) {
            val request = LayoutRequest(IslandPresentation.MULTIPLE, trailingDp = 23f, bubbleCount = 2, firstBubbleWidthDp = width)
            val layout = IslandGeometry.layout(display, GeometryTuning(), request)
            assertEquals(display.name, 2, layout.bubbles.size)
            assertEquals(display.name, width * display.density, layout.bubbles[0].width, EPS)
            assertEquals(display.name, layout.bubbles[1].height, layout.bubbles[1].width, EPS)
        }
    }

    @Test
    fun aCapsuleThatWouldReachTheClockStaysACircle() {
        // A long pill on a narrow phone: the capsule would end 50 dp from the side of the screen.
        val display = DevicePresets.compactPhone
        val request = LayoutRequest(IslandPresentation.MULTIPLE, trailingDp = 96f, bubbleCount = 1, firstBubbleWidthDp = 70f)
        val layout = IslandGeometry.layout(display, GeometryTuning(), request)
        val circle = IslandGeometry.layout(display, GeometryTuning(), request.copy(firstBubbleWidthDp = 0f))
        assertEquals(circle.bubbles, layout.bubbles)
    }

    @Test
    fun onlyAClockOrAShortLabelAsksForACapsule() {
        fun width(accessory: IslandAccessory, fontScale: Float = 1f, now: Long? = 0L) =
            IslandSizing.bubbleCapsuleWidthDp(accessory, fontScale, now)
        // 8 + 16 + 4 + reading + 8.
        assertEquals(36f + IslandSizing.accessoryWidthDp(IslandAccessory.Label("5 min")), width(IslandAccessory.Label("5 min")), 0.01f)
        assertTrue(width(IslandAccessory.Countdown(9 * 60_000L)) > 0f)
        assertTrue(width(IslandAccessory.Countdown(59 * 60_000L)) > 0f)
        assertTrue(width(IslandAccessory.Stopwatch(-83_000L)) > 0f)
        assertTrue(width(IslandAccessory.Frozen("4:10")) > 0f)
        assertTrue(width(IslandAccessory.Label("54%")) > 0f)
        assertTrue(width(IslandAccessory.Label("Now")) > 0f)
        // Six characters are allowed, but wide ones still need more than 72 dp.
        assertEquals(0f, width(IslandAccessory.Label("12 min")), 0f)
        // Seven characters or more, or a clock with hours: too much for a bubble.
        assertEquals(0f, width(IslandAccessory.Label("Gate 12")), 0f)
        assertEquals(0f, width(IslandAccessory.Label("Arriving")), 0f)
        assertEquals(0f, width(IslandAccessory.Countdown(2 * 3_600_000L)), 0f)
        assertEquals(0f, width(IslandAccessory.Frozen("1:08:42")), 0f)
        assertEquals(0f, width(IslandAccessory.Label(" ")), 0f)
        // Nothing to spell out.
        assertEquals(0f, width(IslandAccessory.None), 0f)
        assertEquals(0f, width(IslandAccessory.Waveform(animating = true)), 0f)
        assertEquals(0f, width(IslandAccessory.Ring(IslandProgress.Fraction(0.5f))), 0f)
        assertEquals(0f, width(IslandAccessory.Glyph(IslandGlyph.LOCK)), 0f)
        // Never more than 72 dp, at any text size the Island draws at.
        for (scale in listOf(0.85f, 1f, 1.15f)) {
            for (text in listOf("1", "54%", "5 min", "Gate 4", "WWWWWW", "00:00")) {
                assertTrue(width(IslandAccessory.Label(text), scale) <= IslandSizing.MAX_BUBBLE_CAPSULE_DP)
            }
            assertTrue(width(IslandAccessory.Countdown(9 * 60_000L), scale) > 0f)
        }
    }

    // endregion

    @Test
    fun everyRequestedBubbleFitsBesideACentredHole() {
        // Phones with a centre punch hole are the common case and must never drop an activity.
        val holes = GeometryFixtures.portraitPresets.filter {
            IslandGeometry.classify(it).kind == CutoutKind.CENTER_HOLE
        }
        assertEquals(5, holes.size)
        val multiple = GeometryFixtures.requests.filter { it.mode == IslandPresentation.MULTIPLE }
        forEachLayout(holes + DevicePresets.noCutout, GeometryFixtures.unshiftedTunings, multiple) { _, _, request, layout, describe ->
            expect(layout.bubbles.size == min(request.bubbleCount, 2)) { "dropped a bubble: ${describe()}" }
        }
    }

    @Test
    fun everyPresetShowsAtLeastOneOtherActivity() {
        // Even the widest notch must not hide the fact that something else is running.
        val request = LayoutRequest(IslandPresentation.MULTIPLE, trailingDp = 46f, bubbleCount = 2)
        for (display in GeometryFixtures.portraitPresets) {
            val layout = IslandGeometry.layout(display, GeometryTuning(), request)
            assertTrue("${display.name} shows no bubble: ${layout.pill}", layout.bubbles.isNotEmpty())
        }
    }

    @Test
    fun aCardOnAWideDisplaySlidesOverToKeepTheCameraInside() {
        val display = DevicePresets.foldableInner
        val d = display.density
        for (mode in listOf(IslandPresentation.EXPANDED, IslandPresentation.ALERT)) {
            val layout = IslandGeometry.layout(display, GeometryTuning(), LayoutRequest(mode, bodyHeightDp = 80f))
            val sensor = layout.sensor!!
            assertTrue("$mode: the camera is outside the card", layout.pill.containsRect(sensor))
            assertEquals("$mode", IslandSizing.CARD_MAX_WIDTH_DP * d, layout.pill.width, EPS)
            assertEquals("$mode", sensor.right + IslandSizing.CARD_SENSOR_PAD_DP * d, layout.pill.right, EPS)
            assertTrue("$mode: the header is not beside the camera", layout.leading.right <= sensor.left && layout.trailing.right <= sensor.left)
            // The card grows out of the pill: it reaches towards the middle of the screen from it.
            val pill = IslandGeometry.layout(display, GeometryTuning(), LayoutRequest(IslandPresentation.COMPACT)).pill
            assertTrue("$mode", layout.pill.left <= pill.left && layout.pill.right >= pill.right - EPS)
        }
    }

    @Test
    fun aPopUpThatAsksForNoLessIsExactlyAsWideAsTheCardItOpensInto() {
        for (display in GeometryFixtures.portraitPresets) {
            val card = IslandGeometry.layout(display, GeometryTuning(), LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 80f))
            val popUp = IslandGeometry.layout(display, GeometryTuning(), LayoutRequest(IslandPresentation.ALERT, bodyHeightDp = 40f))
            assertEquals(display.name, card.pill.left, popUp.pill.left, EPS)
            assertEquals(display.name, card.pill.right, popUp.pill.right, EPS)
            assertEquals(display.name, card.body.width, popUp.body.width, EPS)
        }
    }

    @Test
    fun cardsAreCentredWithTheBodyBelowTheSensor() {
        val cardRequests = GeometryFixtures.requests.filter { it.isCard() }
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings, cardRequests) { display, tuning, request, layout, describe ->
            val d = display.density
            val pill = layout.pill
            val body = layout.body
            val shifted = tuning.offsetXDp != 0 || tuning.offsetYDp != 0

            // Centred, except where the display is wider than a card and the card had to slide
            // over to keep the camera inside it.
            val wrapped = layout.sensor
            val slid = wrapped != null && pill.left <= wrapped.left + EPS && pill.right >= wrapped.right - EPS && pill.width <= IslandSizing.CARD_MAX_WIDTH_DP * d + EPS &&
                (wrapped.right > display.widthPx / 2f + pill.width / 2f - IslandSizing.CARD_SENSOR_PAD_DP * d - EPS ||
                    wrapped.left < display.widthPx / 2f - pill.width / 2f + IslandSizing.CARD_SENSOR_PAD_DP * d + EPS)
            expect(abs(pill.centerX - display.widthPx / 2f) <= EPS || slid) { "card is not centred: ${describe()}" }
            expect(pill.left >= -EPS && pill.right <= display.widthPx + EPS) { "card off the screen: ${describe()}" }
            expect(!body.isEmpty && pill.containsRect(body)) { "card body outside the card: ${describe()}" }
            expect(abs(body.centerX - pill.centerX) <= EPS) { "card body is not centred: ${describe()}" }
            expect(abs(body.height - request.bodyHeightDp * d) <= EPS) { "card body has the wrong height: ${describe()}" }
            expect(body.width >= 240f * d - EPS) { "card body narrower than 240 dp: ${describe()}" }
            // 16 dp, or 0.55 of the corner radius where that is more.
            expect(abs(body.left - pill.left - IslandSizing.cardPadDp(display) * d) <= EPS) { "card side padding is off: ${describe()}" }
            // Height hugs content: exactly the padding the content asked for, and not a pixel more.
            expect(abs(pill.bottom - body.bottom - request.bottomPadDp * d) <= EPS) { "card bottom padding is off: ${describe()}" }
            expect(layout.bubbles.isEmpty()) { "card has bubbles: ${describe()}" }

            val maxWidth = if (request.mode == IslandPresentation.ALERT) IslandSizing.ALERT_MAX_WIDTH_DP else IslandSizing.CARD_MAX_WIDTH_DP
            val sensor = layout.camera(display)
            val under = sensor != null && pill.inset(EPS, 0f).overlapsHorizontally(sensor)
            if (!under) {
                expect(pill.width <= maxWidth * d + EPS) { "card wider than its limit: ${describe()}" }
            } else if (!shifted) {
                expect(body.top >= sensor!!.bottom + IslandSizing.BODY_DROP_DP * d - EPS) { "card body starts less than 2 dp under the sensor: ${describe()}" }
            }

            expect(layout.bottomRadiusPx > 0f && layout.bottomRadiusPx <= pill.height / 2f + EPS) {
                "bottom radius ${layout.bottomRadiusPx} is more than half the height: ${describe()}"
            }
            expect(layout.topRadiusPx <= pill.height / 2f + EPS) { "top radius too large: ${describe()}" }
            expect(layout.bottomRadiusPx <= IslandSizing.cardRadiusDp(display) * d + EPS) { "card radius above the design value: ${describe()}" }
        }
    }

    @Test
    fun theCameraRowIsTheHeaderOfEveryCard() {
        val cardRequests = GeometryFixtures.requests.filter { it.isCard() }
        forEachLayout(portrait + landscape, GeometryFixtures.unshiftedTunings, cardRequests) { display, tuning, _, layout, describe ->
            val d = display.density
            val pill = layout.pill
            val body = layout.body
            val leading = layout.leading
            val trailing = layout.trailing
            val home = IslandGeometry.layout(display, tuning.copy(showIdlePill = true), LayoutRequest(IslandPresentation.IDLE)).pill

            expect(!leading.isEmpty && !trailing.isEmpty) { "card has no header: ${describe()}" }
            expect(pill.containsRect(leading) && pill.containsRect(trailing)) { "header outside the card: ${describe()}" }
            expect(leading.right <= trailing.left + EPS) { "header label is not before the value: ${describe()}" }
            expect(leading.bottom <= body.top + EPS && trailing.bottom <= body.top + EPS) { "header runs into the body: ${describe()}" }
            expect(abs(leading.top - trailing.top) <= EPS && abs(leading.bottom - trailing.bottom) <= EPS) { "header halves are not level: ${describe()}" }
            // Room for the app icon and a few letters, and for a clock or a percentage.
            expect(leading.width >= 36f * d - EPS) { "header label narrower than 36 dp: ${describe()}" }
            expect(trailing.width >= 36f * d - EPS) { "header value narrower than 36 dp: ${describe()}" }
            expect(leading.height >= 16f * d - EPS) { "header shorter than its icon: ${describe()}" }

            val sensor = layout.camera(display)
            if (sensor != null) {
                expect(!leading.overlaps(sensor)) { "header label over the sensor: ${describe()}" }
                expect(!trailing.overlaps(sensor)) { "header value over the sensor: ${describe()}" }
            }

            // No empty band: the header sits in the camera row itself unless the camera fills that
            // row, and the body starts right under whichever of the row and the sensor ends lower.
            val under = sensor != null && pill.inset(EPS, 0f).overlapsHorizontally(sensor)
            val hangs = leading.top >= home.bottom - EPS
            if (!under) expect(!hangs) { "header left the camera row for no reason: ${describe()}" }
            // The rule changed for a card with no camera in its row: nothing sets the header's line
            // there, so it sits as far under the top as the last row sits over the bottom, and no
            // longer 9 dp from the top against 16 dp sides.
            val headerLine = IslandSizing.HEADER_LINE_SP * layout.fontScale * d
            val open = pill.top + IslandSizing.CARD_TOP_PAD_DP * d + headerLine + IslandSizing.HEADER_TO_BODY_DP * d
            val rowEnd = if (under) max(home.bottom + d, sensor!!.bottom + IslandSizing.BODY_DROP_DP * d) else open
            val allowed = if (hangs) max(home.bottom, sensor!!.bottom + 4f * d) + (IslandSizing.HANGING_HEADER_DP + 2f) * d else rowEnd
            expect(body.top <= allowed + EPS) { "empty band above the card body (allowed $allowed): ${describe()}" }
            if (!hangs && under) {
                expect(leading.top >= home.top - EPS && leading.bottom <= home.bottom + EPS) { "header is not in the camera row: ${describe()}" }
            } else if (!hangs) {
                val line = (leading.top + leading.bottom) / 2f
                expect(abs(line - (pill.top + IslandSizing.CARD_TOP_PAD_DP * d + headerLine / 2f)) <= EPS) {
                    "header is not 14 dp under the top of a card with no camera: ${describe()}"
                }
                expect(abs(body.top - open) <= EPS) { "body does not follow the header: ${describe()}" }
            }
        }
    }

    @Test
    fun alertsAreNeverWiderThanExpandedCards() {
        for (display in portrait) {
            val alert = IslandGeometry.layout(display, GeometryTuning(), LayoutRequest(IslandPresentation.ALERT, bodyHeightDp = 38f))
            val card = IslandGeometry.layout(display, GeometryTuning(), LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f))
            assertTrue(display.name, alert.pill.width <= card.pill.width + EPS)
            assertEquals("cards and alerts hang from the same row: ${display.name}", card.pill.top, alert.pill.top, EPS)
        }
    }

    @Test
    fun attachedBodiesGrowFromTheEdgeAndFloatingOnesAreCapsules() {
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings) { _, tuning, _, layout, describe ->
            val pill = layout.pill
            val shifted = tuning.offsetXDp != 0 || tuning.offsetYDp != 0
            // A sensor at the edge joins the body to it, until "Move down" takes the body off the edge.
            val atEdge = layout.cutout.sensor?.let { it.top <= 1.5f * layout.density } ?: false
            expect(layout.cutout.attachedToTop == (atEdge && tuning.offsetYDp <= 0)) {
                "attachedToTop disagrees with the sensor and the vertical offset: ${describe()}"
            }
            expect(layout.bottomRadiusPx > 0f && layout.bottomRadiusPx <= pill.height / 2f + EPS) {
                "bottom radius out of range: ${describe()}"
            }
            if (layout.cutout.attachedToTop) {
                expect(layout.topRadiusPx == 0f) { "attached body has rounded top corners: ${describe()}" }
                expect(pill.top == 0f) { "attached body does not start at the edge: ${describe()}" }
            } else {
                expect(layout.topRadiusPx == layout.bottomRadiusPx) { "floating body has unequal radii: ${describe()}" }
                if (!layout.isCard()) {
                    // A full capsule, except when the content row hangs under a sensor.
                    val hangs = layout.sensor != null && layout.mode != IslandPresentation.IDLE && layout.leading.top >= layout.sensor!!.bottom - EPS
                    // A corner camera hard against the screen edge may square the end off a little.
                    val corner = layout.cutout.side != CutoutSide.CENTER
                    if (!hangs && !shifted && !corner) {
                        expect(abs(layout.bottomRadiusPx - pill.height / 2f) <= EPS) { "floating body is not a capsule: ${describe()}" }
                    }
                }
            }
        }
    }

    /** Distance by which a circle pokes out of a rounded rectangle's outline; zero or less is inside. */
    private fun overhang(body: RectPx, topRadius: Float, bottomRadius: Float, cx: Float, cy: Float, r: Float): Float {
        var worst = maxOf(body.left - (cx - r), (cx + r) - body.right, body.top - (cy - r), (cy + r) - body.bottom)
        fun corner(ax: Float, ay: Float, radius: Float, inZone: Boolean) {
            if (inZone) worst = max(worst, hypot(cx - ax, cy - ay) + r - radius)
        }
        corner(body.left + topRadius, body.top + topRadius, topRadius, cx < body.left + topRadius && cy < body.top + topRadius)
        corner(body.right - topRadius, body.top + topRadius, topRadius, cx > body.right - topRadius && cy < body.top + topRadius)
        corner(
            body.left + bottomRadius, body.bottom - bottomRadius, bottomRadius,
            cx < body.left + bottomRadius && cy > body.bottom - bottomRadius,
        )
        corner(
            body.right - bottomRadius, body.bottom - bottomRadius, bottomRadius,
            cx > body.right - bottomRadius && cy > body.bottom - bottomRadius,
        )
        return worst
    }

    @Test
    fun roundedCornersNeverCutIntoARoundCamera() {
        // The rectangle test is not enough: a hole tucked into a card's corner could still bulge
        // out past the rounding. Treat the sensor as the round or capsule shape it really is.
        forEachLayout(portrait, GeometryFixtures.unshiftedTunings) { display, _, _, layout, describe ->
            val sensor = layout.camera(display) ?: return@forEachLayout
            if (!layout.pill.containsRect(sensor)) return@forEachLayout
            val r = min(sensor.width, sensor.height) / 2f
            val ends = if (sensor.width >= sensor.height) {
                listOf(sensor.left + r to sensor.centerY, sensor.right - r to sensor.centerY)
            } else {
                listOf(sensor.centerX to sensor.top + r, sensor.centerX to sensor.bottom - r)
            }
            for ((cx, cy) in ends) {
                val out = overhang(layout.pill, layout.topRadiusPx, layout.bottomRadiusPx, cx, cy, r)
                expect(out <= 1f) { "camera bulges ${out}px past the rounded corner: ${describe()}" }
            }
        }
    }

    @Test
    fun everyPresetGetsATrueCapsuleWhenFloating() {
        val requests = GeometryFixtures.requests.filter { !it.isCard() }
        forEachLayout(GeometryFixtures.portraitPresets, GeometryFixtures.unshiftedTunings, requests) { _, _, _, layout, describe ->
            val hangs = layout.sensor != null && layout.leading.top >= layout.sensor!!.bottom - EPS
            if (hangs) {
                // A row hung under a wide sensor keeps flatter corners, so they stay clear of its content.
                expect(layout.bottomRadiusPx <= layout.pill.height / 2f + EPS) { "hanging row too round: ${describe()}" }
            } else if (!layout.cutout.attachedToTop) {
                expect(abs(layout.bottomRadiusPx - layout.pill.height / 2f) <= EPS) { "not a capsule: ${describe()}" }
            } else {
                expect(layout.bottomRadiusPx <= IslandSizing.ATTACHED_RADIUS_DP * layout.density + EPS) { "notch body too round: ${describe()}" }
            }
        }
    }

    @Test
    fun cardCornersRunParallelToTheDisplayCorners() {
        val request = LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f)
        var concentric = 0
        for (display in GeometryFixtures.portraitPresets) {
            val layout = IslandGeometry.layout(display, GeometryTuning(), request)
            val d = display.density
            val corner = display.cornerRadiusPx
            val expected = if (corner == null) {
                IslandSizing.CARD_RADIUS_DP
            } else {
                // Concentric: the card sits 10 dp inside the display's own corner.
                concentric++
                (corner / d - IslandSizing.CARD_MARGIN_DP).coerceIn(IslandSizing.MIN_CARD_RADIUS_DP, IslandSizing.MAX_CARD_RADIUS_DP)
            }
            assertEquals(display.name, expected, IslandSizing.cardRadiusDp(display), 0.001f)
            if (layout.cutout.side == CutoutSide.CENTER) {
                assertEquals(display.name, expected * d, layout.bottomRadiusPx, EPS)
            }
        }
        assertTrue("no preset reports its corners", concentric > 0)
        val base = DevicePresets.centerHole
        assertEquals(24f, IslandSizing.cardRadiusDp(base.copy(cornerRadiusPx = 0f)), 0f)
        assertEquals(26f, IslandSizing.cardRadiusDp(base.copy(cornerRadiusPx = 36f * base.density)), 0.001f)
        // Concentric would be 30 dp and 80 dp here. A card stops at 28 dp: beyond that it reads as a pill.
        assertEquals(28f, IslandSizing.cardRadiusDp(base.copy(cornerRadiusPx = 40f * base.density)), 0.001f)
        assertEquals(28f, IslandSizing.cardRadiusDp(base.copy(cornerRadiusPx = 90f * base.density)), 0f)
    }

    @Test
    fun landscapeIsHiddenByDefaultAndFloatsWhenAllowed() {
        forEachLayout(landscape, GeometryFixtures.allTunings) { display, tuning, request, layout, describe ->
            expect(display.isLandscape) { "fixture is not landscape: ${describe()}" }
            expect(layout.cutout.kind == CutoutKind.NONE && layout.sensor == null && !layout.cutout.attachedToTop) {
                "landscape must not wrap a cutout: ${describe()}"
            }
            if (tuning.hideInLandscape) {
                expect(!layout.visible) { "visible in landscape although hidden there: ${describe()}" }
            } else {
                val wanted = request.mode != IslandPresentation.IDLE || tuning.showIdlePill
                expect(layout.visible == wanted) { "wrong visibility in landscape: ${describe()}" }
                expect(layout.topRadiusPx == layout.bottomRadiusPx && layout.topRadiusPx > 0f) { "landscape body is not floating: ${describe()}" }
                expect(layout.pill.top >= display.density - EPS) { "landscape body touches the edge: ${describe()}" }
                if (tuning.offsetXDp == 0) {
                    expect(abs(layout.pill.centerX - display.widthPx / 2f) <= EPS) { "landscape body is not centred: ${describe()}" }
                }
            }
        }
    }

    @Test
    fun wideDisplaysStayVisibleWhenTurned() {
        org.junit.Assert.assertTrue(landscape.isNotEmpty() && wideTurned.isNotEmpty())
        forEachLayout(wideTurned, GeometryFixtures.allTunings) { display, tuning, request, layout, describe ->
            expect(display.heightPx / display.density >= 600f) { "fixture is not wide: ${describe()}" }
            val wanted = request.mode != IslandPresentation.IDLE || tuning.showIdlePill
            expect(layout.visible == wanted) { "wide display hidden when turned: ${describe()}" }
        }
    }

    @Test
    fun portraitIsVisibleExceptIdleWithoutThePill() {
        forEachLayout(portrait, GeometryFixtures.allTunings) { _, tuning, request, layout, describe ->
            val wanted = request.mode != IslandPresentation.IDLE || tuning.showIdlePill
            expect(layout.visible == wanted) { "wrong visibility: ${describe()}" }
        }
    }

    @Test
    fun theIdlePillRestsOnTheHomeRow() {
        val idle = listOf(LayoutRequest(IslandPresentation.IDLE))
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings, idle) { display, tuning, _, layout, describe ->
            expect(layout.leading.isEmpty && layout.trailing.isEmpty && layout.body.isEmpty && layout.bubbles.isEmpty()) {
                "idle pill has content regions: ${describe()}"
            }
            // Entrances grow out of this rectangle, so it must share the compact row.
            val compact = IslandGeometry.layout(display, tuning, LayoutRequest(IslandPresentation.COMPACT))
            expect(abs(layout.pill.top - compact.pill.top) <= EPS) { "idle and compact rows differ: ${describe()}" }
            expect(layout.pill.width >= layout.pill.height - EPS) { "idle pill taller than wide: ${describe()}" }
            if (layout.sensor == null) {
                expect(abs(layout.pill.centerX - display.widthPx / 2f) <= EPS || tuning.offsetXDp != 0) {
                    "idle pill without a sensor is not centred: ${describe()}"
                }
            }
        }
    }

    @Test
    fun centrePlacementIgnoresACornerCutoutAndFloatsInTheMiddle() {
        val tuning = GeometryTuning(placement = IslandPlacement.CENTER, showIdlePill = true)
        forEachLayout(portrait, listOf(tuning)) { display, _, _, layout, describe ->
            val auto = IslandGeometry.classify(display)
            if (auto.side == CutoutSide.CENTER) {
                expect(layout.cutout == auto) { "centre placement changed a centred cutout: ${describe()}" }
            } else {
                expect(layout.cutout.kind == CutoutKind.NONE && layout.sensor == null) { "corner cutout still wrapped: ${describe()}" }
                expect(abs(layout.pill.centerX - display.widthPx / 2f) <= EPS) { "not centred: ${describe()}" }
            }
        }
    }

    @Test
    fun centrePlacementKeepsCardContentOffACornerCamera() {
        val tunings = GeometryFixtures.unshiftedTunings.filter { it.placement == IslandPlacement.CENTER }
        val cards = GeometryFixtures.requests.filter { it.isCard() }
        var corners = 0
        forEachLayout(portrait, tunings, cards) { display, _, _, layout, describe ->
            val camera = IslandGeometry.classify(display).sensor
            if (layout.sensor != null || camera == null) return@forEachLayout
            corners++
            val pill = layout.pill
            // A camera wholly above the card is out of its way.
            if (camera.bottom <= pill.top + EPS || !pill.inset(EPS, 0f).overlapsHorizontally(camera)) return@forEachLayout
            expect(camera.left >= pill.left - EPS && camera.right <= pill.right + EPS) {
                "card leaves the ignored camera half covered: ${describe()}"
            }
            expect(layout.body.top >= camera.bottom - EPS) { "card body is over the ignored camera: ${describe()}" }
        }
        assertTrue("no display with a corner camera was checked", corners > 0)

        // The presets the Look screen offers: content starts below the lens, as it does under Auto.
        val centred = GeometryTuning(placement = IslandPlacement.CENTER)
        for (display in listOf(DevicePresets.leftHole, DevicePresets.rightHole, DevicePresets.rightPill)) {
            val camera = IslandGeometry.classify(display).sensor!!
            for (request in cards) {
                val layout = IslandGeometry.layout(display, centred, request)
                assertEquals(display.name, CutoutKind.NONE, layout.cutout.kind)
                assertTrue(display.name, camera.left >= layout.pill.left - EPS && camera.right <= layout.pill.right + EPS)
                assertTrue(display.name, layout.body.top >= camera.bottom + IslandSizing.BODY_DROP_DP * display.density - EPS)
            }
        }
    }

    @Test
    fun centrePlacementKeepsPillsAndWingsClearOfACornerCamera() {
        // A wide wing in the middle of the screen must not end half way across the lens it ignores.
        val centred = GeometryTuning(placement = IslandPlacement.CENTER)
        val rows = GeometryFixtures.requests.filter { it.isRow() }
        for (display in listOf(DevicePresets.leftHole, DevicePresets.rightHole, DevicePresets.rightPill)) {
            val camera = IslandGeometry.classify(display).sensor!!
            for (request in rows) {
                val layout = IslandGeometry.layout(display, centred, request)
                assertNull(display.name, layout.sensor)
                assertFalse("${display.name} $request -> ${layout.pill}", layout.pill.intersects(camera))
                assertEquals(display.name, display.widthPx / 2f, layout.pill.centerX, EPS)
                assertTrue(display.name, layout.leading.width >= IslandSizing.MIN_REGION_DP * display.density - EPS)
            }
        }
    }

    @Test
    fun heightScaleChangesTheRowOnEveryPreset() {
        val request = LayoutRequest(IslandPresentation.COMPACT, trailingDp = 46f)
        for (display in GeometryFixtures.portraitPresets) {
            val d = display.density
            val normal = IslandGeometry.layout(display, GeometryTuning(), request)
            val short = IslandGeometry.layout(display, GeometryTuning(heightScale = 0.8f), request)
            val tall = IslandGeometry.layout(display, GeometryTuning(heightScale = 1.4f), request)
            val taller = IslandGeometry.layout(display, GeometryTuning(heightScale = 1.2f), request)
            // Every step up is visible: the setting must not sit idle behind the sensor's height.
            assertTrue(display.name, short.pill.height <= normal.pill.height - 2f * d)
            assertTrue(display.name, taller.pill.height >= normal.pill.height + 4f * d)
            assertTrue(display.name, tall.pill.height >= taller.pill.height + 4f * d)
            for (layout in listOf(short, normal, taller, tall)) {
                val sensor = layout.sensor ?: continue
                assertTrue(display.name, layout.pill.containsRect(sensor))
                // The shortest row still leaves black past the sensor.
                val bottomEdge = layout.pill.bottom - sensor.bottom
                assertTrue(display.name, bottomEdge >= 1f * d - EPS)
            }
        }
    }

    @Test
    fun widthScaleNeverNarrowsBelowTheSensorAndHeightScaleNeverUncoversIt() {
        for (display in GeometryFixtures.portraitPresets) {
            val request = LayoutRequest(IslandPresentation.COMPACT, trailingDp = 46f)
            val narrow = IslandGeometry.layout(display, GeometryTuning(widthScale = 0.8f), request)
            val normal = IslandGeometry.layout(display, GeometryTuning(), request)
            val wide = IslandGeometry.layout(display, GeometryTuning(widthScale = 1.4f), request)
            assertTrue(display.name, narrow.pill.width <= normal.pill.width + EPS)
            assertTrue(display.name, normal.pill.width <= wide.pill.width + EPS)

            val short = IslandGeometry.layout(display, GeometryTuning(heightScale = 0.8f), request)
            val tall = IslandGeometry.layout(display, GeometryTuning(heightScale = 1.4f), request)
            assertTrue(display.name, short.pill.height <= normal.pill.height + EPS)
            assertTrue(display.name, normal.pill.height <= tall.pill.height + EPS)
        }
    }

    @Test
    fun fineAdjustmentMovesTheBodyByExactlyTheOffsetWhenThereIsRoom() {
        val display = DevicePresets.noCutout
        val request = LayoutRequest(IslandPresentation.COMPACT, trailingDp = 46f)
        val base = IslandGeometry.layout(display, GeometryTuning(), request)
        val moved = IslandGeometry.layout(display, GeometryTuning(offsetXDp = 30, offsetYDp = 12), request)
        assertEquals(base.pill.left + 30f * display.density, moved.pill.left, EPS)
        assertEquals(base.pill.top + 12f * display.density, moved.pill.top, EPS)
        assertEquals(base.leading.left + 30f * display.density, moved.leading.left, EPS)
        assertEquals(base.trailing.top + 12f * display.density, moved.trailing.top, EPS)

        // A body joined to the edge cannot move up: it stays joined.
        val teardrop = DevicePresets.teardrop
        val joined = IslandGeometry.layout(teardrop, GeometryTuning(), request)
        val up = IslandGeometry.layout(teardrop, GeometryTuning(offsetYDp = -40), request)
        assertTrue(joined.cutout.attachedToTop)
        assertEquals(0f, up.pill.top, 0f)
        assertEquals(joined.pill, up.pill)

        // Cards follow the offset vertically only.
        val card = IslandGeometry.layout(display, GeometryTuning(offsetXDp = 30, offsetYDp = 12), LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f))
        assertEquals(display.widthPx / 2f, card.pill.centerX, EPS)
        assertEquals(base.pill.top + 12f * display.density, card.pill.top, EPS)
    }

    @Test
    fun movingDownTakesABodyOffTheEdgeItWasReportedAsJoinedTo() {
        // A punch hole whose reported box reaches the edge reads exactly like a notch, so the
        // way out has to work for both: any move down lets go of the edge.
        val misreported = DevicePresets.centerHole.copy(
            cutouts = listOf(RectPx(503f, 0f, 577f, 74f)),
            cutoutPathBounds = null,
            name = "Punch hole reported from the edge",
        )
        for (display in listOf(misreported, DevicePresets.teardrop, DevicePresets.wideNotch)) {
            val d = display.density
            for (request in listOf(
                LayoutRequest(IslandPresentation.IDLE),
                LayoutRequest(IslandPresentation.COMPACT, trailingDp = 46f),
                LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f),
            )) {
                val name = "${display.name} ${request.mode}"
                val joined = IslandGeometry.layout(display, GeometryTuning(showIdlePill = true), request)
                assertTrue(name, joined.cutout.attachedToTop)
                assertEquals(name, 0f, joined.pill.top, 0f)

                val one = IslandGeometry.layout(display, GeometryTuning(offsetYDp = 1, showIdlePill = true), request)
                assertFalse("$name: the layout says the body floats", one.cutout.attachedToTop)
                assertTrue("$name: off the edge", one.pill.top >= d - EPS)
                assertTrue("$name: with round top corners", one.topRadiusPx > 0f && one.topRadiusPx == one.bottomRadiusPx)

                val ten = IslandGeometry.layout(display, GeometryTuning(offsetYDp = 10, showIdlePill = true), request)
                assertEquals("$name: the body follows the setting", one.pill.top + 9f * d, ten.pill.top, EPS)

                // The furthest it goes is the height of the status bar below where it floats unmoved.
                val unmovedTop = one.pill.top - 1f * d
                val far = IslandGeometry.layout(display, GeometryTuning(offsetYDp = 200, showIdlePill = true), request)
                assertEquals(name, unmovedTop + display.statusBarHeightPx, far.pill.top, EPS)
                assertTrue("$name: still on the screen", far.pill.bottom <= display.heightPx)
            }
        }
    }

    @Test
    fun boundsCoverTheBodyAndEveryBubble() {
        forEachLayout(GeometryFixtures.portraitPresets, GeometryFixtures.allTunings) { _, _, _, layout, describe ->
            expect(layout.bounds.containsRect(layout.pill, 0f)) { "bounds miss the body: ${describe()}" }
            for (bubble in layout.bubbles) expect(layout.bounds.containsRect(bubble, 0f)) { "bounds miss a bubble: ${describe()}" }
        }
    }

    @Test
    fun layoutIsDeterministic() {
        for (display in GeometryFixtures.portraitPresets) {
            for (request in GeometryFixtures.requests) {
                assertEquals(
                    IslandGeometry.layout(display, GeometryTuning(), request),
                    IslandGeometry.layout(display, GeometryTuning(), request),
                )
            }
        }
    }
}
