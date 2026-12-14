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
import dev.luinbytes.dynamicisland.core.forDisplay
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
        assertEquals(15, DevicePresets.all.size)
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
        assertEquals(IslandSizing.accessoryWidthDp(timer.accessory), compact.trailingDp, 0f)
        assertEquals(0, compact.bubbleCount)
        assertFalse(compact.isWing)

        val multiple = IslandSizing.request(IslandPresentation.MULTIPLE, timer, bubbleCount = 7)
        assertEquals("never more than two bubbles", 2, multiple.bubbleCount)
        assertEquals(0, IslandSizing.request(IslandPresentation.MULTIPLE, timer, bubbleCount = -3).bubbleCount)

        // A timer card is one row of round buttons and the large clock, and nothing else.
        val card = IslandSizing.request(IslandPresentation.EXPANDED, timer, 0)
        assertEquals(IslandCards.TOUCH_ROW_DP, card.bodyHeightDp, 0f)
        assertEquals("the touch slack of the buttons counts as padding", IslandSizing.CARD_BOTTOM_PAD_DP - 4f, card.bottomPadDp, 0f)

        assertEquals(IslandPresentation.IDLE, IslandSizing.request(IslandPresentation.IDLE, null, 0).mode)
        assertTrue("a card with nothing to show never drops a body", IslandSizing.request(IslandPresentation.EXPANDED, null, 0).isWing)
    }

    @Test
    fun oneLineAlertsWidenThePillAndLongerOnesDropACard() {
        // A title and a short status: both fit beside the camera.
        val oneLine = IslandSizing.request(IslandPresentation.ALERT, content(IslandTemplate.STATUS, subtitle = "On"), 0)
        assertTrue(oneLine.isWing)
        assertEquals(IslandSizing.wingLeadingDp("Title"), oneLine.leadingDp, 0f)
        assertEquals(IslandSizing.accessoryWidthDp(IslandAccessory.Label("On")), oneLine.trailingDp, 0f)

        // A title and its value.
        val valued = IslandSizing.request(IslandPresentation.ALERT, content(IslandTemplate.STATUS, IslandAccessory.Label("54%")), 0)
        assertTrue(valued.isWing)
        assertTrue(valued.trailingDp > 0f)

        // A second line that is a sentence needs a row of its own, exactly one line of text tall.
        val twoLines = IslandSizing.request(
            IslandPresentation.ALERT,
            content(IslandTemplate.STATUS, subtitle = "Plug in soon to keep going"),
            0,
        )
        assertFalse(twoLines.isWing)
        assertEquals(IslandSizing.TEXT_LINE_SP, twoLines.bodyHeightDp, 0f)
        assertEquals(IslandSizing.CARD_BOTTOM_PAD_DP, twoLines.bottomPadDp, 0f)

        // One button and nothing else to say: the button rides at the end of the wing.
        val oneButton = content(IslandTemplate.STATUS, IslandAccessory.Label("On"), actions = true)
        val chip = IslandSizing.request(IslandPresentation.ALERT, oneButton, 0)
        assertTrue(chip.isWing)
        assertEquals(
            IslandSizing.accessoryWidthDp(IslandAccessory.Label("On")) + IslandCards.CHIP_GAP_DP + IslandCards.chipWidthDp(oneButton.actions.single()),
            chip.trailingDp,
            0.01f,
        )
        assertEquals(oneButton.actions.single(), IslandCards.plan(oneButton, IslandPresentation.ALERT, 300f).chip)
        val bare = IslandSizing.request(IslandPresentation.ALERT, content(IslandTemplate.STATUS, actions = true), 0)
        assertTrue(bare.isWing)
        assertEquals(IslandCards.chipWidthDp(oneButton.actions.single()), bare.trailingDp, 0.01f)

        // Several buttons, or a button under a line of text, always need a card.
        val two = oneButton.copy(actions = listOf(IslandAction("a", "Action"), IslandAction("b", "Other")))
        val actions = IslandSizing.request(IslandPresentation.ALERT, two, 0)
        assertFalse(actions.isWing)
        assertEquals(IslandCards.TOUCH_ROW_DP, actions.bodyHeightDp, 0f)
        assertNull(IslandCards.plan(two, IslandPresentation.ALERT, 300f).chip)
        val underText = IslandCards.plan(
            content(IslandTemplate.STATUS, subtitle = "Plug in soon to keep going", actions = true),
            IslandPresentation.ALERT,
            300f,
        )
        assertNull(underText.chip)
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.ACTIONS), underText.rows.map { it.kind })
    }

    @Test
    fun aNameTheCameraLeavesNoRoomForLeadsTheBody() {
        val message = content(IslandTemplate.MESSAGE, subtitle = "Running ten minutes late, save me a seat").copy(appLabel = "Messages")
        val roomy = IslandCards.plan(message, IslandPresentation.EXPANDED, 300f, headerWidthDp = 120f)
        assertFalse(roomy.labelInBody)
        assertEquals(listOf(CardRowKind.TEXT), roomy.rows.map { it.kind })

        // Beside a wide notch: the name is never dropped, it becomes the first line.
        val tight = IslandCards.plan(message, IslandPresentation.EXPANDED, 300f, headerWidthDp = 40f)
        assertTrue(tight.labelInBody)
        assertEquals("Messages", tight.label)
        assertEquals(listOf(CardRowKind.LABEL, CardRowKind.TEXT), tight.rows.map { it.kind })
        assertEquals(IslandSizing.HEADER_LINE_SP, tight.rows[0].heightDp, 0f)
        assertEquals(IslandCards.LABEL_GAP_DP, tight.rows[1].gapBeforeDp, 0f)
        assertEquals(roomy.bodyHeightDp + IslandSizing.HEADER_LINE_SP + IslandCards.LABEL_GAP_DP, tight.bodyHeightDp, 0.01f)

        // The same rule for every kind of card, and a row of buttons keeps its touch slack in mind.
        val timer = content(IslandTemplate.TIMER, IslandAccessory.Countdown(0L)).copy(title = "Sourdough starter", actions = listOf(IslandAction("a", "Pause")))
        val timerPlan = IslandCards.plan(timer, IslandPresentation.EXPANDED, 300f, headerWidthDp = 40f)
        assertEquals(listOf(CardRowKind.LABEL, CardRowKind.TIMER), timerPlan.rows.map { it.kind })
        assertEquals(0f, timerPlan.rows[1].gapBeforeDp, 0f)

        // A wing has no body to move the name into.
        val wing = IslandCards.plan(content(IslandTemplate.STATUS, IslandAccessory.Label("54%")), IslandPresentation.ALERT, 300f, headerWidthDp = 10f)
        assertTrue(wing.isWing)
        assertFalse(wing.labelInBody)
    }

    @Test
    fun theCameraRowAlwaysCarriesTheLiveDetail() {
        // An incoming call says so beside the camera, not under the name.
        val call = IslandCards.plan(content(IslandTemplate.CALL, subtitle = "Incoming call"), IslandPresentation.EXPANDED, 300f)
        assertEquals(IslandAccessory.Label("Incoming call"), call.value)
        assertNull(call.text)
        assertEquals("Title", call.title)
        // Beside a wide notch it would be shrunk to nothing, so there it stays under the name.
        val notched = IslandCards.plan(content(IslandTemplate.CALL, subtitle = "Incoming call"), IslandPresentation.EXPANDED, 300f, headerValueWidthDp = 40f)
        assertEquals(IslandAccessory.None, notched.value)
        assertEquals("Incoming call", notched.text)

        // An amount that is not known keeps its spinner.
        val unknown = IslandCards.plan(
            content(IslandTemplate.PROGRESS, IslandAccessory.Ring(IslandProgress.Indeterminate), progress = IslandProgress.Indeterminate, subtitle = "This can take a minute or two"),
            IslandPresentation.EXPANDED,
            300f,
        )
        assertEquals(IslandAccessory.Ring(IslandProgress.Indeterminate), unknown.value)

        // A message with nothing else to show says when it came.
        val message = content(IslandTemplate.MESSAGE, subtitle = "Running ten minutes late, save me a seat")
        assertNull(IslandCards.plan(message, IslandPresentation.EXPANDED, 300f).postedAtMillis)
        val dated = message.copy(details = dev.luinbytes.dynamicisland.core.IslandDetails(postedAtMillis = 1_000L))
        assertEquals(1_000L, IslandCards.plan(dated, IslandPresentation.EXPANDED, 300f).postedAtMillis)
        assertNull(
            "a value of its own comes first",
            IslandCards.plan(dated.copy(accessory = IslandAccessory.Label("3 new")), IslandPresentation.EXPANDED, 300f).postedAtMillis,
        )

        assertEquals("now", IslandCards.agoLabel(-5L))
        assertEquals("now", IslandCards.agoLabel(59_999L))
        assertEquals("1m", IslandCards.agoLabel(60_000L))
        assertEquals("59m", IslandCards.agoLabel(59 * 60_000L + 59_000L))
        assertEquals("1h", IslandCards.agoLabel(60 * 60_000L))
        assertEquals("23h", IslandCards.agoLabel(24 * 60 * 60_000L - 1L))
        assertEquals("2d", IslandCards.agoLabel(2 * 24 * 60 * 60_000L))
    }

    @Test
    fun aPopUpCutShortSaysItCanBePulledOpen() {
        val long = content(IslandTemplate.MESSAGE, subtitle = "Running ten minutes late, save me a seat near the window if you can. ".repeat(3))
        assertTrue(IslandCards.plan(long, IslandPresentation.ALERT, 300f).hasMore)
        assertFalse("pulled open, there is no more to pull", IslandCards.plan(long, IslandPresentation.ALERT, 300f, opened = true).hasMore)
        assertFalse("a card is not pulled", IslandCards.plan(long, IslandPresentation.EXPANDED, 300f).hasMore)
        val short = content(IslandTemplate.MESSAGE, subtitle = "On my way, see you there soon")
        assertFalse(IslandCards.plan(short, IslandPresentation.ALERT, 300f).hasMore)
    }

    @Test
    fun rowsKeepTheSameBlackAroundABar() {
        val bar = content(IslandTemplate.PROGRESS, progress = IslandProgress.Fraction(0.5f), subtitle = "Almost there, hold on a little longer")
        val plain = IslandCards.plan(bar, IslandPresentation.EXPANDED, 300f)
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.PROGRESS), plain.rows.map { it.kind })
        assertEquals(IslandSizing.CARD_BOTTOM_PAD_DP, plain.bottomPadDp, 0f)

        // Buttons under a bar sit 10 dp below it to the eye: part of that is their touch slack.
        val buttons = IslandCards.plan(
            bar.copy(actions = listOf(IslandAction("a", "Pause"), IslandAction("b", "Cancel"))),
            IslandPresentation.EXPANDED,
            300f,
        )
        val slack = (IslandCards.TOUCH_ROW_DP - IslandCards.PILL_BUTTON_DP) / 2f
        assertEquals(IslandCards.BAR_TO_BUTTONS_DP, buttons.rows.last().gapBeforeDp + slack, 0f)
    }

    @Test
    fun aPopUpPulledOpenGivesItsTextUpToFourLines() {
        val sentence = "Running ten minutes late, save me a seat near the window if you can. "
        fun lines(text: String, opened: Boolean, width: Float = 300f) = IslandCards.plan(
            content(IslandTemplate.MESSAGE, subtitle = text),
            IslandPresentation.ALERT,
            bodyWidthDp = width,
            opened = opened,
        ).textLines

        assertEquals("a glance is one line", 1, lines(sentence.repeat(6), opened = false))
        assertEquals(4, lines(sentence.repeat(6), opened = true))
        assertEquals("only the lines it needs", 2, lines(sentence, opened = true))
        assertEquals(1, lines("On my way, see you there soon", opened = true))
        assertEquals("line breaks count", 3, lines("One\nTwo\nThree", opened = true))
        assertEquals(4, lines("1\n2\n3\n4\n5\n6", opened = true))

        // The card grows by exactly the lines it gained.
        val glance = IslandSizing.request(IslandPresentation.ALERT, content(IslandTemplate.MESSAGE, subtitle = sentence.repeat(6)), 0, bodyWidthDp = 300f)
        val opened = IslandSizing.request(IslandPresentation.ALERT, content(IslandTemplate.MESSAGE, subtitle = sentence.repeat(6)), 0, bodyWidthDp = 300f, opened = true)
        assertEquals(3 * IslandSizing.TEXT_LINE_SP, opened.bodyHeightDp - glance.bodyHeightDp, 0.01f)
    }

    @Test
    fun lockedContentIsAlwaysAWing() {
        val private = IslandContent(
            template = IslandTemplate.MESSAGE,
            icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
            accent = 0,
            title = "Priya",
            subtitle = "A long private message that would need a card of its own to show",
            appLabel = "Messages",
            actions = listOf(IslandAction("reply", "Reply")),
            sensitive = true,
        )
        for (mode in listOf(IslandPresentation.ALERT, IslandPresentation.EXPANDED)) {
            val open = IslandCards.plan(private, mode, bodyWidthDp = 300f)
            assertFalse(open.isWing)
            val locked = IslandCards.plan(private.forDisplay(locked = true), mode, bodyWidthDp = 300f, redacted = true)
            assertTrue("$mode", locked.isWing)
            assertEquals("Messages", locked.label)
            assertNull(locked.title)
            assertNull(locked.text)
            assertTrue(IslandSizing.request(mode, private.forDisplay(locked = true), 0, redacted = true).isWing)
            // One wording wherever a locked message shows: how many, never the word "Locked".
            assertEquals("$mode", IslandAccessory.Label(IslandCards.NEW_LABEL), locked.value)
        }
        // Anything that is not a message has no count to give, so it shows a lock.
        val download = private.copy(template = IslandTemplate.PROGRESS).forDisplay(locked = true)
        assertEquals(
            IslandAccessory.Glyph(IslandGlyph.LOCK),
            IslandCards.plan(download, IslandPresentation.EXPANDED, 300f, redacted = true).value,
        )
        assertEquals(
            IslandAccessory.Label(IslandCards.NEW_LABEL),
            IslandCards.plan(download, IslandPresentation.ALERT, 300f, redacted = true).value,
        )
    }

    @Test
    fun nothingIsSaidTwiceInACard() {
        // The value that is already the text moves to the header and the text line goes.
        val torch = IslandCards.plan(
            content(IslandTemplate.STATUS, IslandAccessory.Label("On"), subtitle = "On", actions = true),
            IslandPresentation.EXPANDED,
            bodyWidthDp = 300f,
        )
        assertEquals("Title", torch.label)
        assertNull("the header already carries the title", torch.title)
        assertNull("the header already carries the value", torch.text)
        assertEquals(IslandAccessory.Label("On"), torch.value)
        // With nothing left for the body, its one button joins the camera row as well.
        assertTrue(torch.rows.isEmpty())
        assertEquals("a", torch.chip?.id)

        // The percentage sits beside the camera, so a text that opens with it gives it up.
        val download = IslandCards.plan(
            content(
                IslandTemplate.PROGRESS,
                IslandAccessory.Ring(IslandProgress.Fraction(0.62f)),
                progress = IslandProgress.Fraction(0.62f),
                subtitle = "62% of 1.4 GB, about two minutes left",
            ),
            IslandPresentation.EXPANDED,
            bodyWidthDp = 300f,
        )
        assertEquals(IslandAccessory.Label("62%"), download.value)
        assertEquals("1.4 GB, about two minutes left", download.text)
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.PROGRESS), download.rows.map { it.kind })

        // Spelt out anywhere else in the text, the percentage is not repeated beside the camera.
        val spelt = IslandCards.plan(
            content(
                IslandTemplate.PROGRESS,
                IslandAccessory.Ring(IslandProgress.Fraction(0.62f)),
                progress = IslandProgress.Fraction(0.62f),
                subtitle = "Now at 62% of 1.4 GB",
            ),
            IslandPresentation.EXPANDED,
            bodyWidthDp = 300f,
        )
        assertEquals(IslandAccessory.None, spelt.value)
        assertEquals("Now at 62% of 1.4 GB", spelt.text)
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
        val widest = GeometryFixtures.requests.maxOf { it.trailingDp }
        for (scale in listOf(0.85f, 1f, 1.15f, 2f)) {
            for (accessory in accessories) {
                val width = IslandSizing.accessoryWidthDp(accessory, scale)
                assertTrue("$accessory -> $width", width in 0f..widest)
                if (accessory != IslandAccessory.None) assertTrue("$accessory -> $width", width >= 14f)
            }
        }
        val tallest = GeometryFixtures.requests.maxOf { it.bodyHeightDp }
        for (template in IslandTemplate.values()) {
            for (actions in listOf(false, true)) {
                for (progress in listOf(null, IslandProgress.Fraction(0.3f))) {
                    for (scale in listOf(1f, 2f)) {
                        val sample = content(template, actions = actions, progress = progress, subtitle = "A line of text. ".repeat(12))
                        val plan = IslandCards.plan(sample, IslandPresentation.EXPANDED, bodyWidthDp = 260f, fontScale = scale)
                        assertTrue("$template -> ${plan.bodyHeightDp}", plan.bodyHeightDp in 0f..tallest)
                        // Hugging: the body is exactly its rows and the gaps between them.
                        assertEquals(plan.rows.sumOf { (it.heightDp + it.gapBeforeDp).toDouble() }.toFloat(), plan.bodyHeightDp, 0.01f)
                        assertTrue(plan.rows.all { it.heightDp > 0f && it.gapBeforeDp in 0f..IslandSizing.ROW_GAP_DP })
                        assertEquals(0f, plan.rows.firstOrNull()?.gapBeforeDp ?: 0f, 0f)
                        assertTrue(plan.bottomPadDp in 0f..IslandSizing.CARD_BOTTOM_PAD_DP)
                    }
                }
            }
        }
    }
}
