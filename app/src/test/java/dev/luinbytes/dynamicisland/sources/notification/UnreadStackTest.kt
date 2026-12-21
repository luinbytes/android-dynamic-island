package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadStackTest {
    private fun facts(key: String, category: String? = Notification.CATEGORY_MESSAGE) =
        NotificationFacts(key = key, packageName = "com.example.chat", category = category)

    private fun said(name: String, text: String = "Hi") = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = name,
        subtitle = text,
    )

    private fun UnreadStack.add(key: String, name: String, text: String = "Hi") = add(key, "com.example.chat", facts(key), said(name, text))

    private fun names(stack: UnreadStack) = stack.content()?.unread?.map { it.content.title }.orEmpty()

    @Test
    fun theMostRecentComesFirst() {
        val stack = UnreadStack()
        stack.add("a", "Sam")
        stack.add("b", "Jordan")
        stack.add("c", "Mia")
        assertEquals(listOf("Mia", "Jordan", "Sam"), names(stack))
    }

    @Test
    fun aConversationThatGoesByAgainMovesToTheFrontKeepsItsIdAndShowsItsNewWords() {
        val stack = UnreadStack()
        val first = stack.add("a", "Sam", "Hi")
        stack.add("b", "Jordan")
        val again = stack.add("a", "Sam", "Are you there?")
        assertEquals(first.id, again.id)
        assertEquals(listOf("Sam", "Jordan"), names(stack))
        assertEquals("Are you there?", stack.content()!!.unread[0].content.subtitle)
    }

    @Test
    fun theOldestGoesWhenThereAreTooMany() {
        val stack = UnreadStack(limit = 2)
        stack.add("a", "Sam")
        stack.add("b", "Jordan")
        stack.add("c", "Mia")
        assertEquals(listOf("Mia", "Jordan"), names(stack))
        assertFalse("a" in stack)
    }

    @Test
    fun theCardCountsTheConversationsAndOffersReplyToTheFirstAndClear() {
        val stack = UnreadStack()
        stack.add("a", "Sam")
        val mia = stack.add("b", " Mia ")
        val content = stack.content()!!
        assertEquals(IslandTemplate.UNREAD, content.template)
        assertEquals("2 unread", content.title)
        val reply = content.actions[0]
        assertEquals("Reply to Mia", reply.label)
        assertEquals(UnreadStack.REPLY_PREFIX + mia.id, reply.id)
        assertEquals(IslandActionRole.PRIMARY, reply.role)
        assertTrue("a name is never on a locked phone's button", reply.needsUnlock)
        assertEquals(UnreadStack.ACTION_CLEAR, content.actions[1].id)
        assertEquals(listOf(mia.id, stack.row("a")!!.id), content.unread.map { it.id })
    }

    @Test
    fun onlyTheRowsTheRuleLetsThroughAreShownAndCounted() {
        val stack = UnreadStack()
        stack.add("a", "Sam")
        stack.add("b", "Mia")
        val content = stack.content(shows = { it.key == "a" })!!
        assertEquals("1 unread", content.title)
        assertEquals("Reply to Sam", content.actions[0].label)
        assertNull(stack.content(shows = { false }))
    }

    @Test
    fun eachRowIsMarkedPrivateByTheRuleOfNow() {
        val stack = UnreadStack()
        stack.add("a", "Sam")
        assertTrue(stack.content(sensitive = { true })!!.unread[0].content.sensitive)
        assertFalse(stack.content(sensitive = { false })!!.unread[0].content.sensitive)
    }

    @Test
    fun updateChangesTheWordsInPlace() {
        val stack = UnreadStack()
        stack.add("a", "Sam")
        stack.add("b", "Mia")
        assertTrue(stack.update("a", content = said("Sam", "Edited")))
        assertFalse("nothing changed", stack.update("a", content = said("Sam", "Edited")))
        assertFalse("not here", stack.update("z", content = said("Zed")))
        assertEquals(listOf("Mia", "Sam"), names(stack))
        assertEquals("Edited", stack.content()!!.unread[1].content.subtitle)
    }

    @Test
    fun removeAndClear() {
        val stack = UnreadStack()
        stack.add("a", "Sam")
        stack.add("b", "Mia")
        assertTrue(stack.remove("a"))
        assertFalse(stack.remove("a"))
        assertTrue(stack.clear())
        assertFalse(stack.clear())
        assertNull(stack.content())
    }

    @Test
    fun onlyMessagesFromSomeoneAreConversations() {
        assertTrue(UnreadStack.isConversation(facts("a")))
        assertTrue(UnreadStack.isConversation(facts("a", category = null).copy(isConversation = true)))
        assertTrue(UnreadStack.isConversation(facts("a", category = null).copy(template = NotificationFacts.TEMPLATE_MESSAGING)))
        assertFalse(UnreadStack.isConversation(facts("a", category = Notification.CATEGORY_PROMO)))
        assertFalse(UnreadStack.isConversation(facts("a", category = null)))
    }
}
