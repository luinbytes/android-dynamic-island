package dev.luinbytes.dynamicisland.core

import android.app.Application
import android.graphics.Bitmap
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a locked phone may show and offer. [forDisplay] is the one place that decides. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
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
    fun aLockedCallTradesTheCallersPhotoForThePhone() {
        val photo = IslandIcon.Image(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888), circular = true)
        val call = message.copy(template = IslandTemplate.CALL, icon = photo)

        assertEquals(IslandIcon.Glyph(IslandGlyph.PHONE), call.forDisplay(locked = true).icon)
        assertEquals(photo, call.forDisplay(locked = false).icon)
        // Only a call is a phone: any other photo with no logo to fall back on is just an app.
        assertEquals(IslandIcon.Glyph(IslandGlyph.APP), message.copy(icon = photo).forDisplay(locked = true).icon)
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

    @Test
    fun aLockedStatusCardKeepsTheSwitchesThatWorkLockedAlsoWithAPrivateEvent() {
        val torch = IslandAction("torch", "Flashlight", toggle = IslandToggle(false))
        val wifi = IslandAction("wifi", "Wi-Fi", toggle = IslandToggle(true), needsUnlock = true)
        val glance = IslandGlance("Mon 21 Dec", status = IslandGlance.Status("07:30", emptyList(), listOf(wifi, torch), BarFacts()))
        val doctor = glance.copy(event = IslandGlance.Event("Doctor", "16:00", private = true))
        for (card in listOf(glance, doctor)) {
            assertEquals(listOf(wifi, torch), card.source(1L).content.forDisplay(locked = false).actions)
            assertEquals(listOf(torch), card.source(1L).content.forDisplay(locked = true).actions)
        }
        assertEquals(PRIVATE_EVENT_TITLE, doctor.source(1L).content.forDisplay(locked = true).glance?.lines?.first()?.name)
    }
}
