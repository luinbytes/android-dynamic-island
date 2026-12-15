package dev.luinbytes.dynamicisland.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a locked phone may show and offer. [forDisplay] is the one place that decides. */
class IslandRedactionTest {
    private val open = IslandAction("open", "Open")
    private val needsUnlock = IslandAction("settings", "Settings", needsUnlock = true)
    private val picker = IslandAction("output", "Sound output", glyph = IslandGlyph.SPEAKER, needsUnlock = true)

    private val music = IslandContent(
        template = IslandTemplate.MEDIA,
        icon = IslandIcon.Glyph(IslandGlyph.MUSIC),
        accent = IslandPalette.MEDIA,
        title = "Song",
        subtitle = "Artist",
        appLabel = "Player",
        accessory = IslandAccessory.Waveform(animating = true, busy = true, tempo = 1.5f, seed = 7),
        actions = listOf(open, needsUnlock),
        output = picker,
        level = IslandLevel(4, 10),
    )

    private val message = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = "Sam",
        subtitle = "On my way",
        appLabel = "Messages",
        actions = listOf(IslandAction("0", "Reply", glyph = IslandGlyph.REPLY)),
        sensitive = true,
        reply = IslandReply("0", hint = "Message", suggestions = listOf("Yes", "No")),
    )

    @Test
    fun unlockedShowsEverythingAsItIs() {
        assertSame(music, music.forDisplay(locked = false))
        assertSame(message, message.forDisplay(locked = false))
    }

    @Test
    fun lockedPrivateContentLosesItsOutputLevelAndReply() {
        val everything = message.copy(output = picker, level = IslandLevel(1, 2))
        val shown = everything.forDisplay(locked = true)

        assertEquals("Messages", shown.title)
        assertNull(shown.subtitle)
        assertTrue(shown.actions.isEmpty())
        assertNull(shown.output)
        assertNull(shown.level)
        assertNull(shown.reply)
        assertEquals(shown, everything.redactedForLock())
    }

    @Test
    fun lockedPublicContentKeepsItsCardButLosesWhatNeedsAnUnlock() {
        val shown = music.forDisplay(locked = true)

        // The card itself is public: nothing about what is playing is hidden.
        assertEquals("Song", shown.title)
        assertEquals("Artist", shown.subtitle)
        assertEquals(music.accessory, shown.accessory)
        // Only the control that works on a locked phone stays.
        assertEquals(listOf(open), shown.actions)
        assertNull(shown.output)
        // A stranger holding the phone does not get to set the volume of the TV.
        assertNull(shown.level)
        assertNull(shown.reply)
    }

    @Test
    fun aControlThatWorksLockedStaysOnALockedPhone() {
        val works = picker.copy(needsUnlock = false)
        val shown = music.copy(output = works, actions = listOf(open), level = null).forDisplay(locked = true)
        assertEquals(works, shown.output)
        assertEquals(listOf(open), shown.actions)
    }

    @Test
    fun aReplyNeverShowsOnALockedPhoneEvenForPublicText() {
        val public = message.copy(sensitive = false)
        val shown = public.forDisplay(locked = true)
        assertNull(shown.reply)
        assertEquals("On my way", shown.subtitle)
        assertEquals(public.actions, shown.actions)
    }

    @Test
    fun lockedContentWithNothingToWithholdIsNotCopied() {
        val plain = music.copy(actions = listOf(open), output = null, level = null)
        assertSame(plain, plain.forDisplay(locked = true))
    }
}
