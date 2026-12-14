package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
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
    fun aCardIsNeverRounderThan28DpOrTwoFifthsOfItsHeight() {
        forEachLayout(cardRequests + hugRequests, GeometryFixtures.allTunings) { display, _, _, layout, describe ->
            val d = display.density
            val limit = min(IslandSizing.MAX_CARD_RADIUS_DP * d, IslandSizing.CARD_RADIUS_HEIGHT_SHARE * layout.pill.height)
            expect(layout.bottomRadiusPx <= limit + EPS) { "card rounder than ${limit}px: ${describe()}" }
            expect(layout.topRadiusPx <= limit + EPS) { "card top rounder than ${limit}px: ${describe()}" }
            expect(layout.bottomRadiusPx > 0f) { "card has square corners: ${describe()}" }
        }
        assertEquals(28f, IslandSizing.MAX_CARD_RADIUS_DP, 0f)
        assertEquals(0.4f, IslandSizing.CARD_RADIUS_HEIGHT_SHARE, 0f)
    }

    @Test
    fun aShortPopUpOnThePixelIsNotAStadium() {
        // Concentric with the display the radius would be 47 dp: more than half this pop up's height.
        val request = IslandSizing.request(IslandPresentation.ALERT, testPopUp, 0)
        val layout = IslandGeometry.layout(pixel, GeometryTuning(), request)
        val d = pixel.density
        assertEquals(28f, IslandSizing.cardRadiusDp(pixel), 0f)
        assertTrue("the pop up is shorter than 70 dp", layout.pill.height < 70f * d)
        assertEquals(0.4f * layout.pill.height, layout.bottomRadiusPx, EPS)
        assertEquals(layout.bottomRadiusPx, layout.topRadiusPx, 0f)
        assertTrue("the ends are half circles", layout.bottomRadiusPx < layout.pill.height / 2f - 6f * d)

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
        assertEquals("centred on the camera", sensor.centerX, popUp.pill.centerX, EPS)
        assertEquals("the same top, the same height", card.pill.top, popUp.pill.top, 0f)
        assertEquals(card.pill.height, popUp.pill.height, EPS)
        // Its one line of text fits, with the padding either side.
        val line = IslandSizing.textWidthDp(testPopUp.subtitle!!, IslandSizing.TEXT_SP) * d
        assertTrue(popUp.body.width >= line / 1.04f)
        // The header keeps its icon and name before the camera.
        val name = (IslandSizing.HEADER_ICON_DP + IslandCards.HEADER_ICON_GAP_DP + IslandSizing.textWidthDp("Test pop up", IslandSizing.HEADER_SP, medium = true)) * d
        assertTrue(popUp.leading.width >= name)
        assertTrue(popUp.leading.right <= sensor.left && popUp.trailing.left >= sensor.right)

        // Never narrower than the pill that says the same in one row, balanced around the camera.
        val wing = IslandGeometry.layout(pixel, tuning, LayoutRequest(IslandPresentation.ALERT, leadingDp = IslandSizing.wingLeadingDp("Test pop up"), trailingDp = 0f))
        assertEquals(sensor.centerX, wing.pill.centerX, EPS)
        assertTrue("narrower than the balanced pill", popUp.pill.width >= wing.pill.width - EPS)

        // With Balanced sides off each side of the camera is only as wide as what it holds.
        val hugging = IslandGeometry.layout(pixel, GeometryTuning(balancedSides = false), request)
        assertTrue("hugging is no narrower than balanced", hugging.pill.width < popUp.pill.width - 20f * d)
        assertEquals("the name keeps its place and its left edge", popUp.pill.left, hugging.pill.left, EPS)
        assertEquals(popUp.leading, hugging.leading)
        assertTrue(hugging.pill.left <= sensor.left && hugging.pill.right >= sensor.right)
        assertEquals("the line of text ends at the padding", request.hugWidthDp * d, hugging.body.width, EPS)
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
        assertEquals(name + 1f, hug.leadingDp, 0.001f)
        assertEquals(0f, hug.trailingDp, 0f)

        // A measure that finds the text wider than the estimate is believed.
        val wide = TextWidth { string, sizeSp, fontScale, medium, _ -> IslandSizing.textWidthDp(string, sizeSp, fontScale, medium) * 1.2f }
        val wider = IslandCards.hug(plan, shortMessage, measure = wide)!!
        assertEquals(max(title, text) * 1.2f + 1f, wider.bodyDp, 0.01f)
        // One that finds it narrower is not trusted below what the plan itself assumes.
        val narrow = TextWidth { _, _, _, _, _ -> 1f }
        assertEquals(max(title, text / 1.04f) + 1f, IslandCards.hug(plan, shortMessage, measure = narrow)!!.bodyDp, 0.001f)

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
            expect(layout.leading.width >= 36f * d - EPS && layout.trailing.width >= 36f * d - EPS) { "header half under 36 dp: ${describe()}" }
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
            // Around a centred camera it stays centred, until it is as wide as the card on one side.
            val sensor = layout.sensor
            val split = sensor != null && layout.leading.right <= sensor.left + EPS && layout.trailing.left >= sensor.right - EPS &&
                layout.leading.top < sensor.bottom
            if (sensor != null && layout.cutout.side == CutoutSide.CENTER && split && tuning.balancedSides && !moved) {
                val free = pill.left > full.pill.left + EPS && pill.right < full.pill.right - EPS
                expect(!free || abs(pill.centerX - sensor.centerX) <= EPS) { "pop up is not centred on the camera: ${describe()}" }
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
}
