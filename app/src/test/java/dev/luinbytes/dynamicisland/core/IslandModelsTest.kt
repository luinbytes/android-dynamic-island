package dev.luinbytes.dynamicisland.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
