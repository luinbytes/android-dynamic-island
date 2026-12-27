package dev.luinbytes.dynamicisland.sources.notification

import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.IslandUnread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which notifications share a card, and which card gets the answers. */
class NotificationShadeTest {
    private val yes = NotificationShade.Answer("Yes", ready = true)

    private fun item(app: String, title: String, at: Long, clearable: Boolean = true, answers: List<NotificationShade.Answer> = emptyList()) =
        NotificationShade.Item(
            key = "$app:$title",
            app = app,
            group = app,
            summary = false,
            postedAt = at,
            clearable = clearable,
            private = false,
            content = IslandContent(IslandTemplate.MESSAGE, IslandIcon.App(app), IslandPalette.INFO, title),
            answers = answers,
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
        assertEquals("only what may go", listOf("mail:Old"), shade.clearing(listOf(shade.rows.first())))
    }

    @Test
    fun theFirstCardWhoseNewestCanBeAnsweredHasTheAnswers() {
        val rows = show(
            item("mail", "New", 9),
            item("mail", "Old", 1, answers = listOf(yes)),
            item("chat", "Mia", 5, answers = listOf(yes)),
            item("sms", "Sam", 7, answers = listOf(yes)),
        )
        assertEquals(listOf("New x2 []", "Mia x1 [Yes]", "Sam x1 []"), rows.told())
    }

    @Test
    fun anAnsweredCardKeepsThePlaceUntilItsAppPostsAgainOrItGoes() {
        val mia = item("chat", "Mia", 5, answers = listOf(yes))
        val sam = item("sms", "Sam", 7, answers = listOf(yes))
        val button = show(mia, sam).first().content.actions.single().id
        shade.answered(shade.answer(button)!!.first)

        assertEquals(listOf("Mia x1 []", "Sam x1 []"), show(mia, sam).told())
        assertNull(shade.answer(button))
        assertEquals(listOf("Mia x1 [Yes]", "Sam x1 []"), show(item("chat", "Mia", 8, answers = listOf(yes)), sam).told())
        assertEquals(listOf("Sam x1 [Yes]"), show(sam).told())
    }
}
