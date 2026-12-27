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
import dev.luinbytes.dynamicisland.core.IslandUnread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list on the notifications card: how tall each card is, how many show and how many are left to scroll to. */
class NotificationsPlanTest {
    private fun note(title: String = "Mia", text: String? = "Running late", app: String? = "Chat", count: Int = 1, open: Boolean = false, long: String? = null, answers: List<String> = emptyList()) =
        IslandUnread(
            id = title,
            content = IslandContent(
                template = IslandTemplate.MESSAGE,
                icon = IslandIcon.App("com.chat"),
                accent = IslandPalette.INFO,
                title = title,
                subtitle = text,
                appLabel = app,
                actions = if (open) listOf(IslandAction("reply", "Reply"), IslandAction("read", "Mark as read")) else emptyList(),
                reply = IslandReply("reply", suggestions = answers).takeIf { open },
                details = IslandDetails(postedAtMillis = 1L, longText = long).takeIf { app != null },
            ),
            count = count,
            open = open,
        )

    private fun plan(vararg notes: IslandUnread, clear: Boolean = true, scale: Float = 1f, room: Float = Float.MAX_VALUE, header: Float = Float.MAX_VALUE, composing: Boolean = false): CardPlan = IslandCards.plan(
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
        composing = composing,
        bodyRoomDp = room,
    )

    private fun CardPlan.shown() = rows.first { it.kind == CardRowKind.NOTIFICATIONS }.item

    private fun height(note: IslandUnread) = plan(note).notes.single().heightDp

    private val essay = "All of what it has to say, which is a good deal more than one line of a card can hold. ".repeat(12)

    @Test
    fun aCardGrowsForALongTitleAndForTheEdgesUnderAStackAndNotForWhatItSays() {
        val plain = height(note())
        assertEquals(plain + IslandCards.NOTE_TITLE_LINE_SP, height(note(title = "codex-connector wrote a long review of it all")), 0.01f)
        assertEquals(plain + IslandCards.NOTE_STACK_DP, height(note(count = 3)), 0.01f)
        assertEquals("one line of it", plain, height(note(text = essay, long = essay)), 0.01f)
        assertTrue("with its words hidden", height(note(text = null, app = null)) in IslandCards.NOTE_FACE_DP..plain)
    }

    @Test
    fun anExpandedCardHasRoomForAllItSaysAndForItsAnswersAndButtons() {
        val plain = height(note())
        val short = height(note(open = true))
        assertTrue("$plain to $short", short >= plain + IslandCards.PILL_BUTTON_DP)
        assertTrue(height(note(open = true, answers = listOf("Yes"))) >= short + IslandCards.REPLY_CHIP_DP)
        val long = plan(note(open = true, long = essay)).notes.single()
        assertEquals(essay.trim(), long.text)
        assertEquals(IslandCards.NOTE_OPEN_LINES, long.textLines)
        assertEquals(short + (IslandCards.NOTE_OPEN_LINES - 1) * IslandSizing.TEXT_LINE_SP, long.heightDp, 0.01f)
        assertEquals("the picture and the arrow stay where they were", plan(note()).notes.single().topDp, long.topDp, 0.01f)
    }

    @Test
    fun onlyAnExpandedCardHasTheNoteOfItsHeader() {
        fun noted(open: Boolean, header: String = "work@example.com") = note(open = open).let { row ->
            row.copy(content = row.content.copy(details = row.content.details!!.copy(headerText = header)))
        }
        assertNull(plan(noted(open = false)).notes.single().note)
        assertEquals("work@example.com", plan(noted(open = true)).notes.single().note)
        assertNull("nothing is said twice", plan(noted(open = true, header = "Mia")).notes.single().note)
        assertEquals(height(note(open = true)), height(noted(open = true)), 0.01f)
    }

    @Test
    fun theReplyFieldTakesThePlaceOfTheButtonsAndTheCardKeepsItsSize() {
        val note = note(open = true, answers = listOf("Yes"))
        val typing = plan(note, note("b"), composing = true)
        assertEquals(listOf(true, false), typing.notes.map { it.composing })
        assertEquals(plan(note, note("b")).rows, typing.rows)
    }

    @Test
    fun whereRoomIsShortAnExpandedCardGivesUpLinesAndThenItsAnswersAndNeverItsButtons() {
        val notes = arrayOf(note("a"), note("b", open = true, long = essay, answers = listOf("Yes")), note("c"), note("d"), note("e"))
        var before = 0
        for (clear in listOf(false, true)) for (scale in listOf(0.85f, 1f, 1.15f)) {
            for (count in 2..notes.size) for (room in 240..700 step 3) {
                val some = notes.take(count).toTypedArray()
                val plan = plan(*some, clear = clear, scale = scale, room = room.toFloat())
                val case = "clear=$clear scale=$scale count=$count room=$room"
                val open = plan.notes[1]
                assertTrue("$case: ${open.heightDp} in ${plan.listDp}", !clear || open.heightDp <= plan.listDp + 0.6f)
                assertTrue("$case body=${plan.bodyHeightDp}", plan.bodyHeightDp <= room + 0.5f)
                assertTrue(case, open.textLines >= 1 && open.buttons.size == 2)
                assertTrue("$case: answers go only after the lines have", open.chips.isNotEmpty() || open.textLines <= 3)
                val again = plan(*some, clear = clear, scale = scale, room = plan.bodyHeightDp)
                assertEquals(case, plan.notes, again.notes)
                assertEquals(case, plan.bodyHeightDp, again.bodyHeightDp, 0.6f)
                before = maxOf(before, open.textLines)
            }
        }
        assertEquals(IslandCards.NOTE_OPEN_LINES, before)
    }

    @Test
    fun theListKeepsItsHeightAsACardInItGrows() {
        val rest = arrayOf(note("b"), note("c"), note("d"), note("e"), note("f"))
        assertTrue(plan(note("a", open = true), *rest).listDp >= plan(note("a"), *rest).listDp - IslandCards.NOTE_FACE_DP)
        assertEquals("a list that shows whole grows with it", height(note("a", open = true)) - height(note("a")), plan(note("a", open = true), note("b")).listDp - plan(note("a"), note("b")).listDp, 0.01f)
    }

    @Test
    fun anAnswerThatDoesNotFitIsLeftOutWhole() {
        val long = "I will call you back in a little while, promise"
        assertEquals(listOf("Yes", "No"), plan(note(open = true, answers = listOf("Yes", long, "No"))).notes.single().chips)
    }

    @Test
    fun theAppIsNotNamedTwice() {
        assertEquals("Chat", plan(note()).notes.single().app)
        assertNull(plan(note(title = "Chat")).notes.single().app)
    }

    @Test
    fun onlyWholeCardsShowAndTheRestAreCountedAsNotifications() {
        for (scale in listOf(0.85f, 1f, 1.15f)) {
            val plan = plan(note(), note("b", count = 3), note("c"), note("d", count = 2), note("e"), note("f"), scale = scale)
            val shown = plan.shown()
            assertTrue("scale=$scale shown=$shown", shown in 3..4)
            assertEquals(IslandCards.notesDp(plan.notes.take(shown)), plan.listDp, 0.01f)
            val list = IslandCards.notesDp(plan.notes.take(shown))
            assertTrue(list <= IslandCards.NOTES_DP)
            assertEquals(if (shown == 3) 4 else 2, IslandCards.notesBelow(plan.notes, list))
            assertEquals("scrolled to the end", 0, IslandCards.notesBelow(plan.notes, IslandCards.notesDp(plan.notes)))
        }
    }

    @Test
    fun aShortDisplayShowsFewerCardsButNeverNoneAndItsOwnHeightPlansTheSameAgain() {
        val notes = arrayOf(note("a"), note("b", count = 2), note("c"), note("d"), note("e"))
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
