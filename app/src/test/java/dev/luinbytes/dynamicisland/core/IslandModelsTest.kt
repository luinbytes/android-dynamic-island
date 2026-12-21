package dev.luinbytes.dynamicisland.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared model parts later features build on: every one has a default that changes nothing. */
class IslandModelsTest {
    private val plain = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.BELL),
        accent = IslandPalette.INFO,
        title = "Title",
    )

    @Test
    fun glyphsAreOnlyEverAddedAtTheEnd() {
        // The renderer keeps drawings by position, and the gallery names files by it.
        val expected = listOf(
            "APP", "TIMER", "MUSIC", "PLAY", "PAUSE", "NEXT", "PREVIOUS", "PHONE", "PHONE_END", "BOLT",
            "BATTERY_LOW", "BATTERY_FULL", "FLASHLIGHT", "BELL", "BELL_OFF", "VIBRATE", "HEADPHONES", "SPEAKER",
            "NAVIGATION", "DOWNLOAD", "MOON", "AIRPLANE", "CLOSE", "CHECK", "MESSAGE", "REPLAY", "OPEN", "LOCK",
            "REPLY", "SEND", "ARCHIVE", "TRASH", "MIC_OFF", "KEYPAD", "VIDEO", "SNOOZE", "CAST", "PHONE_SPEAKER",
            "VOLUME_LOW", "VOLUME_HIGH", "REWIND", "FAST_FORWARD", "BATTERY_SAVER", "WIFI", "BLUETOOTH", "RECORD",
            "COPY",
        )
        assertEquals(expected, IslandGlyph.entries.map { it.name }.take(expected.size))
    }

    @Test
    fun newPartsOfTheModelDefaultToNothing() {
        val action = IslandAction("a", "Label")
        assertNull(action.icon)
        assertFalse(action.needsUnlock)

        assertNull(plain.output)
        assertNull(plain.level)
        assertNull(plain.reply)

        val alert = IslandAlert("id", plain)
        assertFalse(alert.urgent)
        assertFalse(alert.untilDismissed)
        assertFalse(alert.announce)

        // The older one argument form means what it always meant.
        val bars = IslandAccessory.Waveform(true)
        assertEquals(IslandAccessory.Waveform(animating = true, busy = false, tempo = 1f, seed = 0), bars)

        val reply = IslandReply("reply")
        assertTrue(reply.freeForm)
        assertTrue(reply.suggestions.isEmpty())
        assertFalse(reply.editBeforeSend)
    }

    @Test
    fun aLevelIsAShareOfItsBar() {
        assertEquals(0.5f, IslandLevel(5, 10).fraction, 0f)
        assertEquals(0f, IslandLevel(0, 10).fraction, 0f)
        assertEquals(1f, IslandLevel(25, 10).fraction, 0f)
        assertEquals(0f, IslandLevel(3, 0).fraction, 0f)
    }

    @Test
    fun aStaleActivityRanksUnderEveryLiveOneAndAboveDeviceStatus() {
        assertEquals(15, IslandPriority.STALE)
        assertTrue(IslandPriority.STALE < IslandPriority.OTHER)
        assertTrue(IslandPriority.STALE > IslandPriority.SYSTEM)
        // No kind gets it by default: an adapter has to say an activity went quiet.
        assertTrue(IslandSourceKind.entries.none { IslandPriority.forKind(it) == IslandPriority.STALE })
    }

    @Test
    fun pendingButtonsAreNamedBySourceAndAction() {
        val snapshot = IslandSnapshot(
            version = 1,
            policyVersion = "test",
            sourcesById = emptyMap(),
            visibleIds = emptyList(),
            selectedId = null,
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
            presentation = IslandPresentation.IDLE,
            expandedSourceId = null,
            alert = null,
            queuedCount = 0,
        )
        assertTrue(snapshot.pendingActions.isEmpty())
        assertFalse(snapshot.isPending("notification:a", "0"))

        val waiting = snapshot.copy(pendingActions = setOf(pendingKey("notification:a", "0")))
        assertTrue(waiting.isPending("notification:a", "0"))
        assertFalse(waiting.isPending("notification:a", "1"))
        assertFalse(waiting.isPending("notification:b", "0"))
        // A pull or a push keeps it: only the engine clears a pending press.
        assertEquals(waiting.pendingActions, waiting.copy(presentation = IslandPresentation.COMPACT).pendingActions)
    }

    @Test
    fun anOwnerThatKnowsNothingOfLevelsAndRepliesRefusesThem() {
        val owner = object : IslandSourceOwner {
            override fun performAction(sourceId: String, actionId: String) = true
            override fun open(sourceId: String) = true
        }
        assertFalse(owner.setLevel("x:1", 3))
        assertFalse(owner.reply("x:1", "0", "text", fromChoice = false))
        assertFalse(owner.seek("x:1", 0L))
    }

    @Test
    fun anAdapterWaitsForItsButtonsUnlessItSaysOtherwise() {
        val adapter = object : IslandAdapter {
            override val idPrefix = "x"
            override fun start(context: android.content.Context) = Unit
            override fun performAction(sourceId: String, actionId: String) = true
            override fun open(sourceId: String) = true
        }
        assertFalse(adapter.actionsSettleInstantly)
        assertSame(IslandAccessory.None, plain.accessory)
    }
}
