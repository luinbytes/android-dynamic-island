package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.GeometryFixtures.EPS
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The shape of a card and where its text sits: corner radius, the one left and right edge every
 * row shares, the rhythm from the header down, and a pop up that is only as wide as it needs.
 */
class CardShapeTest {
    private val displays = GeometryFixtures.portraitPresets + GeometryFixtures.randomDisplays(count = 300)
    private val pixel = DevicePresets.pixel9ProXl

    /** What the "Test pop up" button on the home screen posts. */
    private val testPopUp = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.BELL),
        accent = IslandPalette.INFO,
        title = "Test pop up",
        subtitle = "This is how new alerts appear",
    )

    private val shortMessage = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = "Sam",
        subtitle = "On my way",
        appLabel = "Messages",
    )

    private val longMessage = shortMessage.copy(
        title = "Priya Raman",
        subtitle = "Running ten minutes late, save me a seat near the window if you can and order me a flat white",
    )

    private val cardRequests = GeometryFixtures.requests.filter {
        (it.mode == IslandPresentation.EXPANDED || it.mode == IslandPresentation.ALERT) && !it.isWing
    }

    /** Pop ups that ask to be narrow, from a few letters to more than any card holds. */
    private val hugRequests = buildList {
        for (hug in listOf(1f, 40f, 120f, 190f, 260f, 900f)) {
            for ((leading, trailing) in listOf(0f to 0f, 20f to 0f, 84f to 0f, 70f to 44f, 150f to 96f, 20f to 96f, 500f to 20f)) {
                add(LayoutRequest(IslandPresentation.ALERT, leadingDp = leading, trailingDp = trailing, bodyHeightDp = 18f, hugWidthDp = hug))
            }
        }
        add(LayoutRequest(IslandPresentation.ALERT, leadingDp = 84f, trailingDp = 0f, bodyHeightDp = 94f, bottomPadDp = 8f, hugWidthDp = 160f))
    }

    private class Report {
        val failures = ArrayList<String>()
        var checked = 0

        fun expect(condition: Boolean, message: () -> String) {
            checked++
            if (!condition) failures += message()
        }

        fun assertClean() {
            assertTrue("no case was checked", checked > 0)
            if (failures.isNotEmpty()) fail("${failures.size} of $checked checks failed. First ones:\n" + failures.take(12).joinToString("\n"))
        }
    }

    private fun forEachLayout(
        requests: List<LayoutRequest>,
        tunings: List<GeometryTuning> = GeometryFixtures.unshiftedTunings,
        block: Report.(DisplaySpec, GeometryTuning, LayoutRequest, IslandLayout, () -> String) -> Unit,
    ) {
        val report = Report()
        for (display in displays) {
            for (tuning in tunings) {
                for (request in requests) {
                    val layout = IslandGeometry.layout(display, tuning, request)
                    report.block(display, tuning, request, layout) {
                        GeometryFixtures.describe(display, tuning, request) + "\n   -> pill=${layout.pill} sensor=${layout.sensor} " +
                            "leading=${layout.leading} trailing=${layout.trailing} body=${layout.body} radius=${layout.bottomRadiusPx}"
                    }
                }
            }
        }
        report.assertClean()
    }

    /** The camera a card has to keep its content off: the wrapped sensor, or the one centre placement ignores. */
    private fun camera(display: DisplaySpec, layout: IslandLayout): RectPx? =
        layout.sensor ?: IslandGeometry.classify(display).sensor?.takeIf {
            it.bottom > layout.pill.top && it.right > layout.pill.left && it.left < layout.pill.right
        }

    @Test
    fun aCardIsNeverRounderThan28DpOrAboutAThirdOfItsHeight() {
        forEachLayout(cardRequests + hugRequests, GeometryFixtures.allTunings) { display, _, _, layout, describe ->
            val d = display.density
            val limit = min(IslandSizing.MAX_CARD_RADIUS_DP * d, IslandSizing.CARD_RADIUS_HEIGHT_SHARE * layout.pill.height)
            expect(layout.bottomRadiusPx <= limit + EPS) { "card rounder than ${limit}px: ${describe()}" }
            expect(layout.topRadiusPx <= limit + EPS) { "card top rounder than ${limit}px: ${describe()}" }
            expect(layout.bottomRadiusPx > 0f) { "card has square corners: ${describe()}" }
        }
        assertEquals(28f, IslandSizing.MAX_CARD_RADIUS_DP, 0f)
        // The rule changed: two fifths of the height still read as a stadium on a two row pop up.
        assertEquals(0.32f, IslandSizing.CARD_RADIUS_HEIGHT_SHARE, 0f)
    }

    @Test
    fun aShortPopUpOnThePixelIsNotAStadium() {
        // Concentric with the display the radius would be 47 dp: more than half this pop up's height.
        val request = IslandSizing.request(IslandPresentation.ALERT, testPopUp, 0)
        val layout = IslandGeometry.layout(pixel, GeometryTuning(), request)
        val d = pixel.density
        assertEquals(28f, IslandSizing.cardRadiusDp(pixel), 0f)
        assertTrue("the pop up is shorter than 70 dp", layout.pill.height < 70f * d)
        assertEquals(0.32f * layout.pill.height, layout.bottomRadiusPx, EPS)
        assertEquals(layout.bottomRadiusPx, layout.topRadiusPx, 0f)
        assertTrue("the ends are half circles", layout.bottomRadiusPx < layout.pill.height / 2f - 10f * d)
        // A small card: 22 to 24 dp corners, and more than a third of each end is a straight line.
        assertTrue("radius ${layout.bottomRadiusPx / d} dp", layout.bottomRadiusPx in 22f * d..24f * d)
        assertTrue("straight end", layout.pill.height - 2f * layout.bottomRadiusPx >= 0.34f * layout.pill.height)

        // A taller card gets the full 28 dp and no more.
        val card = IslandGeometry.layout(pixel, GeometryTuning(), LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f))
        assertEquals(28f * d, card.bottomRadiusPx, EPS)
    }

    @Test
    fun pillsAndWingsStayStadiums() {
        val row = listOf(
            LayoutRequest(IslandPresentation.COMPACT, trailingDp = 46f),
            LayoutRequest(IslandPresentation.ALERT, leadingDp = 74f, trailingDp = 28f),
            LayoutRequest(IslandPresentation.EXPANDED, leadingDp = 74f, trailingDp = 28f),
        )
        for (display in listOf(pixel, DevicePresets.centerHole, DevicePresets.centerPill, DevicePresets.compactPhone)) {
            for (request in row) {
                val layout = IslandGeometry.layout(display, GeometryTuning(), request)
                assertEquals("${display.name} $request", layout.pill.height / 2f, layout.bottomRadiusPx, EPS)
                assertEquals("${display.name} $request", layout.pill.height / 2f, layout.topRadiusPx, EPS)
            }
        }
    }

    @Test
    fun sidePaddingIsSixteenDpOrMoreThanHalfTheRadius() {
        assertEquals(16f, IslandSizing.CARD_PAD_DP, 0f)
        assertEquals(0.55f, IslandSizing.CARD_PAD_RADIUS_SHARE, 0f)
        for (display in displays) {
            val pad = IslandSizing.cardPadDp(display)
            assertEquals(display.name, max(16f, 0.55f * IslandSizing.cardRadiusDp(display)), pad, 0.001f)
        }
        // 28 dp corners ask for 15.4 dp, so 16 dp it is on every display there is today.
        assertEquals(16f, IslandSizing.cardPadDp(pixel), 0f)
    }

    @Test
    fun everyRowOfACardSharesOneLeftEdgeAndOneRightEdge() {
        forEachLayout(cardRequests + hugRequests) { display, _, _, layout, describe ->
            val pad = IslandSizing.cardPadDp(display) * display.density
            val body = layout.body
            expect(abs(body.left - layout.pill.left - pad) <= EPS) { "body does not start at the padding: ${describe()}" }
            expect(abs(layout.pill.right - body.right - pad) <= EPS) { "body does not end at the padding: ${describe()}" }
            // A pop up whose name leads the body has nothing in the camera row to line up.
            if (layout.leading.isEmpty && layout.trailing.isEmpty) return@forEachLayout
            val camera = camera(display, layout)
            // The header starts where the body starts, unless the camera itself sits there.
            val cameraAtStart = camera != null && layout.leading.left >= camera.right - EPS
            expect(abs(layout.leading.left - body.left) <= EPS || cameraAtStart) { "header does not share the left edge: ${describe()}" }
            val cameraAtEnd = camera != null && layout.trailing.right <= camera.left + EPS
            expect(abs(layout.trailing.right - body.right) <= EPS || cameraAtEnd) { "header does not share the right edge: ${describe()}" }
        }
    }

    @Test
    fun theHeaderLineSitsOnTheCamerasCentreLineAndTheBodyFollowsFourDpUnderIt() {
        var floating = 0
        forEachLayout(cardRequests + hugRequests, listOf(GeometryTuning(), GeometryTuning(balancedSides = false))) { display, _, _, layout, describe ->
            val d = display.density
            val sensor = layout.sensor ?: return@forEachLayout
            val beside = layout.leading.top < sensor.bottom && layout.leading.bottom > sensor.top
            val inside = sensor.left >= layout.pill.left - EPS && sensor.right <= layout.pill.right + EPS
            if (!beside || !inside) return@forEachLayout
            val line = (layout.leading.top + layout.leading.bottom) / 2f
            expect(abs((layout.trailing.top + layout.trailing.bottom) / 2f - line) <= EPS) { "header halves are not level: ${describe()}" }
            // Where the pill itself sits evenly around the camera, which is everywhere but hard against the top edge.
            val row = IslandGeometry.layout(display, GeometryTuning(), LayoutRequest(IslandPresentation.COMPACT)).pill
            if (!layout.cutout.attachedToTop && abs(row.centerY - sensor.centerY) <= EPS) {
                floating++
                expect(abs(line - sensor.centerY) <= EPS) { "header is not on the camera's centre line: ${describe()}" }
            }
            // One line of header text, 4 dp, then the first line. Lower only where the camera reaches lower.
            val under = line + (IslandSizing.HEADER_LINE_SP / 2f + IslandSizing.HEADER_TO_BODY_DP) * d
            val expected = max(under, sensor.bottom + IslandSizing.BODY_DROP_DP * d)
            expect(abs(layout.body.top - expected) <= EPS) { "body starts at ${layout.body.top}, not $expected: ${describe()}" }
        }
        assertTrue("no floating camera was checked", floating > 0)
        assertEquals(4f, IslandSizing.HEADER_TO_BODY_DP, 0f)
    }

    @Test
    fun bottomPaddingIsTheSidePaddingLessTwoDpAndTheCardIsExactlyThatTall() {
        assertEquals(IslandSizing.CARD_PAD_DP - 2f, IslandSizing.CARD_BOTTOM_PAD_DP, 0f)
        val plan = IslandCards.plan(testPopUp, IslandPresentation.ALERT, 300f)
        assertEquals("one line of text and nothing else", listOf(CardRow(CardRowKind.TEXT, IslandSizing.TEXT_LINE_SP, 0f)), plan.rows)
        assertEquals(14f, plan.bottomPadDp, 0f)

        val layout = IslandGeometry.layout(pixel, GeometryTuning(), IslandSizing.request(IslandPresentation.ALERT, testPopUp, 0))
        val d = pixel.density
        assertEquals(IslandSizing.TEXT_LINE_SP * d, layout.body.height, EPS)
        assertEquals(14f * d, layout.pill.bottom - layout.body.bottom, EPS)
        // The side padding is what the bottom padding is measured against.
        assertEquals(16f * d, layout.body.left - layout.pill.left, EPS)

        // Buttons bring their own touch slack, so the black the eye sees under them is the same 14 dp.
        val buttons = IslandCards.plan(
            shortMessage.copy(actions = listOf(IslandAction("reply", "Reply"), IslandAction("read", "Mark as read"))),
            IslandPresentation.EXPANDED,
            300f,
        )
        val slack = (IslandCards.TOUCH_ROW_DP - IslandCards.PILL_BUTTON_DP) / 2f
        assertEquals(14f, buttons.bottomPadDp + slack, 0f)
    }

    @Test
    fun aPopUpIsOnlyAsWideAsItsLongestLineNeeds() {
        val tuning = GeometryTuning()
        val request = IslandSizing.request(IslandPresentation.ALERT, testPopUp, 0, bodyWidthDp = IslandGeometry.cardBodyWidthDp(pixel, tuning, IslandPresentation.ALERT))
        assertTrue("the pop up asks for its own width", request.hugWidthDp > 0f)
        val popUp = IslandGeometry.layout(pixel, tuning, request)
        val card = IslandGeometry.layout(pixel, tuning, request.copy(hugWidthDp = 0f))
        val d = pixel.density
        val sensor = popUp.sensor!!
        assertTrue("narrower than the card: ${popUp.pill.width} against ${card.pill.width}", popUp.pill.width < card.pill.width - 80f * d)
        assertEquals("the same top, the same height", card.pill.top, popUp.pill.top, 0f)
        assertEquals(card.pill.height, popUp.pill.height, EPS)
        // Its one line of text fits, with the padding either side.
        val line = IslandSizing.textWidthDp(testPopUp.subtitle!!, IslandSizing.TEXT_SP) * d
        assertTrue(popUp.body.width >= line / 1.04f)
        // The header keeps its icon and name before the camera.
        val name = (IslandSizing.HEADER_ICON_DP + IslandCards.HEADER_ICON_GAP_DP + IslandSizing.textWidthDp("Test pop up", IslandSizing.HEADER_SP, medium = true)) * d
        assertTrue(popUp.leading.width >= name)
        assertTrue(popUp.leading.right <= sensor.left && popUp.trailing.left >= sensor.right)

        // The far side of the camera carries how long ago it arrived, at the shared right edge.
        assertEquals(IslandCards.AGO_DP, request.trailingDp, 0f)
        assertEquals(popUp.body.right, popUp.trailing.right, EPS)
        assertTrue(popUp.trailing.width >= IslandCards.AGO_DP * d)

        // The rule changed again: with Balanced sides on, a pop up around a centred camera is
        // always centred on it, however much wider than its content that makes it. The 24 dp
        // limit that let it hug instead is gone. With the setting off it hugs as before.
        val hugging = IslandGeometry.layout(pixel, GeometryTuning(balancedSides = false), request)
        assertEquals("the line of text ends at the padding", request.hugWidthDp * d, hugging.body.width, EPS)
        assertTrue(hugging.pill.left <= sensor.left && hugging.pill.right >= sensor.right)
        val reach = max(sensor.centerX - hugging.pill.left, hugging.pill.right - sensor.centerX)
        assertTrue("hugging, this pop up is lopsided", abs(hugging.pill.centerX - sensor.centerX) > 12f * d)
        assertEquals("centred on the camera", sensor.centerX, popUp.pill.centerX, EPS)
        assertEquals("as wide on both sides as its wider side", 2f * reach, popUp.pill.width, EPS)
        assertEquals("the rows keep their left edge", hugging.body.left, popUp.body.left, EPS)
        assertEquals(hugging.leading, popUp.leading)
        // The far half is not dead: the value sits at its right edge, the padding in from the body's.
        assertEquals(popUp.pill.right - IslandSizing.cardPadDp(pixel) * d, popUp.trailing.right, EPS)
        assertEquals(sensor.left - popUp.leading.left, popUp.trailing.right - sensor.right, EPS)

        // It stays centred whatever the line needs: longer and shorter lines only change the width.
        for (extra in listOf(-60f, -25f, -1f, 0f, 1f, 20f, 60f)) {
            val other = request.copy(hugWidthDp = request.hugWidthDp + extra)
            val centred = IslandGeometry.layout(pixel, tuning, other)
            assertEquals("centred on the camera at $extra dp", sensor.centerX, centred.pill.centerX, EPS)
            assertTrue(centred.body.width >= other.hugWidthDp * d - EPS)
            val off = IslandGeometry.layout(pixel, GeometryTuning(balancedSides = false), other)
            assertTrue(off.pill.width <= centred.pill.width + EPS)
            assertTrue("the rows start no further right than when hugging", centred.body.left <= off.body.left + EPS)
        }
    }

    @Test
    fun withBalancedSidesEveryPopUpAndCardIsCentredOnACentredCamera() {
        // The owner's rule: with Balanced sides on, the body is the same width on both sides of a
        // centred camera, whatever it holds. Every preset, every card and pop up, to the pixel.
        val tunings = GeometryFixtures.unshiftedTunings.filter { it.balancedSides }
        val report = Report()
        var presets = 0
        var centredOnCamera = 0
        val offCentre = ArrayList<String>()
        for (display in GeometryFixtures.portraitPresets) {
            val cutout = IslandGeometry.classify(display)
            val camera = cutout.sensor ?: continue
            if (cutout.side != CutoutSide.CENTER) continue
            presets++
            if (abs(camera.centerX - display.widthPx / 2f) > 1f) offCentre += display.name
            for (tuning in tunings) {
                for (request in cardRequests + hugRequests) {
                    val pill = IslandGeometry.layout(display, tuning, request).pill
                    val card = IslandGeometry.layout(display, tuning, request.copy(hugWidthDp = 0f)).pill
                    // A body cut to its content is centred on the camera. A whole card is as wide
                    // as the screen allows and centred on the screen, so it is centred on the
                    // camera exactly where the camera is in the middle of the screen. One preset
                    // (two holes side by side) has its camera 5.5 dp to the left of that.
                    val whole = pill.width >= card.width - EPS
                    val middle = if (whole) display.widthPx / 2f else camera.centerX
                    if (!whole || abs(camera.centerX - display.widthPx / 2f) <= 1f) centredOnCamera++
                    report.expect(abs(pill.centerX - middle) <= 1f) {
                        "body is ${camera.centerX - pill.left}px left and ${pill.right - camera.centerX}px right of the camera: " +
                            GeometryFixtures.describe(display, tuning, request)
                    }
                    report.expect(pill.left <= camera.left + EPS && pill.right >= camera.right - EPS) {
                        "body let go of the camera: " + GeometryFixtures.describe(display, tuning, request)
                    }
                }
            }
        }
        assertTrue("no preset with a centred camera was checked", presets >= 3)
        assertTrue("nothing was held to the camera itself", centredOnCamera > 1000)
        assertEquals("presets whose centred camera is not in the middle of the screen", listOf(DevicePresets.dualHoles.name), offCentre)
        report.assertClean()
    }

    @Test
    fun aPopUpThatNeedsTheWholeCardGetsIt() {
        val tuning = GeometryTuning()
        for (display in GeometryFixtures.portraitPresets) {
            val width = IslandGeometry.cardBodyWidthDp(display, tuning, IslandPresentation.ALERT)
            val card = IslandGeometry.layout(display, tuning, LayoutRequest(IslandPresentation.ALERT, bodyHeightDp = 38f))
            // A text that is cut short at the full width.
            val long = IslandSizing.request(IslandPresentation.ALERT, longMessage, 0, bodyWidthDp = width)
            assertEquals(display.name, card.pill.width, IslandGeometry.layout(display, tuning, long).pill.width, EPS)
            // Pulled open it is a card, whatever it holds.
            val opened = IslandSizing.request(IslandPresentation.ALERT, shortMessage, 0, bodyWidthDp = width, opened = true)
            assertEquals(display.name, 0f, opened.hugWidthDp, 0f)
            assertEquals(display.name, card.pill.width, IslandGeometry.layout(display, tuning, opened).pill.width, EPS)
            // A card is never cut to its content.
            val expanded = IslandSizing.request(IslandPresentation.EXPANDED, shortMessage, 0, bodyWidthDp = width)
            assertEquals(display.name, 0f, expanded.hugWidthDp, 0f)
        }
    }

    @Test
    fun whatAPopUpNeedsAcrossIsItsWidestRowAndItsHeader() {
        val plan = IslandCards.plan(shortMessage, IslandPresentation.ALERT, 300f)
        val hug = IslandCards.hug(plan, shortMessage)
        assertNotNull(hug)
        hug!!
        val title = IslandSizing.textWidthDp("Sam", IslandSizing.TITLE_SP, medium = true)
        val text = IslandSizing.textWidthDp("On my way", IslandSizing.TEXT_SP)
        assertTrue("the body is as wide as the wider of title and text", hug.bodyDp >= max(title, text / 1.04f) && hug.bodyDp <= max(title, text) + 2f)
        val name = IslandSizing.HEADER_ICON_DP + IslandCards.HEADER_ICON_GAP_DP + IslandSizing.textWidthDp("Messages", IslandSizing.HEADER_SP, medium = true)
        assertEquals(name + IslandCards.MEASURE_SLACK_DP, hug.leadingDp, 0.001f)
        // The rule changed: a pop up with no live detail says how long ago it arrived, and needs room for that.
        assertTrue(plan.ago)
        assertEquals(IslandCards.AGO_DP, hug.trailingDp, 0f)

        // A measure that finds the text wider than the estimate is believed.
        val wide = TextWidth { string, sizeSp, fontScale, medium, _ -> IslandSizing.textWidthDp(string, sizeSp, fontScale, medium) * 1.2f }
        val wider = IslandCards.hug(plan, shortMessage, measure = wide)!!
        assertEquals(max(title, text) * 1.2f + 1f, wider.bodyDp, 0.01f)
        // The rule changed: one that finds it narrower is believed too. The estimate used to win,
        // which left a pop up wider on the right than its text. The plan is made with the same measure.
        val narrow = TextWidth { string, sizeSp, fontScale, medium, _ -> IslandSizing.textWidthDp(string, sizeSp, fontScale, medium) * 0.9f }
        val narrowPlan = IslandCards.plan(shortMessage, IslandPresentation.ALERT, 300f, measure = narrow)
        assertEquals(max(title, text) * 0.9f + 1f, IslandCards.hug(narrowPlan, shortMessage, measure = narrow)!!.bodyDp, 0.01f)

        // Buttons count: three of them need more than the two words above them.
        val actions = shortMessage.copy(actions = listOf(IslandAction("a", "Open"), IslandAction("b", "Reply"), IslandAction("c", "Mute")))
        val withButtons = IslandCards.hug(IslandCards.plan(actions, IslandPresentation.ALERT, 300f), actions)!!
        assertTrue(withButtons.bodyDp > hug.bodyDp + 60f)

        // A live detail asks for its own room after the camera.
        val valued = shortMessage.copy(accessory = IslandAccessory.Label("12 min"))
        val withValue = IslandCards.hug(IslandCards.plan(valued, IslandPresentation.ALERT, 300f), valued)!!
        assertEquals(IslandSizing.accessoryWidthDp(valued.accessory), withValue.trailingDp, 0f)

        // Text that wraps, text that is cut short, and anything laid out for the whole card: no hugging.
        assertNull(IslandCards.hug(IslandCards.plan(longMessage, IslandPresentation.ALERT, 300f), longMessage))
        assertNull(IslandCards.hug(IslandCards.plan(longMessage, IslandPresentation.ALERT, 300f, opened = true), longMessage))
        val twoParagraphs = shortMessage.copy(subtitle = "On my way\nSee you soon")
        assertNull(IslandCards.hug(IslandCards.plan(twoParagraphs, IslandPresentation.ALERT, 300f), twoParagraphs))
        val timer = IslandContent(
            template = IslandTemplate.TIMER,
            icon = IslandIcon.Glyph(IslandGlyph.TIMER),
            accent = IslandPalette.TIMER,
            title = "Pasta",
            actions = listOf(IslandAction("pause", "Pause")),
        )
        assertNull(IslandCards.hug(IslandCards.plan(timer, IslandPresentation.ALERT, 300f), timer))
        val wing = IslandCards.plan(shortMessage.copy(subtitle = null, appLabel = null), IslandPresentation.ALERT, 300f)
        assertTrue(wing.isWing)
        assertNull(IslandCards.hug(wing, shortMessage))
    }

    @Test
    fun aNarrowPopUpKeepsEveryPromiseOfACard() {
        forEachLayout(hugRequests, GeometryFixtures.allTunings) { display, tuning, request, layout, describe ->
            val d = display.density
            val full = IslandGeometry.layout(display, tuning, request.copy(hugWidthDp = 0f))
            val pill = layout.pill
            expect(pill.left >= full.pill.left - EPS && pill.right <= full.pill.right + EPS) { "pop up reaches outside the card: ${describe()}" }
            expect(pill.left >= -EPS && pill.right <= display.widthPx + EPS) { "pop up off the screen: ${describe()}" }
            expect(pill.top == full.pill.top) { "pop up moved up or down: ${describe()}" }
            expect(abs(layout.body.top - full.body.top) <= EPS && abs(layout.body.height - full.body.height) <= EPS) {
                "pop up body is not where the card's is: ${describe()}"
            }
            expect(!layout.body.isEmpty && layout.body.left >= pill.left && layout.body.right <= pill.right) { "body outside the pop up: ${describe()}" }
            // It gets the width it asked for, or everything the card has.
            val wanted = min(request.hugWidthDp * d, full.body.width)
            expect(layout.body.width >= wanted - EPS) { "body narrower than asked: ${describe()}" }
            expect(layout.leading.width >= min(request.leadingDp * d, full.leading.width) - EPS) { "header name lost its room: ${describe()}" }
            expect(layout.trailing.width >= min(request.trailingDp * d, full.trailing.width) - EPS) { "header value lost its room: ${describe()}" }
            // A header beside the camera keeps room for an icon and a clock. A pop up that asks
            // nothing of the camera row gets none: its name and detail lead the body.
            val bare = layout.leading.isEmpty && layout.trailing.isEmpty
            expect(!bare || (request.leadingDp <= 0f && request.trailingDp <= 0f)) { "header given up although it was asked for: ${describe()}" }
            val sides = layout.sensor?.let { layout.leading.right <= it.left + EPS && layout.trailing.left >= it.right - EPS } ?: false
            if (sides && !bare) {
                expect(layout.leading.width >= 36f * d - EPS && layout.trailing.width >= 36f * d - EPS) { "header half under 36 dp: ${describe()}" }
            } else if (!bare) {
                expect(layout.trailing.width >= IslandSizing.MIN_REGION_DP * d - EPS) { "header value under 20 dp: ${describe()}" }
            }
            expect(layout.leading.width <= full.leading.width + EPS) { "header name has more room than in the card: ${describe()}" }
            expect(layout.leading.right <= layout.trailing.left + EPS) { "header halves overlap: ${describe()}" }
            expect(layout.leading.bottom <= layout.body.top + EPS) { "header runs into the body: ${describe()}" }

            // The camera the card covers stays covered, and nothing is drawn over it. A body the
            // user moved off the camera on purpose is not held to that.
            val camera = camera(display, full)
            val moved = tuning.offsetXDp != 0 || tuning.offsetYDp != 0
            if (!moved && camera != null && camera.left >= full.pill.left - EPS && camera.right <= full.pill.right + EPS) {
                expect(camera.left >= pill.left - EPS && camera.right <= pill.right + EPS) { "pop up let go of the camera: ${describe()}" }
                expect(!layout.leading.inset(EPS, EPS).intersects(camera) && !layout.trailing.inset(EPS, EPS).intersects(camera)) {
                    "header over the camera: ${describe()}"
                }
                expect(layout.body.top >= camera.bottom - EPS) { "body over the camera: ${describe()}" }
            }
            // The rule changed: around a centred camera with Balanced sides on it is always
            // centred, no wider than twice its wider side. With the setting off it hugs.
            val sensor = layout.sensor
            val split = sensor != null && layout.leading.right <= sensor.left + EPS && layout.trailing.left >= sensor.right - EPS &&
                layout.leading.top < sensor.bottom
            if (sensor != null && layout.cutout.side == CutoutSide.CENTER && split && !bare && !moved) {
                val hugging = IslandGeometry.layout(display, tuning.copy(balancedSides = false), request).pill
                val cut = pill.width < full.pill.width - EPS
                val widerSide = max(sensor.centerX - hugging.left, hugging.right - sensor.centerX)
                // Cut to its content it is centred; the only other thing it may be is the whole card.
                if (tuning.balancedSides && cut) {
                    expect(abs(pill.centerX - sensor.centerX) <= EPS) { "pop up is not centred on the camera: ${describe()}" }
                    expect(pill.width <= 2f * widerSide + EPS) { "pop up is wider than twice its wider side: ${describe()}" }
                }
                if (!tuning.balancedSides) expect(pill == hugging) { "pop up is balanced although the setting is off: ${describe()}" }
            }
        }
    }

    @Test
    fun aNarrowPopUpIsPlannedTheSameAsTheCardItWasCutFrom() {
        // The scene plans a second time, against the layout it is given. Both plans must agree.
        val contents = listOf(
            testPopUp,
            shortMessage,
            shortMessage.copy(actions = listOf(IslandAction("reply", "Reply"))),
            shortMessage.copy(accessory = IslandAccessory.Label("12 min")),
            shortMessage.copy(appLabel = "A very long application name that no header holds"),
            shortMessage.copy(subtitle = "Running ten minutes late, save me a seat"),
            longMessage,
        )
        var narrowed = 0
        for (display in displays) {
            for (scale in listOf(1f, 1.15f)) {
                val scaled = display.copy(fontScale = scale)
                for (tuning in listOf(GeometryTuning(), GeometryTuning(balancedSides = false))) {
                    val mode = IslandPresentation.ALERT
                    val bodyWidth = IslandGeometry.cardBodyWidthDp(scaled, tuning, mode)
                    val headerWidth = IslandGeometry.cardHeaderWidthDp(scaled, tuning, mode)
                    val valueWidth = IslandGeometry.cardHeaderValueWidthDp(scaled, tuning, mode)
                    for (content in contents) {
                        val planned = IslandCards.plan(content, mode, bodyWidth, scale, headerWidthDp = headerWidth, headerValueWidthDp = valueWidth)
                        val request = IslandSizing.request(mode, content, 0, bodyWidth, scale, headerWidthDp = headerWidth, headerValueWidthDp = valueWidth)
                        val layout = IslandGeometry.layout(scaled, tuning, request)
                        val d = scaled.density
                        val again = IslandCards.plan(
                            content, mode, layout.body.width / d, layout.fontScale,
                            headerWidthDp = layout.leading.width / d, headerValueWidthDp = layout.trailing.width / d,
                        )
                        assertEquals("${display.name} at $scale: ${content.title} / ${content.appLabel}", planned, again)
                        if (layout.body.width < bodyWidth * d - 1f) narrowed++
                    }
                }
            }
        }
        assertTrue("no pop up was narrowed", narrowed > 0)
    }

    @Test
    fun aPopUpWithNoLiveDetailSaysHowLongAgoItArrived() {
        // The in app test pop up: nothing says when it was posted, so it arrived just now.
        val test = IslandCards.plan(testPopUp, IslandPresentation.ALERT, 300f)
        assertTrue(test.ago)
        assertNull(test.postedAtMillis)
        assertEquals("now", IslandCards.agoLabel(0L))
        assertEquals("2m", IslandCards.agoLabel(2 * 60_000L))

        // A notification brings the time it was posted.
        val dated = shortMessage.copy(details = IslandDetails(postedAtMillis = 5_000L))
        val message = IslandCards.plan(dated, IslandPresentation.ALERT, 300f)
        assertTrue(message.ago)
        assertEquals(5_000L, message.postedAtMillis)
        val status = IslandCards.plan(testPopUp.copy(details = IslandDetails(postedAtMillis = 7_000L)), IslandPresentation.ALERT, 300f)
        assertEquals(7_000L, status.postedAtMillis)

        // Any other trailing value keeps the place: there is one live detail, not two.
        val valued = IslandCards.plan(dated.copy(accessory = IslandAccessory.Label("12 min")), IslandPresentation.ALERT, 300f)
        assertFalse(valued.ago)
        assertNull(valued.postedAtMillis)
        assertEquals(IslandAccessory.Label("12 min"), valued.value)

        // A wing has no header to fill, and a locked pop up says "1 new" there.
        val wing = IslandCards.plan(testPopUp.copy(subtitle = null), IslandPresentation.ALERT, 300f)
        assertTrue(wing.isWing)
        assertFalse(wing.ago)
        assertFalse(IslandCards.plan(dated, IslandPresentation.ALERT, 300f, redacted = true).ago)

        // A card is not a pop up: it says when only where a message brought the time, as before.
        assertFalse(IslandCards.plan(testPopUp, IslandPresentation.EXPANDED, 300f).ago)
        assertFalse(IslandCards.plan(shortMessage, IslandPresentation.EXPANDED, 300f).ago)
        assertTrue(IslandCards.plan(dated, IslandPresentation.EXPANDED, 300f).ago)

        // The width a pop up asks for has room for it, on the far side of the camera.
        assertEquals(IslandCards.AGO_DP, IslandCards.hug(test, testPopUp)!!.trailingDp, 0f)
        for (display in listOf(pixel, DevicePresets.centerHole, DevicePresets.centerPill)) {
            val layout = IslandGeometry.layout(display, GeometryTuning(), IslandSizing.request(IslandPresentation.ALERT, testPopUp, 0))
            val sensor = layout.sensor!!
            assertTrue(display.name, layout.trailing.left >= sensor.right && layout.trailing.width >= IslandCards.AGO_DP * display.density)
            assertEquals("${display.name}: the time ends at the shared right edge", layout.body.right, layout.trailing.right, EPS)
        }
    }

    @Test
    fun aButtonOnItsOwnHugsItsLabelAndIsNeverUnder72Dp() {
        assertEquals(72f, IslandCards.LONE_BUTTON_MIN_DP, 0f)
        val reply = shortMessage.copy(title = "A", subtitle = "B", appLabel = "C", actions = listOf(IslandAction("reply", "Reply to all of them")))
        val label = IslandSizing.textWidthDp("Reply to all of them", IslandCards.BUTTON_SP, medium = true) + IslandCards.MEASURE_SLACK_DP
        val hug = IslandCards.hug(IslandCards.plan(reply, IslandPresentation.ALERT, 300f), reply)!!
        assertEquals("the label and 24 dp either side of it", label + 2f * IslandCards.LONE_BUTTON_PAD_DP, hug.bodyDp, 0.001f)

        val ok = reply.copy(actions = listOf(IslandAction("ok", "OK")))
        assertEquals("a short label still gets a button", 72f, IslandCards.hug(IslandCards.plan(ok, IslandPresentation.ALERT, 300f), ok)!!.bodyDp, 0.001f)

        // The rule changed: a lone button used to be 96 dp at least, and sat at the far right.
        val short = shortMessage.copy(actions = listOf(IslandAction("reply", "Reply")))
        val needed = IslandSizing.textWidthDp("Reply", IslandCards.BUTTON_SP, medium = true) + IslandCards.MEASURE_SLACK_DP + 48f
        assertTrue(needed < 96f)
        val text = IslandSizing.textWidthDp("On my way", IslandSizing.TEXT_SP) + IslandCards.MEASURE_SLACK_DP
        assertEquals(max(needed, text), IslandCards.hug(IslandCards.plan(short, IslandPresentation.ALERT, 300f), short)!!.bodyDp, 0.001f)
    }

    @Test
    fun aPopUpUnderAWideNotchHugsItsContentAndDoesNotMirrorAroundTheNotch() {
        val mode = IslandPresentation.ALERT
        val contents = listOf(testPopUp, shortMessage, shortMessage.copy(actions = listOf(IslandAction("reply", "Reply"))))
        for (display in listOf(DevicePresets.wideNotch, DevicePresets.tallNotch)) {
            for (tuning in listOf(GeometryTuning(), GeometryTuning(balancedSides = false))) {
                for (content in contents) {
                    val name = "${display.name}: ${content.title}"
                    val d = display.density
                    val bodyWidth = IslandGeometry.cardBodyWidthDp(display, tuning, mode)
                    val headerWidth = IslandGeometry.cardHeaderWidthDp(display, tuning, mode)
                    val valueWidth = IslandGeometry.cardHeaderValueWidthDp(display, tuning, mode)
                    val plan = IslandCards.plan(content, mode, bodyWidth, headerWidthDp = headerWidth, headerValueWidthDp = valueWidth)
                    // The name has no room beside the notch, so the whole header hangs under it.
                    assertTrue(name, plan.labelInBody)
                    assertEquals(name, CardRowKind.LABEL, plan.rows.first().kind)
                    val request = IslandSizing.request(mode, content, 0, bodyWidth, headerWidthDp = headerWidth, headerValueWidthDp = valueWidth)
                    assertEquals("$name: nothing is asked of the camera row", 0f, request.leadingDp + request.trailingDp, 0f)
                    // The row of the name is as wide as the name and the time after it.
                    val named = IslandSizing.HEADER_ICON_DP + IslandCards.HEADER_ICON_GAP_DP +
                        IslandSizing.textWidthDp(plan.label, IslandSizing.HEADER_SP, medium = true) + IslandCards.MEASURE_SLACK_DP
                    assertTrue(name, request.hugWidthDp >= named + IslandCards.LABEL_VALUE_GAP_DP + IslandCards.AGO_DP - 0.001f)

                    val layout = IslandGeometry.layout(display, tuning, request)
                    val full = IslandGeometry.layout(display, tuning, request.copy(hugWidthDp = 0f))
                    val sensor = layout.sensor!!
                    val pad = IslandSizing.cardPadDp(display) * d
                    // Width is content, and not less than the notch with 8 dp of black either side of it.
                    val wanted = max(request.hugWidthDp * d + 2f * pad, sensor.width + 16f * d)
                    assertEquals(name, wanted, layout.pill.width, EPS)
                    assertEquals("$name: centred under the notch", sensor.centerX, layout.pill.centerX, EPS)
                    assertTrue("$name: ${layout.pill.width / d} dp against the card's ${full.pill.width / d} dp", layout.pill.width < full.pill.width - 60f * d)
                    assertTrue("$name: the camera row holds nothing", layout.leading.isEmpty && layout.trailing.isEmpty)
                    assertEquals(name, full.body.top, layout.body.top, EPS)
                    // Planned again for the narrow layout, as the scene does, it is the same pop up.
                    val again = IslandCards.plan(
                        content, mode, layout.body.width / d,
                        headerWidthDp = layout.leading.width / d, headerValueWidthDp = layout.trailing.width / d,
                    )
                    assertEquals(name, plan, again)
                }
            }
        }
        // What the review measured: 334 dp and 362 dp for every content.
        fun width(display: DisplaySpec): Float {
            val tuning = GeometryTuning()
            val request = IslandSizing.request(
                mode, shortMessage, 0, IslandGeometry.cardBodyWidthDp(display, tuning, mode),
                headerWidthDp = IslandGeometry.cardHeaderWidthDp(display, tuning, mode),
                headerValueWidthDp = IslandGeometry.cardHeaderValueWidthDp(display, tuning, mode),
            )
            return IslandGeometry.layout(display, tuning, request).pill.width / display.density
        }
        assertEquals(212f + 16f, width(DevicePresets.wideNotch), 0.5f)
        assertEquals(240f + 16f, width(DevicePresets.tallNotch), 0.5f)
    }

    @Test
    fun withNoCameraAPopUpHugsItsContentAndItsHeaderSitsAsFarFromTheTopAsFromTheSides() {
        assertEquals(14f, IslandSizing.CARD_TOP_PAD_DP, 0f)
        assertEquals(IslandSizing.CARD_BOTTOM_PAD_DP, IslandSizing.CARD_TOP_PAD_DP, 0f)
        val display = DevicePresets.noCutout
        val d = display.density
        val mode = IslandPresentation.ALERT
        val tuning = GeometryTuning()
        for (content in listOf(testPopUp, shortMessage, shortMessage.copy(actions = listOf(IslandAction("reply", "Reply"))))) {
            val request = IslandSizing.request(
                mode, content, 0, IslandGeometry.cardBodyWidthDp(display, tuning, mode),
                headerWidthDp = IslandGeometry.cardHeaderWidthDp(display, tuning, mode),
                headerValueWidthDp = IslandGeometry.cardHeaderValueWidthDp(display, tuning, mode),
            )
            val layout = IslandGeometry.layout(display, tuning, request)
            val pad = IslandSizing.cardPadDp(display) * d
            // As wide as its widest row, or as the name, 8 dp and the time: whichever is more.
            val header = request.leadingDp + IslandSizing.HEADER_GAP_DP + max(request.trailingDp, IslandSizing.MIN_REGION_DP)
            assertEquals(content.title, max(request.hugWidthDp, header) * d + 2f * pad, layout.pill.width, EPS)
            assertEquals(content.title, display.widthPx / 2f, layout.pill.centerX, EPS)
            assertEquals(layout.body.left, layout.leading.left, EPS)
            assertEquals(layout.body.right, layout.trailing.right, EPS)
            // The header's 16 dp icon starts 14 dp under the top, and the first line follows 4 dp under the header.
            val line = (layout.leading.top + layout.leading.bottom) / 2f
            assertEquals(content.title, layout.pill.top + (14f + 8f) * d, line, EPS)
            assertEquals(content.title, line + (8f + 4f) * d, layout.body.top, EPS)
            assertTrue("the header leaves the card", layout.leading.top >= layout.pill.top && layout.leading.bottom <= layout.body.top + EPS)
        }
        // What the review measured: 171 dp for 90 dp of content.
        val short = IslandGeometry.layout(display, tuning, IslandSizing.request(mode, shortMessage, 0)).pill.width / d
        assertTrue("$short dp", short < 150f)
        // A card with no camera keeps the same top, so a pop up pulled open does not jump.
        val card = IslandGeometry.layout(display, tuning, LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f))
        val popUp = IslandGeometry.layout(display, tuning, IslandSizing.request(mode, shortMessage, 0))
        assertEquals(card.body.top, popUp.body.top, EPS)
        assertEquals(card.leading.top, popUp.leading.top, EPS)
    }

    @Test
    fun theRowOfAWingGrowsUntilItsButtonHasFourDpOfBlackAboveAndBelow() {
        assertEquals(24f, IslandCards.CHIP_MIN_DP, 0f)
        assertEquals(4f, IslandCards.CHIP_CLEAR_DP, 0f)
        assertEquals(32f, IslandCards.CHIP_ROW_DP, 0f)
        val wing = LayoutRequest(IslandPresentation.ALERT, leadingDp = 64f, trailingDp = 110f, minRowDp = IslandCards.CHIP_ROW_DP)
        val report = Report()
        for (display in displays) {
            for (tuning in listOf(GeometryTuning(), GeometryTuning(balancedSides = false), GeometryTuning(heightScale = 0.8f))) {
                val layout = IslandGeometry.layout(display, tuning, wing)
                val plain = IslandGeometry.layout(display, tuning, wing.copy(minRowDp = 0f))
                val d = display.density
                val describe = { "${GeometryFixtures.describe(display, tuning, wing)}\n   -> pill=${layout.pill} trailing=${layout.trailing} sensor=${layout.sensor}" }
                // The button as the scene draws it: centred in the trailing band.
                val chip = IslandCards.chipHeightDp(IslandCards.chipRowPx(layout) / d) * d
                val centre = layout.trailing.centerY
                report.expect(chip >= IslandCards.CHIP_MIN_DP * d - EPS && chip <= IslandCards.CHIP_DP * d + EPS) { "button ${chip / d} dp tall: ${describe()}" }
                report.expect(layout.pill.bottom - (centre + chip / 2f) >= IslandCards.CHIP_CLEAR_DP * d - EPS) { "under 4 dp below the button: ${describe()}" }
                // Above a body joined to the edge there is no rim, only more black.
                if (!layout.cutout.attachedToTop) {
                    report.expect(centre - chip / 2f - layout.pill.top >= IslandCards.CHIP_CLEAR_DP * d - EPS) { "under 4 dp above the button: ${describe()}" }
                }
                report.expect(layout.pill.height >= plain.pill.height - EPS) { "the row shrank: ${describe()}" }
                // A row that was tall enough is left as it was.
                if (IslandCards.chipRowPx(plain) >= IslandCards.CHIP_ROW_DP * d) report.expect(layout.pill == plain.pill) { "a tall row changed: ${describe()}" }
                layout.sensor?.let { sensor ->
                    report.expect(!layout.trailing.intersects(sensor) && !layout.leading.intersects(sensor)) { "content over the camera: ${describe()}" }
                    if (tuning.heightScale == 1f) {
                        report.expect(sensor.top >= layout.pill.top - EPS && sensor.bottom <= layout.pill.bottom + EPS) { "camera left the row: ${describe()}" }
                    }
                }
            }
        }
        report.assertClean()
        // The rows the review measured at about 1 dp: no cutout, the two wide notches, the teardrop, the foldable.
        for (display in listOf(DevicePresets.noCutout, DevicePresets.wideNotch, DevicePresets.tallNotch, DevicePresets.teardrop, DevicePresets.foldableInner)) {
            val layout = IslandGeometry.layout(display, GeometryTuning(), wing)
            val row = IslandCards.chipRowPx(layout) / display.density
            assertTrue("${display.name}: row $row dp", row >= 32f - 0.01f)
            assertTrue("${display.name}: ${(row - IslandCards.chipHeightDp(row)) / 2f} dp around the button", (row - IslandCards.chipHeightDp(row)) / 2f >= 4f - 0.01f)
        }
        // Only a wing with a button asks for the taller row.
        val oneButton = testPopUp.copy(subtitle = null, actions = listOf(IslandAction("off", "Turn off")))
        assertEquals(IslandCards.CHIP_ROW_DP, IslandSizing.request(IslandPresentation.ALERT, oneButton, 0).minRowDp, 0f)
        assertEquals(0f, IslandSizing.request(IslandPresentation.ALERT, testPopUp.copy(subtitle = null), 0).minRowDp, 0f)
    }

    @Test
    fun thePixelPresetIsTheOwnersPhone() {
        assertEquals(1344, pixel.widthPx)
        assertEquals(2992, pixel.heightPx)
        assertEquals(3f, pixel.density, 0f)
        assertEquals(199, pixel.statusBarHeightPx)
        val cutout = IslandGeometry.classify(pixel)
        assertEquals(CutoutKind.CENTER_HOLE, cutout.kind)
        assertEquals(CutoutSide.CENTER, cutout.side)
        assertEquals(pixel.widthPx / 2f, cutout.sensor!!.centerX, EPS)
        assertTrue(pixel in DevicePresets.all)
    }

    @Test
    fun aValueIsOnlyDroppedWhenTheLabelSaysItInWholeWords() {
        // "Location" ends in "on" and "Priority only" has it inside a word. Neither says "On".
        assertFalse(IslandCards.saysAlready("Location", "On"))
        assertFalse(IslandCards.saysAlready("Priority only", "On"))
        assertFalse(IslandCards.saysAlready("Alarms only", "On"))
        assertFalse(IslandCards.saysAlready("Bluetooth", "Off"))
        assertFalse(IslandCards.saysAlready("13 min left", "3 min"))
        assertFalse(IslandCards.saysAlready("162% of plan", "62%"))
        // A repeat is still a repeat, whatever the case and the punctuation around it.
        assertTrue(IslandCards.saysAlready("Charging", "Charging"))
        assertTrue(IslandCards.saysAlready("Now charging, slowly", "CHARGING"))
        assertTrue(IslandCards.saysAlready("62% of 1 GB", "62%"))
        assertTrue(IslandCards.saysAlready("Arrives in 12 min.", "12 min"))
        assertTrue(IslandCards.saysAlready("Turned on", "On"))
        // Nothing says a value that has no word in it.
        assertFalse(IslandCards.saysAlready("Anything", " - "))
        assertFalse(IslandCards.saysAlready("", "On"))

        fun status(title: String, label: String?, subtitle: String? = null) = IslandContent(
            template = IslandTemplate.STATUS,
            icon = IslandIcon.Glyph(IslandGlyph.BELL),
            accent = IslandPalette.INFO,
            title = title,
            subtitle = subtitle,
            accessory = label?.let { IslandAccessory.Label(it) } ?: IslandAccessory.None,
        )

        // Every title and value the phone's own pop ups say today or are planned to say.
        val pairs = listOf(
            "Charging" to "62%", "Fully charged" to "100%", "Not charging" to "54%", "Low battery" to "15%",
            "Do Not Disturb" to "On", "Do Not Disturb" to "Off", "Do Not Disturb" to "Alarms only",
            "Do Not Disturb" to "Total silence", "Mode" to "On", "Mode" to "Off", "Mode" to "Alarms only",
            "Priority only" to "On", "Alarms only" to "On", "Location" to "On", "Location" to "Off",
            "Airplane mode" to "On", "Airplane mode" to "Off", "Battery Saver" to "On", "Battery Saver" to "Off",
            "Wi-Fi" to "On", "Wi-Fi" to "Off", "Bluetooth" to "On", "Bluetooth" to "Off", "Flashlight" to "On",
        )
        for ((title, label) in pairs) {
            for (mode in listOf(IslandPresentation.ALERT, IslandPresentation.EXPANDED)) {
                val asLabel = IslandCards.plan(status(title, label), mode, 300f)
                assertTrue("$title + $label in $mode is a wing", asLabel.isWing)
                assertEquals("$title + $label in $mode keeps its value", IslandAccessory.Label(label), asLabel.value)
                assertEquals(title, asLabel.label)
                // The same words as a second line end up in the same place.
                val asSubtitle = IslandCards.plan(status(title, null, subtitle = label), mode, 300f)
                assertTrue("$title, $label in $mode is a wing", asSubtitle.isWing)
                assertEquals("$title, $label in $mode lifts its value", IslandAccessory.Label(label), asSubtitle.value)
            }
        }

        // What was said twice before is still said once.
        assertEquals(IslandAccessory.None, IslandCards.plan(status("Charging", "Charging"), IslandPresentation.ALERT, 300f).value)
        assertEquals(IslandAccessory.None, IslandCards.plan(status("Silent", "silent"), IslandPresentation.ALERT, 300f).value)
        // The percentage of a bar still leaves the text it opens.
        val download = IslandContent(
            template = IslandTemplate.PROGRESS,
            icon = IslandIcon.Glyph(IslandGlyph.DOWNLOAD),
            accent = IslandPalette.INFO,
            title = "Update",
            subtitle = "62% of 1 GB",
            appLabel = "Files",
            accessory = IslandAccessory.Ring(dev.luinbytes.dynamicisland.core.IslandProgress.Fraction(0.62f)),
            progress = dev.luinbytes.dynamicisland.core.IslandProgress.Fraction(0.62f),
        )
        val bar = IslandCards.plan(download, IslandPresentation.EXPANDED, 300f)
        assertEquals(IslandAccessory.Label("62%"), bar.value)
        assertEquals("1 GB", bar.text)
    }


    @Test
    fun theNameOfATimerIsWhatItsHeaderSays() {
        val timer = IslandContent(
            template = IslandTemplate.TIMER,
            icon = IslandIcon.Glyph(IslandGlyph.TIMER),
            accent = IslandPalette.TIMER,
            title = "Pasta",
            appLabel = "Clock",
        )
        val named = IslandCards.plan(timer, IslandPresentation.EXPANDED, 300f)
        assertEquals("Pasta", named.note)
        assertTrue("the name comes before the app where there is room for one", named.noteNames)
        // A timer without a name of its own has nothing to put there.
        val plain = IslandCards.plan(timer.copy(title = "Clock"), IslandPresentation.EXPANDED, 300f)
        assertFalse(plain.noteNames)
        // And only a timer does this: the title of anything else is a line of its card.
        assertFalse(IslandCards.plan(shortMessage, IslandPresentation.EXPANDED, 300f).noteNames)
    }
}
