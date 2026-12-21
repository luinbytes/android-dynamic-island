package dev.luinbytes.dynamicisland.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

/** Where the engine puts the unread stack: in a pill of its own, or riding beside the activity that has the pill. */
class UnreadStackEngineTest {
    private val engine = IslandStateEngine

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
    }

    @After
    fun tearDown() = engine.reset()

    private fun content(template: IslandTemplate = IslandTemplate.STATUS) = IslandContent(
        template = template,
        icon = IslandIcon.Glyph(IslandGlyph.APP),
        accent = IslandPalette.WHITE,
        title = "Title",
    )

    private fun source(id: String, kind: IslandSourceKind, startedAt: Long = 0L) = IslandSource(
        id = id,
        kind = kind,
        lifecycle = IslandLifecycle.ACTIVE,
        revision = 1L,
        publisherId = id,
        startedAtMillis = startedAt,
        updatedAtMillis = startedAt,
        content = content(if (kind == IslandSourceKind.UNREAD) IslandTemplate.UNREAD else IslandTemplate.STATUS),
    )

    private val stack = "notif:unread"
    private val snapshot get() = engine.snapshot

    @Test
    fun onItsOwnTheStackIsThePill() {
        engine.upsert(source(stack, IslandSourceKind.UNREAD))
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertEquals(stack, snapshot.selectedId)
        assertNull("nothing to ride beside", snapshot.unreadId)
        assertEquals(stack, snapshot.unreadStack?.id)
    }

    @Test
    fun besideMusicTheStackRidesOnTheMusicPillAndTakesNoBubble() {
        engine.upsert(source(stack, IslandSourceKind.UNREAD, startedAt = 50L))
        engine.upsert(source("media:player", IslandSourceKind.MEDIA))
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertEquals(listOf("media:player"), snapshot.visibleIds)
        assertEquals(0, snapshot.queuedCount)
        assertEquals(stack, snapshot.unreadId)
        assertEquals(stack, snapshot.unreadStack?.id)
    }

    @Test
    fun withTwoActivitiesTheBubbleIsTheOtherActivityAndTheStackStillRides() {
        engine.upsert(source(stack, IslandSourceKind.UNREAD))
        engine.upsert(source("media:player", IslandSourceKind.MEDIA))
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        assertEquals(listOf("timer", "media:player"), snapshot.visibleIds)
        assertEquals(IslandPresentation.MULTIPLE, snapshot.presentation)
        assertEquals(stack, snapshot.unreadId)
    }

    @Test
    fun aSidewaysSwipeGivesTheStackThePillAndTheMusicABubble() {
        engine.upsert(source(stack, IslandSourceKind.UNREAD))
        engine.upsert(source("media:player", IslandSourceKind.MEDIA))
        engine.cycle(1)
        assertEquals(stack, snapshot.selectedId)
        assertEquals(listOf(stack, "media:player"), snapshot.visibleIds)
        assertNull("it has the pill, so it rides on nothing", snapshot.unreadId)
        assertEquals(stack, snapshot.unreadStack?.id)
    }

    @Test
    fun anOpenCardOrAPopUpDrawsNoFaces() {
        engine.upsert(source(stack, IslandSourceKind.UNREAD))
        engine.upsert(source("media:player", IslandSourceKind.MEDIA))
        engine.setExpanded("media:player", true)
        assertEquals(stack, snapshot.unreadId)
        assertNull(snapshot.unreadStack)
        engine.collapse()
        engine.postAlert(IslandAlert("pop", content()))
        assertNull(snapshot.unreadStack)
    }

    @Test
    fun theFullscreenFloorAndASwipeAwayTakeTheStackOff() {
        engine.upsert(source(stack, IslandSourceKind.UNREAD))
        engine.upsert(source("media:player", IslandSourceKind.MEDIA))
        engine.setFloor(IslandPriority.NAVIGATION)
        assertNull(snapshot.unreadId)
        engine.setFloor(0)
        assertEquals(stack, snapshot.unreadId)
        engine.setHidden(stack, true)
        assertNull(snapshot.unreadId)
        assertNull(snapshot.unreadStack)
    }

    @Test
    fun theStackGoesWhenItIsDiscarded() {
        engine.upsert(source("media:player", IslandSourceKind.MEDIA))
        engine.upsert(source(stack, IslandSourceKind.UNREAD))
        engine.discard(stack)
        assertNull(snapshot.unreadId)
        assertSame(null, snapshot.unreadStack)
        assertEquals(listOf("media:player"), snapshot.visibleIds)
    }
}
