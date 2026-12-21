package dev.luinbytes.dynamicisland.sources.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which links Join opens, found where calendar apps put them. */
class MeetingLinksTest {
    @Test
    fun findsEachServiceWithOrWithoutItsScheme() {
        assertEquals(
            MeetingLink("https://meet.google.com/abc-defg-hij", MeetingService.MEET),
            MeetingLinks.find("Join with Google Meet: meet.google.com/abc-defg-hij"),
        )
        assertEquals(
            MeetingLink("https://us02web.zoom.us/j/81234567890?pwd=AbC123", MeetingService.ZOOM),
            MeetingLinks.find("https://us02web.zoom.us/j/81234567890?pwd=AbC123"),
        )
        assertEquals(
            MeetingService.TEAMS,
            MeetingLinks.find("Click here: https://teams.microsoft.com/l/meetup-join/19%3ameeting_ZmY%40thread.v2/0?context=%7b%7d")?.service,
        )
        assertEquals(MeetingService.WEBEX, MeetingLinks.find("https://acme.webex.com/meet/sam")?.service)
    }

    @Test
    fun theLocationIsLookedAtBeforeTheDescription() {
        val link = MeetingLinks.find("https://zoom.us/j/1", "Backup: https://meet.google.com/abc-defg-hij")
        assertEquals(MeetingService.ZOOM, link?.service)
        assertEquals(MeetingService.MEET, MeetingLinks.find(null, "Backup: https://meet.google.com/abc-defg-hij")?.service)
    }

    @Test
    fun aLinkInsideHtmlOrASentenceLeavesItsMarkupAndFullStopBehind() {
        assertEquals(
            "https://meet.google.com/abc-defg-hij",
            MeetingLinks.find("""<a href="https://meet.google.com/abc-defg-hij">Join</a>""")?.url,
        )
        assertEquals("https://zoom.us/j/123", MeetingLinks.find("Dial in at zoom.us/j/123.")?.url)
    }

    @Test
    fun aLinkInHtmlKeepsTheQueryItsEntitiesSpellOut() {
        assertEquals(
            "https://zoom.us/j/123?from=addon&pwd=secret",
            MeetingLinks.find("""<a href="https://zoom.us/j/123?from=addon&amp;pwd=secret">Join</a>""")?.url,
        )
        assertEquals(
            "https://zoom.us/j/123?from=addon&pwd=secret",
            MeetingLinks.find("https://zoom.us/j/123?from=addon&#38;pwd=secret")?.url,
        )
        assertEquals(
            "https://zoom.us/j/123?from=addon&pwd=secret",
            MeetingLinks.find("https://zoom.us/j/123?from=addon&#x26;pwd=secret")?.url,
        )
        assertEquals(
            "https://zoom.us/j/123",
            MeetingLinks.find("Join: https://zoom.us/j/123&nbsp;Passcode: 456")?.url,
        )
        assertEquals("https://zoom.us/j/123", MeetingLinks.find("&lt;https://zoom.us/j/123&gt;")?.url)
    }

    @Test
    fun lookalikesHomePagesAndOtherLinksAreNoMeeting() {
        assertNull(MeetingLinks.find("https://meet.google.com.example.net/abc"))
        assertNull(MeetingLinks.find("https://notzoom.us/j/123"))
        assertNull(MeetingLinks.find("We use zoom.us for calls"))
        assertNull(MeetingLinks.find("https://zoom.us/"))
        assertNull(MeetingLinks.find("Agenda: https://docs.example.com/d/1"))
        assertNull(MeetingLinks.find("sam@zoom.us"))
        assertNull(MeetingLinks.find(null, " "))
    }

    @Test
    fun aLocationThatIsALinkNamesNoPlace() {
        assertEquals("Room 4", MeetingLinks.place(" Room 4 "))
        assertNull(MeetingLinks.place("https://meet.google.com/abc-defg-hij"))
        assertNull(MeetingLinks.place("zoom.us/j/123"))
        assertNull(MeetingLinks.place("https://example.com/room"))
        assertNull(MeetingLinks.place(""))
        assertNull(MeetingLinks.place(null))
    }
}
