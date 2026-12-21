package dev.luinbytes.dynamicisland.core

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** On a locked phone each row of the unread stack shows what its pop up would have shown there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UnreadRedactionTest {
    private val photo = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    private fun row(id: String, name: String, private: Boolean) = IslandUnread(
        id,
        IslandContent(
            template = IslandTemplate.MESSAGE,
            icon = IslandIcon.Image(photo, circular = true),
            accent = IslandPalette.INFO,
            title = name,
            subtitle = "Running late",
            appLabel = "Chat",
            sensitive = private,
            details = IslandDetails(appIcon = IslandIcon.Glyph(IslandGlyph.MESSAGE)),
        ),
    )

    private val stack = IslandContent(
        template = IslandTemplate.UNREAD,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = "2 unread",
        actions = listOf(IslandAction("unread-reply:1", "Reply to Mia", needsUnlock = true), IslandAction("unread-clear", "Clear")),
        unread = listOf(row("unread:1", "Mia", private = true), row("unread:2", "Jordan", private = false)),
    )

    @Test
    fun unlockedEverythingShows() {
        assertSame(stack, stack.forDisplay(locked = false))
    }

    @Test
    fun lockedAPrivateRowIsItsAppAndNothingElse() {
        val mia = stack.forDisplay(locked = true).unread[0].content
        assertEquals("Chat", mia.title)
        assertNull(mia.subtitle)
        assertFalse("the photo says who it is", mia.icon is IslandIcon.Image)
        assertNull(mia.details)
    }

    @Test
    fun lockedAPublicRowKeepsItsWords() {
        val jordan = stack.forDisplay(locked = true).unread[1].content
        assertEquals("Jordan", jordan.title)
        assertEquals("Running late", jordan.subtitle)
        assertTrue(jordan.icon is IslandIcon.Image)
    }

    @Test
    fun lockedReplyGoesAndClearStays() {
        assertEquals(listOf("unread-clear"), stack.forDisplay(locked = true).actions.map { it.id })
    }

    @Test
    fun aStackThatIsPrivateAsAWholeKeepsNoRows() {
        assertTrue(stack.copy(sensitive = true).forDisplay(locked = true).unread.isEmpty())
    }
}
