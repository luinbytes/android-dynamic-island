package dev.luinbytes.dynamicisland.sources.notification

import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandReply
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.IslandUnread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which notifications share a card, and what the expanded one has on it. */
class NotificationShadeTest {
    private fun item(app: String, title: String, at: Long, clearable: Boolean = true) =
        NotificationShade.Item(
            key = "$app:$title",
            app = app,
            group = app,
            summary = false,
            postedAt = at,
            clearable = clearable,
            private = false,
            content = IslandContent(IslandTemplate.MESSAGE, IslandIcon.App(app), IslandPalette.INFO, title),
            open = IslandContent(
                IslandTemplate.MESSAGE, IslandIcon.App(app), IslandPalette.INFO, title,
                actions = listOf(IslandAction("action:0", "Reply"), IslandAction("action:1", "Mark as read")),
                reply = IslandReply("action:0", suggestions = listOf("Yes")),
            ),
        )

    private val shade = NotificationShade()

    private fun show(vararg items: NotificationShade.Item): List<IslandUnread> {
        shade.show(items.toList(), locked = false)
        return shade.content!!.unread
    }

    private fun List<IslandUnread>.told() = map { row -> "${row.content.title} x${row.count} ${row.content.actions.map { it.label }}" }

    @Test
    fun oneAppIsOneCardWithItsNewestOnTopAtThePlaceOfItsFirst() {
        val rows = show(item("mail", "Old", 1), item("chat", "Mia", 5), item("mail", "New", 9, clearable = false))
        assertEquals(listOf("New x2 []", "Mia x1 []"), rows.told())
        assertEquals("only what may go", listOf("mail:Old"), shade.clearing(listOf(shade.rows.first())).map { it.key })
    }

    @Test
    fun oneAtATimeIsExpandedAndOnlyThatOneHasButtons() {
        val items = arrayOf(item("chat", "Mia", 5), item("sms", "Sam", 7))
        assertEquals(listOf("Mia x1 []", "Sam x1 []"), show(*items).told())

        shade.expand(items[0])
        assertEquals(listOf("Mia x1 [Reply, Mark as read]", "Sam x1 []"), show(*items).told())
        shade.expand(items[1])
        assertEquals(listOf(false, true), show(*items).map { it.open })
        shade.fold()
        assertEquals(listOf("Mia x1 []", "Sam x1 []"), show(*items).told())
    }

    @Test
    fun aNewOneFromTheSameAppDoesNotCoverTheExpandedOne() {
        val mia = item("chat", "Mia", 5)
        shade.expand(mia)
        assertEquals(listOf("Sam x1 []", "Mia x1 [Reply, Mark as read]"), show(mia, item("chat", "Sam", 9)).told())
        show(item("sms", "Kim", 3))
        assertNull("nor does it wait for one that has gone", shade.expanded)
    }

    @Test
    fun aButtonIsFoundByTheIdItHasOnTheCardAndAReplyBelongsToItsPost() {
        val mia = item("chat", "Mia", 5)
        shade.expand(mia)
        val drawn = show(mia).single().content
        val (reply, read) = drawn.actions
        assertEquals("the field and the ready answers go through the Reply button", reply.id, drawn.reply!!.actionId)
        assertEquals("action:0", shade.button(reply.id)!!.second)
        assertEquals("action:1", shade.button(read.id)!!.second)

        val newer = show(item("chat", "Mia", 8)).single().content
        assertNull("an answer to the older post", shade.button(reply.id))
        assertEquals("the same button still", read.id, newer.actions[1].id)
    }

    @Test
    fun oneThatWasAnsweredTakesNoSecondAnswerUntilItsAppPostsAgain() {
        val mia = item("chat", "Mia", 5)
        shade.expand(mia)
        show(mia)
        shade.answered(mia)

        val answered = show(mia).single()
        assertEquals("Mia x1 [Mark as read]", listOf(answered).told().single())
        assertNull(answered.content.reply)
        assertEquals(listOf("Mia x1 [Reply, Mark as read]"), show(item("chat", "Mia", 8)).told())
    }
}
