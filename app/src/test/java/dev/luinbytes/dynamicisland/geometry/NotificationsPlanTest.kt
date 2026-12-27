package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.IslandUnread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list on the notifications card: how tall each card is, how many show and how many are left to scroll to. */
class NotificationsPlanTest {
    private fun note(title: String = "Mia", text: String? = "Running late", app: String? = "Chat", count: Int = 1, answers: List<String> = emptyList()) =
        IslandUnread(
            id = title,
            content = IslandContent(
                template = IslandTemplate.MESSAGE,
                icon = IslandIcon.App("com.chat"),
                accent = IslandPalette.INFO,
                title = title,
                subtitle = text,
                appLabel = app,
                actions = answers.map { IslandAction(it, it) },
                details = IslandDetails(postedAtMillis = 1L).takeIf { app != null },
            ),
            count = count,
        )

    private fun plan(vararg notes: IslandUnread, clear: Boolean = true, scale: Float = 1f, room: Float = Float.MAX_VALUE, header: Float = Float.MAX_VALUE): CardPlan = IslandCards.plan(
        IslandContent(
            template = IslandTemplate.NOTIFICATIONS,
            icon = IslandIcon.Glyph(IslandGlyph.BELL),
            accent = IslandPalette.WHITE,
            title = "Notifications",
            actions = listOfNotNull(IslandAction("clear", "Clear all").takeIf { clear }),
            unread = notes.toList(),
        ),
        IslandPresentation.EXPANDED,
        bodyWidthDp = 340f,
        fontScale = scale,
        headerWidthDp = header,
        bodyRoomDp = room,
    )

    private fun CardPlan.shown() = rows.first { it.kind == CardRowKind.NOTIFICATIONS }.item

    private fun height(note: IslandUnread) = plan(note).notes.single().heightDp

    @Test
    fun aCardGrowsForAnswersForALongTitleAndForTheEdgesUnderAStack() {
        val plain = height(note())
        assertTrue(height(note(answers = listOf("Reply"))) >= plain + IslandCards.REPLY_CHIP_DP)
        assertEquals(plain + IslandCards.NOTE_TITLE_LINE_SP, height(note(title = "codex-connector wrote a long review of it all")), 0.01f)
        assertEquals(plain + IslandCards.NOTE_STACK_DP, height(note(count = 3)), 0.01f)
        assertTrue("with its words hidden", height(note(text = null, app = null)) in IslandCards.NOTE_FACE_DP..plain)
    }

    @Test
    fun anAnswerThatDoesNotFitIsLeftOutWhole() {
        val long = "I will call you back in a little while"
        assertEquals(listOf("Reply", "Yes"), plan(note(answers = listOf("Reply", long, "Yes"))).notes.single().buttons.map { it.label })
    }

    @Test
    fun theAppIsNotNamedTwice() {
        assertEquals("Chat", plan(note()).notes.single().app)
        assertNull(plan(note(title = "Chat")).notes.single().app)
    }

    @Test
    fun onlyWholeCardsShowAndTheRestAreCountedAsNotifications() {
        for (scale in listOf(0.85f, 1f, 1.15f)) {
            val plan = plan(note(answers = listOf("Reply")), note("b", count = 3), note("c"), note("d", count = 2), note("e"), note("f"), scale = scale)
            val shown = plan.shown()
            assertTrue("scale=$scale shown=$shown", shown in 3..4)
            val list = IslandCards.notesDp(plan.notes.take(shown))
            assertTrue(list <= IslandCards.NOTES_DP)
            assertEquals(if (shown == 3) 4 else 2, IslandCards.notesBelow(plan.notes, list))
            assertEquals("scrolled to the end", 0, IslandCards.notesBelow(plan.notes, IslandCards.notesDp(plan.notes)))
        }
    }

    @Test
    fun aShortDisplayShowsFewerCardsButNeverNoneAndItsOwnHeightPlansTheSameAgain() {
        val notes = arrayOf(note("a", answers = listOf("Reply")), note("b", count = 2), note("c"), note("d"), note("e"))
        for (clear in listOf(false, true)) for (header in listOf(Float.MAX_VALUE, 10f)) for (scale in listOf(0.85f, 1f, 1.15f)) {
            for (count in 1..notes.size) for (room in 180..460 step 3) {
                val some = notes.take(count).toTypedArray()
                val plan = plan(*some, clear = clear, scale = scale, room = room.toFloat(), header = header)
                val case = "clear=$clear header=$header scale=$scale count=$count room=$room"
                assertTrue(case, plan.shown() >= 1)
                assertTrue("$case body=${plan.bodyHeightDp}", plan.shown() == 1 || plan.bodyHeightDp <= room + 0.5f)
                assertEquals(case, plan.rows, plan(*some, clear = clear, scale = scale, room = plan.bodyHeightDp, header = header).rows)
            }
        }
        assertTrue(plan(*notes, room = 260f).shown() < plan(*notes).shown())
    }

    @Test
    fun withNothingToClearAndNothingBelowThereIsNoRowUnderTheList() {
        assertEquals(IslandCards.TOUCH_ROW_DP, plan(note()).rows.last().heightDp - plan(note(), clear = false).rows.last().heightDp, 0.01f)
    }
}
