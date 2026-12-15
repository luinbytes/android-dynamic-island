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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reply field in the plan of a pulled open message. Plain JVM: no platform calls. */
class ReplyFieldPlanTest {
    private fun message(
        vararg suggestions: String = arrayOf("On my way", "Sounds good"),
        freeForm: Boolean = true,
        text: String = "Running ten minutes late",
        buttons: Int = 2,
    ) = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = "Priya Raman",
        subtitle = text,
        appLabel = "Messages",
        actions = listOf(IslandAction("action:0", "Reply"), IslandAction("action:1", "Mark as read")).take(buttons),
        details = IslandDetails(postedAtMillis = 1L),
        reply = IslandReply("action:0", freeForm = freeForm, suggestions = suggestions.toList()),
    )

    private fun plan(
        content: IslandContent,
        composing: Boolean,
        widthDp: Float = 360f,
        opened: Boolean = true,
        mode: IslandPresentation = IslandPresentation.ALERT,
        fontScale: Float = 1f,
    ) = IslandCards.plan(content, mode, widthDp, fontScale, opened = opened, composing = composing)

    private fun CardPlan.kinds() = rows.map { it.kind }

    @Test
    fun theFieldStandsWhereTheButtonsStoodAndTheAnswersStayAboveIt() {
        val content = message()
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.CHIPS, CardRowKind.ACTIONS), plan(content, composing = false).kinds())
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.CHIPS, CardRowKind.REPLY), plan(content, composing = true).kinds())
        assertEquals(plan(content, composing = false).chips, plan(content, composing = true).chips)
    }

    @Test
    fun theCardDoesNotChangeSizeBetweenButtonsAndField() {
        val long = "Running ten minutes late, save me a seat near the window if you can and order me a flat white. " +
            "If the queue is long just get whatever is quick"
        for (content in listOf(message(), message(suggestions = emptyArray()), message(text = long), message(buttons = 1))) {
            for (width in listOf(220f, 300f, 368f)) {
                for (scale in listOf(0.85f, 1f, 1.15f)) {
                    val buttons = plan(content, composing = false, widthDp = width, fontScale = scale)
                    val field = plan(content, composing = true, widthDp = width, fontScale = scale)
                    assertEquals("height at $width dp, scale $scale", buttons.bodyHeightDp, field.bodyHeightDp, 0.001f)
                    assertEquals(buttons.bottomPadDp, field.bottomPadDp, 0.001f)
                    assertEquals(buttons.rows.size, field.rows.size)
                    // Row for row the same place: only the kind of the last one differs.
                    buttons.rows.zip(field.rows).forEach { (a, b) ->
                        assertEquals(a.heightDp, b.heightDp, 0.001f)
                        assertEquals(a.gapBeforeDp, b.gapBeforeDp, 0.001f)
                    }
                    assertTrue(field.bodyHeightDp <= IslandCards.MAX_BODY_DP)
                }
            }
        }
    }

    @Test
    fun theFieldIsAsTallAsAFingerNeeds() {
        val row = plan(message(), composing = true).rows.last()
        assertEquals(CardRowKind.REPLY, row.kind)
        assertEquals(IslandCards.TOUCH_ROW_DP, row.heightDp, 0.001f)
    }

    @Test
    fun thereIsNoFieldWhereThereIsNothingToTypeInto() {
        val content = message()
        assertFalse("a glance", CardRowKind.REPLY in plan(content, composing = true, opened = false).kinds())
        assertFalse("the card of a running activity", CardRowKind.REPLY in plan(content, composing = true, mode = IslandPresentation.EXPANDED).kinds())
        assertFalse("an app that takes only its own answers", CardRowKind.REPLY in plan(message(freeForm = false), composing = true).kinds())
        assertFalse("no reply at all", CardRowKind.REPLY in plan(content.copy(reply = null), composing = true).kinds())
        val redacted = IslandCards.plan(content, IslandPresentation.ALERT, 360f, redacted = true, opened = true, composing = true)
        assertTrue("a locked private message stays a wing", redacted.isWing)
    }

    @Test
    fun aMessageThatIsOnlyItsReplyButtonGrowsACardForTheField() {
        val bare = message(suggestions = emptyArray(), buttons = 1).copy(title = "Messages", subtitle = null)
        assertTrue("one button and nothing to say rides in the camera row", plan(bare, composing = false).isWing)
        val field = plan(bare, composing = true)
        assertEquals(listOf(CardRowKind.REPLY), field.kinds())
        assertEquals(null, field.chip)
    }

    @Test
    fun everyPresetLaysTheFieldOutAtTheSizeOfTheButtons() {
        for ((name, display) in DevicePresets.all) {
            for (scale in listOf(1f, 1.15f)) {
                val sized = display.copy(fontScale = scale)
                val tuning = GeometryTuning()
                val mode = IslandPresentation.ALERT
                fun layout(composing: Boolean) = IslandGeometry.layout(
                    sized,
                    tuning,
                    IslandSizing.request(
                        mode = mode,
                        content = message(),
                        bubbleCount = 0,
                        bodyWidthDp = IslandGeometry.cardBodyWidthDp(sized, tuning, mode),
                        fontScale = scale,
                        opened = true,
                        headerWidthDp = IslandGeometry.cardHeaderWidthDp(sized, tuning, mode),
                        headerValueWidthDp = IslandGeometry.cardHeaderValueWidthDp(sized, tuning, mode),
                        composing = composing,
                    ),
                )
                assertEquals("$name at $scale", layout(false), layout(true))
            }
        }
    }
}
