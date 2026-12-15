package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandReply
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.forDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The row of ready answers in the plan of a pulled open message. Plain JVM: no platform calls. */
class ReplyChipsPlanTest {
    private val long = "Running ten minutes late, save me a seat near the window if you can and order me a flat white. " +
        "If the queue is long just get whatever is quick and I will sort myself out when I get there, thanks a lot"

    private fun message(
        vararg suggestions: String = arrayOf("On my way", "Sounds good", "Can't talk now"),
        text: String = "Running ten minutes late",
        buttons: Int = 2,
        appLabel: String = "Messages",
    ) = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = "Priya Raman",
        subtitle = text,
        appLabel = appLabel,
        actions = listOf(IslandAction("action:0", "Reply"), IslandAction("action:1", "Mark as read"), IslandAction("action:2", "Mute")).take(buttons),
        details = IslandDetails(postedAtMillis = 1L),
        reply = IslandReply("action:0", suggestions = suggestions.toList()),
    )

    private fun plan(
        content: IslandContent,
        widthDp: Float = 360f,
        opened: Boolean = true,
        mode: IslandPresentation = IslandPresentation.ALERT,
        fontScale: Float = 1f,
        headerWidthDp: Float = Float.MAX_VALUE,
    ) = IslandCards.plan(content, mode, widthDp, fontScale, opened = opened, headerWidthDp = headerWidthDp)

    private fun CardPlan.kinds() = rows.map { it.kind }

    @Test
    fun answersShowOnlyOnceThePopUpIsPulledOpen() {
        val content = message()
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.CHIPS, CardRowKind.ACTIONS), plan(content).kinds())
        assertEquals(listOf("On my way", "Sounds good", "Can't talk now"), plan(content).chips)

        val glance = plan(content, opened = false)
        assertFalse(CardRowKind.CHIPS in glance.kinds())
        assertTrue(glance.chips.isEmpty())
        val card = plan(content, opened = false, mode = IslandPresentation.EXPANDED)
        assertFalse("never on the card of a running activity", CardRowKind.CHIPS in card.kinds())
    }

    @Test
    fun aMessageWithoutAnswersIsPlannedAsBefore() {
        val without = message().copy(reply = null)
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.ACTIONS), plan(without).kinds())
        val none = message().copy(reply = IslandReply("action:0"))
        assertEquals(plan(without), plan(none))
    }

    @Test
    fun anAnswerThatDoesNotFitIsLeftOutWholeAndAShorterOneAfterItStillShows() {
        val content = message("On my way", "I will call you back in a few minutes", "OK")
        val wide = plan(content, widthDp = 520f)
        assertEquals(3, wide.chips.size)
        val narrow = plan(content, widthDp = 200f)
        assertEquals(listOf("On my way", "OK"), narrow.chips)
        val used = narrow.chips.sumOf { IslandCards.replyChipWidthDp(it).toDouble() } + IslandCards.REPLY_CHIP_GAP_DP
        assertTrue("$used", used <= 200.5)
    }

    @Test
    fun withNoRoomForAnyAnswerThereIsNoRowAndTheTextKeepsItsFourLines() {
        val content = message("I will call you back in a few minutes", text = long)
        val narrow = plan(content, widthDp = 120f)
        assertTrue(narrow.chips.isEmpty())
        assertFalse(CardRowKind.CHIPS in narrow.kinds())
        assertEquals(IslandCards.OPENED_TEXT_LINES, narrow.textLines)
    }

    @Test
    fun theTextGivesUpOneLineToTheAnswers() {
        assertEquals(IslandCards.OPENED_TEXT_LINES_WITH_CHIPS, plan(message(text = long)).textLines)
        assertEquals(IslandCards.OPENED_TEXT_LINES, plan(message(text = long).copy(reply = null)).textLines)
    }

    @Test
    fun theRowIsAFingerTallAndSitsCloseToItsNeighbours() {
        val rows = plan(message()).rows
        val chips = rows.single { it.kind == CardRowKind.CHIPS }
        assertEquals(IslandCards.REPLY_CHIP_ROW_DP, chips.heightDp, 0.01f)
        assertTrue("at least 40 dp to the finger", chips.heightDp >= 40f)
        // To the eye: the row's own slack above the pill plus the gap is the usual row gap.
        val slack = (IslandCards.REPLY_CHIP_ROW_DP - IslandCards.REPLY_CHIP_DP) / 2f
        assertEquals(IslandSizing.ROW_GAP_DP, chips.gapBeforeDp + slack, 0.01f)
        val buttons = rows.single { it.kind == CardRowKind.ACTIONS }
        val seen = slack + buttons.gapBeforeDp + (IslandCards.TOUCH_ROW_DP - IslandCards.PILL_BUTTON_DP) / 2f
        assertTrue("answers and buttons are $seen dp apart", seen in IslandSizing.ROW_GAP_DP..12f)
    }

    @Test
    fun answersAloneNeedNoButtonRow() {
        val only = message("Yes", "No", buttons = 0)
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.CHIPS), plan(only).kinds())
    }

    @Test
    fun aCardHuggedToItsAnswersPlansTheSameAnswersAgain() {
        val content = message("Yes", "No", "Call me", text = "Free?", buttons = 0)
        val first = plan(content, widthDp = 360f)
        val hug = IslandCards.hug(first, content)
        assertNotNull(hug)
        val again = plan(content, widthDp = hug!!.bodyDp)
        assertEquals(first.chips, again.chips)
        assertEquals(first.rows, again.rows)
    }

    @Test
    fun aLockedPhonePlansNoAnswers() {
        val shown = message().forDisplay(locked = true)
        assertFalse(CardRowKind.CHIPS in plan(shown).kinds())
    }

    @Test
    fun noPlanIsTallerThanTheRoomTheWindowKeepsForIt() {
        var tallest = 0f
        for (scale in listOf(0.85f, 1f, 1.15f, 1.5f, 2f)) {
            for (width in listOf(160f, 240f, 328f, 400f)) {
                for (buttons in 0..3) {
                    for (text in listOf("Short", long)) {
                        for (replies in listOf(true, false)) {
                            val content = message(text = text, buttons = buttons).let { if (replies) it else it.copy(reply = null) }
                            // The name leads the body where the camera leaves it no room: the tallest case.
                            for (header in listOf(Float.MAX_VALUE, 10f)) {
                                val body = plan(content, width, fontScale = scale, headerWidthDp = header).bodyHeightDp
                                tallest = maxOf(tallest, body)
                                assertTrue("scale=$scale width=$width buttons=$buttons replies=$replies body=$body", body <= IslandCards.MAX_BODY_DP)
                            }
                        }
                    }
                }
            }
        }
        assertTrue("the room is not kept far larger than anything needs: tallest=$tallest", tallest >= IslandCards.MAX_BODY_DP - 12f)
    }
}
