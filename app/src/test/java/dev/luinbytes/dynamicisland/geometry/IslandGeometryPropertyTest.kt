package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.geometry.GeometryFixtures.EPS
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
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

    private fun IslandLayout.isCard() = mode == IslandPresentation.EXPANDED || mode == IslandPresentation.ALERT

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
            GeometryFixtures.requests.filter { it.mode == IslandPresentation.EXPANDED || it.mode == IslandPresentation.ALERT },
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
        val compactRequests = GeometryFixtures.requests.filter {
            it.mode == IslandPresentation.COMPACT || it.mode == IslandPresentation.MULTIPLE
        }
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings, compactRequests) { display, tuning, _, layout, describe ->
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
            expect(trailing.width >= usable - EPS) { "trailing narrower than ${usable}px: ${describe()}" }
            // An icon needs height as well as width.
            val usableHeight = 16f * display.density
            expect(leading.height >= usableHeight - EPS) { "leading too short: ${describe()}" }
            expect(trailing.height >= usableHeight - EPS) { "trailing too short: ${describe()}" }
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
            val wantTrailing = max(request.trailingDp, IslandSizing.MIN_REGION_DP) * display.density * tuning.widthScale
            expect(abs(layout.leading.width - wantLeading) <= EPS) { "leading squeezed: ${describe()}" }
            expect(abs(layout.trailing.width - wantTrailing) <= EPS) { "trailing squeezed: ${describe()}" }
        }
    }

    @Test
    fun aCentredSensorSitsInTheMiddleOfItsBody() {
        // Equal ears, unless they were tightened to make room for other activities.
        val requests = GeometryFixtures.requests.filter { it.mode == IslandPresentation.COMPACT }
        forEachLayout(portrait, listOf(GeometryTuning()), requests) { _, _, _, layout, describe ->
            val sensor = layout.sensor ?: return@forEachLayout
            if (layout.cutout.side != CutoutSide.CENTER) return@forEachLayout
            val beside = layout.leading.top < sensor.bottom - EPS
            if (beside) {
                expect(abs(layout.pill.centerX - sensor.centerX) <= EPS) { "lopsided body: ${describe()}" }
            }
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
        val compactRequests = GeometryFixtures.requests.filter {
            it.mode == IslandPresentation.COMPACT || it.mode == IslandPresentation.MULTIPLE
        }
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings, compactRequests) { display, tuning, request, layout, describe ->
            val d = display.density
            val margin = IslandSizing.SCREEN_MARGIN_DP * d
            val gap = IslandSizing.BUBBLE_GAP_DP * d
            val wanted = min(request.bubbleCount, 2)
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

    @Test
    fun everyRequestedBubbleFitsBesideACentredHole() {
        // Phones with a centre punch hole are the common case and must never drop an activity.
        val holes = GeometryFixtures.portraitPresets.filter {
            IslandGeometry.classify(it).kind == CutoutKind.CENTER_HOLE
        }
        assertEquals(4, holes.size)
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
    fun cardsAreCentredWithTheBodyBelowTheSensor() {
        val cardRequests = GeometryFixtures.requests.filter {
            it.mode == IslandPresentation.EXPANDED || it.mode == IslandPresentation.ALERT
        }
        forEachLayout(portrait + landscape, GeometryFixtures.allTunings, cardRequests) { display, tuning, request, layout, describe ->
            val d = display.density
            val pill = layout.pill
            val body = layout.body
            val shifted = tuning.offsetXDp != 0 || tuning.offsetYDp != 0

            expect(abs(pill.centerX - display.widthPx / 2f) <= EPS) { "card is not centred: ${describe()}" }
            expect(!body.isEmpty && pill.containsRect(body)) { "card body outside the card: ${describe()}" }
            expect(abs(body.centerX - pill.centerX) <= EPS) { "card body is not centred: ${describe()}" }
            expect(abs(body.height - request.bodyHeightDp * d) <= EPS) { "card body has the wrong height: ${describe()}" }
            expect(body.width >= 240f * d - EPS) { "card body narrower than 240 dp: ${describe()}" }
            expect(body.left - pill.left >= IslandSizing.CARD_PAD_DP * d - EPS) { "card body has no side padding: ${describe()}" }
            expect(pill.bottom - body.bottom >= IslandSizing.CARD_PAD_DP * d - EPS) { "card body has no bottom padding: ${describe()}" }
            expect(body.top - pill.top >= IslandSizing.CARD_PAD_DP * d - EPS) { "card body has no top padding: ${describe()}" }
            expect(layout.leading.isEmpty && layout.trailing.isEmpty) { "card has compact regions: ${describe()}" }
            expect(layout.bubbles.isEmpty()) { "card has bubbles: ${describe()}" }

            val maxWidth = if (request.mode == IslandPresentation.ALERT) IslandSizing.ALERT_MAX_WIDTH_DP else IslandSizing.CARD_MAX_WIDTH_DP
            val sensor = layout.camera(display)
            if (sensor == null || !pill.inset(EPS, 0f).overlapsHorizontally(sensor)) {
                expect(pill.width <= maxWidth * d + EPS) { "card wider than its limit: ${describe()}" }
            } else if (!shifted) {
                expect(body.top >= sensor.bottom - EPS) { "card body starts over the sensor: ${describe()}" }
            }

            expect(layout.bottomRadiusPx > 0f && layout.bottomRadiusPx <= pill.height / 2f + EPS) {
                "bottom radius ${layout.bottomRadiusPx} is more than half the height: ${describe()}"
            }
            expect(layout.topRadiusPx <= pill.height / 2f + EPS) { "top radius too large: ${describe()}" }
            expect(layout.bottomRadiusPx <= IslandSizing.CARD_RADIUS_DP * d + EPS) { "card radius above the design value: ${describe()}" }
        }
    }

    @Test
    fun alertsAreNeverWiderThanExpandedCards() {
        for (display in portrait) {
            val alert = IslandGeometry.layout(display, GeometryTuning(), LayoutRequest(IslandPresentation.ALERT, bodyHeightDp = 48f))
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
            expect(layout.cutout.attachedToTop == (layout.cutout.sensor?.let { it.top <= 1.5f * layout.density } ?: false)) {
                "attachedToTop disagrees with the sensor: ${describe()}"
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
                    val hangs = layout.sensor != null && layout.isCompact() && layout.leading.top >= layout.sensor!!.bottom - EPS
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
        val requests = GeometryFixtures.requests.filter { it.mode != IslandPresentation.EXPANDED && it.mode != IslandPresentation.ALERT }
        forEachLayout(GeometryFixtures.portraitPresets, GeometryFixtures.unshiftedTunings, requests) { _, _, _, layout, describe ->
            if (!layout.cutout.attachedToTop) {
                expect(abs(layout.bottomRadiusPx - layout.pill.height / 2f) <= EPS) { "not a capsule: ${describe()}" }
            } else {
                expect(layout.bottomRadiusPx <= IslandSizing.ATTACHED_RADIUS_DP * layout.density + EPS) { "notch body too round: ${describe()}" }
            }
        }
    }

    @Test
    fun cardsKeepTheDesignRadiusOnCentredCutouts() {
        val request = LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f)
        for (display in GeometryFixtures.portraitPresets) {
            val layout = IslandGeometry.layout(display, GeometryTuning(), request)
            if (layout.cutout.side == CutoutSide.CENTER) {
                assertEquals(display.name, IslandSizing.CARD_RADIUS_DP * display.density, layout.bottomRadiusPx, EPS)
            }
        }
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
        val cards = GeometryFixtures.requests.filter { it.mode == IslandPresentation.EXPANDED || it.mode == IslandPresentation.ALERT }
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
                assertTrue(display.name, layout.body.top >= camera.bottom + 8f * display.density - EPS)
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

        // A notch body stays joined to the edge whatever the vertical offset says.
        val notch = IslandGeometry.layout(DevicePresets.teardrop, GeometryTuning(offsetYDp = 40), request)
        assertEquals(0f, notch.pill.top, 0f)

        // Cards follow the offset vertically only.
        val card = IslandGeometry.layout(display, GeometryTuning(offsetXDp = 30, offsetYDp = 12), LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f))
        assertEquals(display.widthPx / 2f, card.pill.centerX, EPS)
        assertEquals(base.pill.top + 12f * display.density, card.pill.top, EPS)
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
