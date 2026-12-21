package dev.luinbytes.dynamicisland.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IslandStateEngineTest {

    private val engine = IslandStateEngine
    private val removers = ArrayList<() -> Unit>()

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
    }

    @After
    fun tearDown() {
        removers.forEach { it() }
        engine.reset()
    }

    private fun content(title: String = "Title") = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.APP),
        accent = IslandPalette.WHITE,
        title = title,
        subtitle = "Subtitle",
        appLabel = "App",
        accessory = IslandAccessory.Label("12"),
        progress = IslandProgress.Fraction(0.5f),
        actions = listOf(IslandAction("stop", "Stop")),
    )

    private fun source(
        id: String,
        kind: IslandSourceKind = IslandSourceKind.OTHER,
        lifecycle: IslandLifecycle = IslandLifecycle.ACTIVE,
        revision: Long = 1L,
        startedAt: Long = 0L,
        publisher: String = "test",
        priority: Int = IslandPriority.forKind(kind),
        title: String = id,
    ) = IslandSource(
        id = id,
        kind = kind,
        lifecycle = lifecycle,
        revision = revision,
        publisherId = publisher,
        startedAtMillis = startedAt,
        updatedAtMillis = startedAt,
        content = content(title),
        priority = priority,
    )

    private fun alert(id: String, sourceId: String? = null, title: String = id) =
        IslandAlert(id = id, content = content(title), sourceId = sourceId)

    private val snapshot: IslandSnapshot get() = engine.snapshot

    /** Every published snapshot must be internally consistent, whatever led to it. */
    private fun assertConsistent() {
        val s = snapshot
        assertEquals(IslandStateEngine.POLICY_VERSION, s.policyVersion)
        assertTrue("at most three visible", s.visibleIds.size <= IslandStateEngine.MAX_VISIBLE_SOURCES)
        assertEquals("no duplicate slots", s.visibleIds.size, s.visibleIds.toSet().size)
        assertEquals("selected activity holds the first slot", s.selectedId, s.visibleIds.firstOrNull())
        assertTrue("queued count is never negative", s.queuedCount >= 0)
        for (id in s.visibleIds) {
            val lifecycle = s.sourcesById[id]?.lifecycle
            assertTrue(
                "visible $id must be a live record, was $lifecycle",
                lifecycle == IslandLifecycle.ACTIVE || lifecycle == IslandLifecycle.STALE,
            )
            assertFalse("hidden $id must not be visible", id in engine.hiddenSourceIds)
        }
        if (s.expandedSourceId != null) assertEquals(s.selectedId, s.expandedSourceId)
        val expected = when {
            s.alert != null -> IslandPresentation.ALERT
            s.expandedSourceId != null -> IslandPresentation.EXPANDED
            s.visibleIds.isEmpty() -> IslandPresentation.IDLE
            s.visibleIds.size == 1 -> IslandPresentation.COMPACT
            else -> IslandPresentation.MULTIPLE
        }
        assertEquals(expected, s.presentation)
        if (s.selectedId == null) assertEquals(IslandSelectionOrigin.AUTOMATIC, s.selectionOrigin)
        s.unreadId?.let { id ->
            assertFalse("the unread stack riding beside the pill takes no slot", id in s.visibleIds)
            assertEquals(IslandSourceKind.UNREAD, s.sourcesById[id]?.kind)
        }
    }

    // region Revisions and lifecycle

    @Test
    fun startsIdleAndEmpty() {
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        assertTrue(snapshot.sourcesById.isEmpty())
        assertTrue(snapshot.visibleIds.isEmpty())
        assertNull(snapshot.selectedId)
        assertNull(snapshot.alert)
        assertEquals(0, snapshot.queuedCount)
        assertConsistent()
    }

    @Test
    fun newerRevisionReplacesAndStaleRevisionIsRejected() {
        assertTrue(engine.upsert(source("a", revision = 5L, title = "five")))
        val version = snapshot.version

        assertFalse("same revision", engine.upsert(source("a", revision = 5L, title = "again")))
        assertFalse("older revision", engine.upsert(source("a", revision = 4L, title = "four")))
        assertEquals("five", snapshot.sourcesById.getValue("a").title)
        assertEquals("a rejected update publishes nothing", version, snapshot.version)

        assertTrue(engine.upsert(source("a", revision = 6L, title = "six")))
        assertEquals("six", snapshot.sourcesById.getValue("a").title)
        assertEquals(version + 1L, snapshot.version)
    }

    @Test
    fun revisionsAreTrackedPerSource() {
        assertTrue(engine.upsert(source("a", revision = 10L)))
        assertTrue("a low revision on another ID is fine", engine.upsert(source("b", revision = 1L)))
        assertEquals(setOf("a", "b"), snapshot.sourcesById.keys)
    }

    @Test
    fun anIdCannotChangePublisher() {
        assertTrue(engine.upsert(source("a", revision = 1L, publisher = "one")))
        assertFalse(engine.upsert(source("a", revision = 2L, publisher = "two", title = "hijacked")))
        assertEquals("a", snapshot.sourcesById.getValue("a").title)
        assertTrue(engine.upsert(source("a", revision = 2L, publisher = "one", title = "mine")))
    }

    @Test
    fun invalidSourcesAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { engine.upsert(source(" ")) }
        assertThrows(IllegalArgumentException::class.java) { engine.upsert(source("a", publisher = "")) }
        assertThrows(IllegalArgumentException::class.java) { engine.upsert(source("a", revision = -1L)) }
        assertThrows(IllegalArgumentException::class.java) { engine.transition("", 1L, IslandLifecycle.ACTIVE) }
        assertThrows(IllegalArgumentException::class.java) { engine.transition("a", -1L, IslandLifecycle.ACTIVE) }
        assertTrue(snapshot.sourcesById.isEmpty())
    }

    @Test
    fun transitionChangesOnlyLifecycleAndHonoursRevisions() {
        engine.upsert(source("a", revision = 3L, title = "kept"))

        assertFalse(engine.transition("a", 3L, IslandLifecycle.STALE))
        assertFalse(engine.transition("a", 2L, IslandLifecycle.STALE))
        assertTrue(engine.transition("a", 4L, IslandLifecycle.STALE))

        val record = snapshot.sourcesById.getValue("a")
        assertEquals(IslandLifecycle.STALE, record.lifecycle)
        assertEquals(4L, record.revision)
        assertEquals("kept", record.title)
        assertEquals("a stale activity keeps its slot", listOf("a"), snapshot.visibleIds)
        assertFalse("unknown ID", engine.transition("nope", 1L, IslandLifecycle.ACTIVE))
    }

    @Test
    fun pendingSourcesAreKnownButNotShown() {
        engine.upsert(source("a", lifecycle = IslandLifecycle.PENDING))
        assertTrue("a" in snapshot.sourcesById)
        assertTrue(snapshot.visibleIds.isEmpty())
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)

        assertTrue(engine.transition("a", 2L, IslandLifecycle.ACTIVE))
        assertEquals(listOf("a"), snapshot.visibleIds)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertConsistent()
    }

    // endregion

    // region Tombstones

    @Test
    fun endedSourceCannotBeRevived() {
        engine.upsert(source("a", revision = 1L))
        assertTrue(engine.remove("a", 2L))
        assertFalse("a" in snapshot.sourcesById)

        assertFalse("a delayed callback", engine.upsert(source("a", revision = 3L)))
        assertFalse("even with a huge revision", engine.upsert(source("a", revision = Long.MAX_VALUE)))
        assertFalse(engine.transition("a", 4L, IslandLifecycle.ACTIVE))
        assertFalse("ending twice", engine.remove("a", 5L))
        assertTrue(snapshot.sourcesById.isEmpty())
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
    }

    @Test
    fun staleEndIsRejectedForAKnownSource() {
        engine.upsert(source("a", revision = 5L))
        assertFalse(engine.remove("a", 5L))
        assertFalse(engine.remove("a", 1L))
        assertEquals(listOf("a"), snapshot.visibleIds)
    }

    @Test
    fun dismissedAndEndedBothTombstoneThroughEitherEntryPoint() {
        engine.upsert(source("a"))
        assertTrue(engine.upsert(source("a", revision = 2L, lifecycle = IslandLifecycle.DISMISSED)))
        assertFalse(engine.upsert(source("a", revision = 3L)))

        engine.upsert(source("b"))
        assertTrue(engine.transition("b", 2L, IslandLifecycle.ENDED))
        assertFalse(engine.upsert(source("b", revision = 3L)))
        assertTrue(snapshot.sourcesById.isEmpty())
    }

    @Test
    fun endArrivingBeforeStartStillBlocksTheStart() {
        assertTrue(engine.remove("early", 7L))
        assertFalse(engine.upsert(source("early", revision = 8L)))
        assertTrue(snapshot.sourcesById.isEmpty())

        assertTrue(engine.upsert(source("early2", revision = 1L, lifecycle = IslandLifecycle.ENDED)))
        assertFalse(engine.upsert(source("early2", revision = 2L)))
    }

    @Test
    fun discardAllowsTheIdToBeUsedAgain() {
        engine.upsert(source("a", revision = 9L))
        assertTrue(engine.discard("a"))
        assertFalse("a" in snapshot.sourcesById)
        assertTrue("revisions start over after a discard", engine.upsert(source("a", revision = 1L)))
        assertEquals(listOf("a"), snapshot.visibleIds)

        engine.remove("a", 2L)
        assertFalse(engine.upsert(source("a", revision = 3L)))
        assertTrue("discard also lifts a tombstone", engine.discard("a"))
        assertTrue(engine.upsert(source("a", revision = 1L)))

        assertFalse("nothing to discard", engine.discard("never"))
    }

    @Test
    fun discardForgetsHiddenStateAndAlerts() {
        engine.upsert(source("a"))
        engine.upsert(source("b"))
        engine.setHidden("a", true)
        engine.postAlert(alert("ping", sourceId = "a"))

        assertTrue(engine.discard("a"))
        assertTrue(engine.hiddenSourceIds.isEmpty())
        assertNull("an alert must not outlive the activity it opens", snapshot.alert)

        engine.upsert(source("a"))
        assertTrue("the reused ID is not still hidden", "a" in snapshot.visibleIds)
        assertConsistent()
    }

    @Test
    fun tombstonesAreBoundedSoMemoryCannotGrowForever() {
        engine.remove("first", 1L)
        repeat(600) { engine.remove("filler-$it", 1L) }
        assertTrue("the oldest tombstone has been forgotten", engine.upsert(source("first")))
        assertFalse("recent tombstones still hold", engine.upsert(source("filler-599")))
    }

    // endregion

    // region Ordering and selection

    @Test
    fun higherPriorityTakesTheMainSlot() {
        engine.upsert(source("system", IslandSourceKind.SYSTEM))
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        engine.upsert(source("call", IslandSourceKind.CALL))
        assertEquals(listOf("call", "media", "system"), snapshot.visibleIds)
        assertEquals("call", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)
        assertSame(snapshot.sourcesById["call"], snapshot.selected)
        assertEquals(listOf("media", "system"), snapshot.bubbleIds)
    }

    @Test
    fun explicitPriorityOverridesTheKindDefault() {
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        engine.upsert(source("paused", IslandSourceKind.MEDIA, priority = IslandPriority.MEDIA_PAUSED))
        engine.upsert(source("done", IslandSourceKind.TIMER, priority = IslandPriority.TIMER_FINISHED))
        assertEquals(listOf("done", "timer", "paused"), snapshot.visibleIds)
    }

    @Test
    fun mostRecentlyStartedComesFirstWithinATierThenId() {
        engine.upsert(source("old", startedAt = 100L))
        engine.upsert(source("new", startedAt = 300L))
        engine.upsert(source("mid", startedAt = 200L))
        assertEquals(listOf("new", "mid", "old"), snapshot.visibleIds)

        engine.reset()
        engine.upsert(source("b", startedAt = 5L))
        engine.upsert(source("a", startedAt = 5L))
        engine.upsert(source("c", startedAt = 5L))
        assertEquals("ties are broken by ID so order never flickers", listOf("a", "b", "c"), snapshot.visibleIds)
    }

    @Test
    fun aPriorityChangeReorders() {
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        assertEquals("timer", snapshot.selectedId)
        engine.upsert(source("timer", IslandSourceKind.TIMER, revision = 2L, priority = IslandPriority.SYSTEM))
        assertEquals(listOf("media", "timer"), snapshot.visibleIds)
    }

    @Test
    fun userSelectionSurvivesAHigherPriorityArrival() {
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        assertEquals("timer", snapshot.selectedId)

        assertTrue(engine.select("media"))
        assertEquals(IslandSelectionOrigin.USER, snapshot.selectionOrigin)
        assertEquals(listOf("media", "timer"), snapshot.visibleIds)

        engine.upsert(source("call", IslandSourceKind.CALL))
        assertEquals("media", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.USER, snapshot.selectionOrigin)
        assertEquals("the rest follow in priority order", listOf("media", "call", "timer"), snapshot.visibleIds)
        assertConsistent()
    }

    @Test
    fun userSelectionSurvivesItsOwnUpdatesAndGoingStale() {
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        engine.select("media")
        engine.upsert(source("media", IslandSourceKind.MEDIA, revision = 2L, title = "next track"))
        engine.transition("media", 3L, IslandLifecycle.STALE)
        assertEquals("media", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.USER, snapshot.selectionOrigin)
    }

    @Test
    fun selectionFallsBackToAutomaticWhenTheChosenSourceEnds() {
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        engine.upsert(source("call", IslandSourceKind.CALL))
        engine.select("media")

        engine.remove("media", 2L)
        assertEquals("call", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)
        assertEquals(listOf("call", "timer"), snapshot.visibleIds)

        // Automatic again: a later, more important arrival takes over.
        engine.upsert(source("done", IslandSourceKind.TIMER, priority = 200))
        assertEquals("done", snapshot.selectedId)
    }

    @Test
    fun selectionFallsBackWhenTheChosenSourceBecomesUnavailableOrHidden() {
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        engine.select("media")
        engine.transition("media", 2L, IslandLifecycle.UNAVAILABLE)
        assertEquals("timer", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)

        engine.upsert(source("nav", IslandSourceKind.OTHER))
        engine.select("nav")
        engine.setHidden("nav", true)
        assertEquals("timer", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)
    }

    @Test
    fun selectRejectsUnknownAndIneligibleSources() {
        engine.upsert(source("a"))
        engine.upsert(source("pending", lifecycle = IslandLifecycle.PENDING))
        engine.upsert(source("hidden"))
        engine.setHidden("hidden", true)
        val version = snapshot.version

        assertFalse(engine.select("nope"))
        assertFalse(engine.select("pending"))
        assertFalse(engine.select("hidden"))
        assertEquals(version, snapshot.version)
        assertEquals("a", snapshot.selectedId)
    }

    @Test
    fun selectNullRestoresAutomaticSelection() {
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        assertFalse("already automatic", engine.select(null))

        engine.select("media")
        assertFalse("already chosen", engine.select("media"))
        assertTrue(engine.select(null))
        assertEquals("timer", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)
    }

    @Test
    fun selectingTheAutomaticChoicePinsIt() {
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        assertTrue(engine.select("media"))
        engine.upsert(source("call", IslandSourceKind.CALL))
        assertEquals("media", snapshot.selectedId)
    }

    @Test
    fun aQueuedSourceCanBeSelectedAndTakesTheFirstSlot() {
        for (i in 1..5) engine.upsert(source("s$i", startedAt = i.toLong()))
        assertEquals(listOf("s5", "s4", "s3"), snapshot.visibleIds)
        assertTrue(engine.select("s1"))
        assertEquals(listOf("s1", "s5", "s4"), snapshot.visibleIds)
        assertEquals(2, snapshot.queuedCount)
        assertConsistent()
    }

    @Test
    fun cycleCanCarryAnOpenCardOverToTheNextSource() {
        engine.upsert(source("a", startedAt = 3L))
        engine.upsert(source("b", startedAt = 2L))
        assertTrue(engine.setExpanded("a", true))
        val before = snapshot.version

        assertTrue(engine.cycle(1, keepExpanded = true))
        assertEquals("b", snapshot.selectedId)
        assertEquals("b", snapshot.expandedSourceId)
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
        assertEquals("one snapshot, never a closed card in between", before + 1L, snapshot.version)
        assertConsistent()

        assertTrue("without it the card closes, as before", engine.cycle(1))
        assertEquals("a", snapshot.selectedId)
        assertNull(snapshot.expandedSourceId)

        assertTrue("and with nothing open nothing is opened", engine.cycle(1, keepExpanded = true))
        assertEquals("b", snapshot.selectedId)
        assertNull(snapshot.expandedSourceId)
        assertConsistent()
    }

    @Test
    fun cycleWrapsInBothDirections() {
        engine.upsert(source("a", startedAt = 3L))
        engine.upsert(source("b", startedAt = 2L))
        engine.upsert(source("c", startedAt = 1L))
        assertEquals("a", snapshot.selectedId)

        assertTrue(engine.cycle(1))
        assertEquals("b", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.USER, snapshot.selectionOrigin)
        assertTrue(engine.cycle(1))
        assertEquals("c", snapshot.selectedId)
        assertTrue(engine.cycle(1))
        assertEquals("forward off the end wraps to the start", "a", snapshot.selectedId)
        assertTrue(engine.cycle(-1))
        assertEquals("backward off the start wraps to the end", "c", snapshot.selectedId)
        assertConsistent()
    }

    @Test
    fun cycleReachesQueuedSourcesAndNeedsAtLeastTwo() {
        assertFalse(engine.cycle(1))
        engine.upsert(source("only"))
        assertFalse(engine.cycle(1))
        assertFalse(engine.cycle(-1))

        engine.reset()
        for (i in 1..5) engine.upsert(source("s$i", startedAt = i.toLong()))
        val seen = ArrayList<String?>()
        repeat(5) {
            seen += snapshot.selectedId
            engine.cycle(1)
        }
        assertEquals(listOf("s5", "s4", "s3", "s2", "s1"), seen)
        assertEquals("s5", snapshot.selectedId)
    }

    // endregion

    // region Slots

    @Test
    fun atMostThreeAreVisibleAndTheRestAreQueued() {
        for (i in 1..7) {
            engine.upsert(source("s$i", startedAt = i.toLong()))
            assertEquals(minOf(i, 3), snapshot.visibleIds.size)
            assertEquals(maxOf(0, i - 3), snapshot.queuedCount)
            assertEquals(i, snapshot.eligibleCount)
            assertConsistent()
        }
        assertEquals(listOf("s7", "s6", "s5"), snapshot.visibleIds)
        assertEquals(7, snapshot.sourcesById.size)

        engine.remove("s6", 2L)
        assertEquals("a queued activity moves up", listOf("s7", "s5", "s4"), snapshot.visibleIds)
        assertEquals(3, snapshot.queuedCount)
    }

    @Test
    fun countWalkUpAndDownLeavesNoStaleSlot() {
        val expected = listOf(
            IslandPresentation.IDLE,
            IslandPresentation.COMPACT,
            IslandPresentation.MULTIPLE,
            IslandPresentation.MULTIPLE,
        )
        assertEquals(expected[0], snapshot.presentation)
        for (i in 1..3) {
            engine.upsert(source("s$i", startedAt = i.toLong()))
            assertEquals(i, snapshot.visibleIds.size)
            assertEquals(expected[i], snapshot.presentation)
            assertConsistent()
        }
        for (i in 3 downTo 1) {
            assertTrue(engine.remove("s$i", 2L))
            assertEquals(i - 1, snapshot.visibleIds.size)
            assertEquals(expected[i - 1], snapshot.presentation)
            assertFalse("s$i" in snapshot.visibleIds)
            assertFalse("s$i" in snapshot.sourcesById)
            assertEquals(0, snapshot.queuedCount)
            assertConsistent()
        }
        assertNull(snapshot.selectedId)
        assertNull(snapshot.selected)
        assertNull(snapshot.expandedSourceId)
        assertTrue(snapshot.bubbleIds.isEmpty())
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)
    }

    @Test
    fun snapshotsAreImmutableCopies() {
        engine.upsert(source("a"))
        val before = snapshot
        engine.upsert(source("b"))
        assertEquals("an old snapshot never changes", setOf("a"), before.sourcesById.keys)
        assertEquals(listOf("a"), before.visibleIds)

        @Suppress("UNCHECKED_CAST")
        val map = snapshot.sourcesById as MutableMap<String, IslandSource>
        assertThrows(UnsupportedOperationException::class.java) { map.remove("a") }
        @Suppress("UNCHECKED_CAST")
        val list = snapshot.visibleIds as MutableList<String>
        assertThrows(UnsupportedOperationException::class.java) { list.add("x") }
    }

    // endregion

    // region Expansion

    @Test
    fun onlyTheSelectedVisibleSourceExpands() {
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        engine.upsert(source("timer", IslandSourceKind.TIMER))

        assertFalse("a bubble cannot expand", engine.setExpanded("media", true))
        assertFalse("nor can an unknown ID", engine.setExpanded("nope", true))
        assertEquals(IslandPresentation.MULTIPLE, snapshot.presentation)

        assertTrue(engine.setExpanded("timer", true))
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
        assertEquals("timer", snapshot.expandedSourceId)
        assertFalse("already expanded", engine.setExpanded("timer", true))

        assertTrue(engine.setExpanded("timer", false))
        assertEquals(IslandPresentation.MULTIPLE, snapshot.presentation)
        assertNull(snapshot.expandedSourceId)
        assertFalse("already collapsed", engine.setExpanded("timer", false))
        assertThrows(IllegalArgumentException::class.java) { engine.setExpanded("", true) }
    }

    @Test
    fun collapseClosesTheCardOnce() {
        engine.upsert(source("a"))
        assertFalse(engine.collapse())
        engine.setExpanded("a", true)
        assertTrue(engine.collapse())
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertFalse(engine.collapse())
    }

    @Test
    fun expansionSurvivesUpdatesToTheExpandedSource() {
        engine.upsert(source("a"))
        engine.setExpanded("a", true)
        engine.upsert(source("a", revision = 2L, title = "updated"))
        engine.upsert(source("lower", IslandSourceKind.SYSTEM))
        assertEquals("a", snapshot.expandedSourceId)
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
        assertConsistent()
    }

    @Test
    fun expansionIsClearedWhenTheSelectionChanges() {
        engine.upsert(source("a", startedAt = 2L))
        engine.upsert(source("b", startedAt = 1L))
        engine.setExpanded("a", true)

        assertTrue(engine.select("b"))
        assertNull(snapshot.expandedSourceId)
        assertEquals(IslandPresentation.MULTIPLE, snapshot.presentation)

        engine.setExpanded("b", true)
        assertTrue(engine.cycle(1))
        assertNull("cycling shows the next activity compact", snapshot.expandedSourceId)

        // An automatic takeover by something more important also closes the card.
        engine.select(null)
        engine.setExpanded("a", true)
        engine.upsert(source("call", IslandSourceKind.CALL))
        assertEquals("call", snapshot.selectedId)
        assertNull(snapshot.expandedSourceId)
        assertConsistent()
    }

    @Test
    fun aPinnedExpandedCardStaysOpenWhenSomethingMoreImportantArrives() {
        engine.upsert(source("media", IslandSourceKind.MEDIA))
        engine.select("media")
        engine.setExpanded("media", true)
        engine.upsert(source("call", IslandSourceKind.CALL))
        assertEquals("media", snapshot.expandedSourceId)
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
    }

    @Test
    fun expansionIsClearedWhenTheSourceEndsHidesOrDrops() {
        engine.upsert(source("a", startedAt = 2L))
        engine.upsert(source("b", startedAt = 1L))

        engine.setExpanded("a", true)
        engine.remove("a", 2L)
        assertNull(snapshot.expandedSourceId)
        assertEquals("b", snapshot.selectedId)
        assertEquals("the next activity does not inherit the open card", IslandPresentation.COMPACT, snapshot.presentation)

        engine.setExpanded("b", true)
        engine.setHidden("b", true)
        assertNull(snapshot.expandedSourceId)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)

        engine.restoreHidden()
        engine.setExpanded("b", true)
        engine.transition("b", 2L, IslandLifecycle.UNAVAILABLE)
        assertNull(snapshot.expandedSourceId)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        assertConsistent()
    }

    // endregion

    // region Hiding

    @Test
    fun hiddenSourcesLeaveTheIslandButKeepRunning() {
        engine.upsert(source("a", startedAt = 2L))
        engine.upsert(source("b", startedAt = 1L))

        assertTrue(engine.setHidden("a", true))
        assertFalse("already hidden", engine.setHidden("a", true))
        assertEquals(setOf("a"), engine.hiddenSourceIds)
        assertEquals(listOf("b"), snapshot.visibleIds)
        assertEquals(0, snapshot.queuedCount)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertEquals("the record is kept", IslandLifecycle.ACTIVE, snapshot.sourcesById.getValue("a").lifecycle)

        assertTrue("updates are still accepted", engine.upsert(source("a", revision = 2L, startedAt = 2L)))
        assertEquals("and do not bring it back", listOf("b"), snapshot.visibleIds)
        assertFalse(engine.setHidden("nope", true))
        assertConsistent()
    }

    @Test
    fun aHiddenSourceComesBackWhenItsTitleChanges() {
        engine.upsert(source("media", kind = IslandSourceKind.MEDIA, title = "Track one"))
        engine.setHidden("media", true)
        assertTrue(snapshot.idleBecauseHidden)
        assertEquals(setOf("media"), snapshot.hiddenIds)

        engine.upsert(source("media", kind = IslandSourceKind.MEDIA, revision = 2L, title = "Track one"))
        assertEquals("same track stays away", IslandPresentation.IDLE, snapshot.presentation)

        engine.upsert(source("media", kind = IslandSourceKind.MEDIA, revision = 3L, title = "Track two"))
        assertEquals("a new track comes back", listOf("media"), snapshot.visibleIds)
        assertTrue(snapshot.hiddenIds.isEmpty())
        assertFalse(snapshot.idleBecauseHidden)
        assertConsistent()
    }

    @Test
    fun aHiddenSourceComesBackWhenPlaybackResumes() {
        engine.upsert(source("media", kind = IslandSourceKind.MEDIA, priority = IslandPriority.MEDIA_PLAYING))
        engine.setHidden("media", true)

        engine.upsert(source("media", kind = IslandSourceKind.MEDIA, revision = 2L, priority = IslandPriority.MEDIA_PAUSED))
        assertTrue("a pause does not bring it back", "media" in snapshot.hiddenIds)

        engine.upsert(source("media", kind = IslandSourceKind.MEDIA, revision = 3L, priority = IslandPriority.MEDIA_PLAYING))
        assertEquals("resuming does", listOf("media"), snapshot.visibleIds)
    }

    @Test
    fun aHiddenTimerComesBackWhenItFinishes() {
        engine.upsert(source("timer", kind = IslandSourceKind.TIMER))
        engine.setHidden("timer", true)
        engine.upsert(source("timer", kind = IslandSourceKind.TIMER, revision = 2L, priority = IslandPriority.TIMER_FINISHED))
        assertEquals(listOf("timer"), snapshot.visibleIds)
    }

    @Test
    fun aHiddenCallComesBackWhenItsStateChanges() {
        val ringing = source("call", kind = IslandSourceKind.CALL).let {
            it.copy(
                content = it.content.copy(
                    template = IslandTemplate.CALL,
                    accessory = IslandAccessory.Glyph(IslandGlyph.PHONE),
                    actions = listOf(IslandAction("decline", "Decline"), IslandAction("answer", "Answer")),
                ),
            )
        }
        engine.upsert(ringing)
        engine.setHidden("call", true)
        engine.upsert(ringing.copy(revision = 2L))
        assertTrue("an unchanged call stays away", "call" in snapshot.hiddenIds)

        engine.upsert(
            ringing.copy(
                revision = 3L,
                content = ringing.content.copy(
                    accessory = IslandAccessory.Stopwatch(0L),
                    actions = listOf(IslandAction("hang_up", "Hang up")),
                ),
            ),
        )
        assertEquals("answered brings it back", listOf("call"), snapshot.visibleIds)
    }

    @Test
    fun idleBecauseHiddenOnlyWhenTheHiddenSourceIsLive() {
        engine.upsert(source("a"))
        engine.setHidden("a", true)
        assertTrue(snapshot.idleBecauseHidden)
        engine.transition("a", 2L, IslandLifecycle.PENDING)
        assertFalse("a pending source would not show anyway", snapshot.idleBecauseHidden)
    }

    @Test
    fun restoreHiddenBringsEverythingBack() {
        engine.upsert(source("a", startedAt = 2L))
        engine.upsert(source("b", startedAt = 1L))
        assertFalse("nothing hidden", engine.restoreHidden())
        engine.setHidden("a", true)
        engine.setHidden("b", true)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)

        assertTrue(engine.restoreHidden())
        assertTrue(engine.hiddenSourceIds.isEmpty())
        assertEquals(listOf("a", "b"), snapshot.visibleIds)
        assertFalse(engine.restoreHidden())
    }

    @Test
    fun aSingleSourceCanBeUnhidden() {
        engine.upsert(source("a"))
        engine.setHidden("a", true)
        assertTrue(engine.setHidden("a", false))
        assertFalse(engine.setHidden("a", false))
        assertEquals(listOf("a"), snapshot.visibleIds)
    }

    @Test
    fun endingAHiddenSourceForgetsThatItWasHidden() {
        engine.upsert(source("a"))
        engine.setHidden("a", true)
        engine.remove("a", 2L)
        assertTrue(engine.hiddenSourceIds.isEmpty())
    }

    @Test
    fun theHiddenSetIsACopy() {
        engine.upsert(source("a"))
        val before = engine.hiddenSourceIds
        engine.setHidden("a", true)
        assertTrue(before.isEmpty())
    }

    // endregion

    // region Alerts

    @Test
    fun anAlertOverridesThePresentationAndReturnsToItWhenDismissed() {
        engine.postAlert(alert("idle"))
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        assertTrue(engine.dismissAlert("idle"))
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)

        engine.upsert(source("a", startedAt = 2L))
        engine.postAlert(alert("one"))
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        assertEquals("the activity keeps its slot underneath", listOf("a"), snapshot.visibleIds)
        engine.dismissAlert("one")
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)

        engine.upsert(source("b", startedAt = 1L))
        engine.postAlert(alert("two"))
        engine.dismissAlert("two")
        assertEquals(IslandPresentation.MULTIPLE, snapshot.presentation)
        assertNull(snapshot.alert)
        assertFalse("already gone", engine.dismissAlert("two"))
        assertConsistent()
    }

    @Test
    fun aCallGoesInFrontOfAnAlarmThatIsStillRinging() {
        engine.postAlert(alert("alarm").copy(urgent = true, untilDismissed = true))
        engine.postAlert(alert("message"))
        assertEquals("an ordinary pop up waits its turn", "alarm", snapshot.alert?.id)

        engine.postAlert(alert("call").copy(urgent = true))
        assertEquals("the call does not wait for the alarm", "call", snapshot.alert?.id)
        assertEquals(listOf("call", "alarm", "message"), engine.alerts.map { it.id })

        engine.dismissAlert("call")
        assertEquals("the alarm is back once the call has gone", "alarm", snapshot.alert?.id)
        assertConsistent()
    }

    @Test
    fun aCallDoesNotTakeOverUnderAFinger() {
        engine.postAlert(alert("alarm").copy(urgent = true, untilDismissed = true))
        engine.setHeld(true)
        engine.postAlert(alert("call").copy(urgent = true))
        assertEquals("nothing swaps under a finger", "alarm", snapshot.alert?.id)

        engine.setHeld(false)
        assertEquals("the call shows the moment the finger lifts", "call", snapshot.alert?.id)
        assertConsistent()
    }

    @Test
    fun aFullQueueKeepsTheAlarmAndTheCallThatJustCameIn() {
        engine.postAlert(alert("alarm").copy(urgent = true, untilDismissed = true))
        repeat(4) { engine.postAlert(alert("message$it")) }
        engine.postAlert(alert("call").copy(urgent = true))

        val ids = engine.alerts.map { it.id }
        assertEquals("call", snapshot.alert?.id)
        assertTrue("the ringing alarm is not the one dropped", "alarm" in ids)
        assertFalse("the oldest ordinary pop up made room", "message0" in ids)
        assertEquals(5, ids.size)
        assertConsistent()
    }

    @Test
    fun anAlertCoversAnOpenCardAndReturnsToIt() {
        engine.upsert(source("a"))
        engine.setExpanded("a", true)
        engine.postAlert(alert("ping"))
        engine.postAlert(alert("pong"))
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        assertEquals("the card stays open underneath", "a", snapshot.expandedSourceId)
        assertConsistent()
        engine.dismissAlert("ping")
        assertEquals("the next alert still covers the card", IslandPresentation.ALERT, snapshot.presentation)
        engine.dismissAlert("pong")
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
        assertEquals("a", snapshot.expandedSourceId)
        assertConsistent()
    }

    @Test
    fun aCardClosedUnderAnAlertStaysClosed() {
        engine.upsert(source("a"))
        engine.setExpanded("a", true)
        engine.postAlert(alert("ping"))
        assertTrue(engine.collapse())
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        engine.dismissAlert("ping")
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertNull(snapshot.expandedSourceId)
    }

    @Test
    fun aCardWhoseActivityEndsUnderAnAlertDoesNotComeBack() {
        engine.upsert(source("a"))
        engine.setExpanded("a", true)
        engine.postAlert(alert("ping"))
        engine.remove("a", 2L)
        engine.dismissAlert("ping")
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        assertNull(snapshot.expandedSourceId)
        assertConsistent()
    }

    @Test
    fun openingACardClearsPendingAlerts() {
        engine.upsert(source("a"))
        engine.postAlert(alert("one"))
        engine.postAlert(alert("two"))
        assertTrue(engine.setExpanded("a", true))
        assertNull(snapshot.alert)
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
        engine.collapse()
        assertEquals("no queued alert pops up afterwards", IslandPresentation.COMPACT, snapshot.presentation)
    }

    @Test
    fun anAlarmOfAnotherActivitySurvivesACardBeingOpened() {
        engine.upsert(source("delivery"))
        engine.postAlert(alert("update", sourceId = "delivery"))
        engine.postAlert(alert("message"))
        engine.postAlert(alert("alarm", sourceId = "clock").copy(urgent = true, untilDismissed = true))
        assertEquals("the alarm went in front", listOf("alarm", "update", "message"), engine.alerts.map { it.id })

        assertTrue(engine.setExpanded("delivery", true))

        assertEquals("only the ringing alarm is kept", listOf("alarm"), engine.alerts.map { it.id })
        assertEquals("and it covers the card", IslandPresentation.ALERT, snapshot.presentation)
        engine.dismissAlert("alarm")
        assertEquals("which is back when it goes", IslandPresentation.EXPANDED, snapshot.presentation)
        assertConsistent()
    }

    @Test
    fun aCallPostedUnderAFingerSurvivesTheCardThatFingerOpens() {
        engine.upsert(source("music"))
        engine.setHeld(true)
        engine.postAlert(alert("call", sourceId = "phone").copy(urgent = true))
        assertNull("nothing swaps under a finger", snapshot.alert)

        assertTrue(engine.setExpanded("music", true))
        assertEquals("the call still waits", listOf("call"), engine.alerts.map { it.id })
        engine.setHeld(false)

        assertEquals("everything that waited takes its place on the lift", "call", snapshot.alert?.id)
        assertConsistent()
    }

    @Test
    fun aCallGoesInFrontOfAnOrdinaryPopUpThatIsShowing() {
        engine.postAlert(alert("message").copy(detail = content("full")))
        assertTrue(engine.openAlert("message"))
        engine.postAlert(alert("later"))

        engine.postAlert(alert("call").copy(urgent = true))

        assertEquals("call", snapshot.alert?.id)
        assertEquals(listOf("call", "message", "later"), engine.alerts.map { it.id })
        engine.dismissAlert("call")
        assertEquals("the message is back", "message", snapshot.alert?.id)
        assertFalse("in its short form, not pulled open", snapshot.alertOpened)
        assertConsistent()
    }

    @Test
    fun anAlarmGoesInFrontOfOrdinaryPopUpsButBehindACall() {
        engine.postAlert(alert("call").copy(urgent = true))
        engine.postAlert(alert("message"))
        engine.postAlert(alert("alarm").copy(urgent = true, untilDismissed = true))
        assertEquals(listOf("call", "alarm", "message"), engine.alerts.map { it.id })
        engine.postAlert(alert("call2").copy(urgent = true))
        assertEquals("a second call waits only for the first", listOf("call", "call2", "alarm", "message"), engine.alerts.map { it.id })
        assertConsistent()
    }

    @Test
    fun anUrgentPopUpDoesNotTakeOverUnderAFingerOnAMessage() {
        engine.postAlert(alert("message"))
        engine.setHeld(true)
        engine.postAlert(alert("call").copy(urgent = true))
        assertEquals("nothing swaps under a finger", "message", snapshot.alert?.id)
        engine.setHeld(false)
        assertEquals("call", snapshot.alert?.id)
        assertConsistent()
    }

    @Test
    fun aFullQueueNeverDropsAnUrgentPopUpWhileAnOrdinaryOneWaits() {
        engine.postAlert(alert("m0"))
        engine.setHeld(true)
        engine.postAlert(alert("call").copy(urgent = true))
        repeat(3) { engine.postAlert(alert("n$it")) }
        assertEquals(listOf("call", "m0", "n0", "n1", "n2"), engine.alerts.map { it.id })

        engine.postAlert(alert("n3"))

        val ids = engine.alerts.map { it.id }
        assertTrue("the ringing call is not the one dropped", "call" in ids)
        assertTrue("nor the one under the finger", "m0" in ids)
        assertFalse("the oldest ordinary one waiting made room", "n0" in ids)
        assertEquals(5, ids.size)
        engine.setHeld(false)
        assertConsistent()
    }

    @Test
    fun alertsQueueInOrder() {
        engine.postAlert(alert("one"))
        engine.postAlert(alert("two"))
        engine.postAlert(alert("three"))
        assertEquals("one", snapshot.alert?.id)
        engine.dismissAlert("one")
        assertEquals("two", snapshot.alert?.id)
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        engine.dismissAlert("two")
        assertEquals("three", snapshot.alert?.id)
        engine.dismissAlert("three")
        assertNull(snapshot.alert)
    }

    @Test
    fun aQueuedAlertCanBeDismissedBeforeItShows() {
        engine.postAlert(alert("one"))
        engine.postAlert(alert("two"))
        engine.postAlert(alert("three"))
        assertTrue(engine.dismissAlert("two"))
        assertEquals("one", snapshot.alert?.id)
        engine.dismissAlert("one")
        assertEquals("three", snapshot.alert?.id)
    }

    @Test
    fun sameIdReplacesInPlace() {
        engine.postAlert(alert("volume", title = "30%"))
        engine.postAlert(alert("charging"))
        engine.postAlert(alert("volume", title = "40%"))
        assertEquals("the showing alert is updated, not requeued", "40%", snapshot.alert?.content?.title)

        engine.postAlert(alert("charging", title = "Fast charging"))
        engine.dismissAlert("volume")
        assertEquals("Fast charging", snapshot.alert?.content?.title)
        engine.dismissAlert("charging")
        assertNull("no duplicate was queued", snapshot.alert)
    }

    @Test
    fun theQueueIsBoundedAndDropsTheOldestWaitingAlert() {
        repeat(40) { engine.postAlert(alert("a$it")) }
        val shown = ArrayList<String>()
        while (true) {
            val current = snapshot.alert ?: break
            shown += current.id
            engine.dismissAlert(current.id)
        }
        assertEquals("the showing alert is never yanked away", "a0", shown.first())
        assertEquals("then the four most recent", listOf("a0", "a36", "a37", "a38", "a39"), shown)
    }

    @Test
    fun dismissAlertsForRemovesOnlyThatSourcesAlerts() {
        engine.upsert(source("chat"))
        engine.postAlert(alert("m1", sourceId = "chat"))
        engine.postAlert(alert("battery"))
        engine.postAlert(alert("m2", sourceId = "chat"))

        assertTrue(engine.dismissAlertsFor("chat"))
        assertEquals("battery", snapshot.alert?.id)
        engine.dismissAlert("battery")
        assertNull(snapshot.alert)
        assertFalse(engine.dismissAlertsFor("chat"))
        assertEquals("the activity itself is untouched", listOf("chat"), snapshot.visibleIds)
    }

    @Test
    fun endingASourceDropsItsAlerts() {
        engine.upsert(source("chat"))
        engine.upsert(source("other"))
        engine.postAlert(alert("m1", sourceId = "chat"))
        engine.postAlert(alert("o1", sourceId = "other"))
        engine.postAlert(alert("m2", sourceId = "chat"))

        engine.remove("chat", 2L)
        assertEquals("o1", snapshot.alert?.id)
        engine.upsert(source("other", revision = 2L, lifecycle = IslandLifecycle.DISMISSED))
        assertNull(snapshot.alert)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
    }

    @Test
    fun clearAlertsEmptiesTheQueue() {
        assertFalse(engine.clearAlerts())
        engine.postAlert(alert("one"))
        engine.postAlert(alert("two"))
        assertTrue(engine.clearAlerts())
        assertNull(snapshot.alert)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
    }

    @Test
    fun alertsListsTheShowingOneFirst() {
        assertTrue(engine.alerts.isEmpty())
        val one = alert("one")
        val two = alert("two")
        engine.postAlert(one)
        engine.postAlert(two)
        assertEquals(listOf(one, two), engine.alerts)
        assertSame(one, engine.alerts.first())
        val updated = alert("one", title = "again")
        engine.postAlert(updated)
        assertSame(updated, engine.alerts.first())
        engine.dismissAlert("one")
        assertEquals(listOf(two), engine.alerts)
    }

    @Test
    fun dismissAlertsEndsOnlyTheOnesPickedOut() {
        engine.postAlert(alert("stale"))
        engine.postAlert(alert("old"))
        engine.postAlert(alert("call"))
        val before = snapshot.version
        assertFalse(engine.dismissAlerts { false })
        assertEquals(before, snapshot.version)

        assertTrue(engine.dismissAlerts { it.id != "call" })
        assertEquals("call", snapshot.alert?.id)
        assertEquals(listOf("call"), engine.alerts.map { it.id })
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)

        assertTrue(engine.dismissAlerts { true })
        assertNull(snapshot.alert)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
    }

    @Test
    fun aCardCollapsedUnderAPopUpDoesNotComeBack() {
        engine.upsert(source("a"))
        engine.setExpanded("a", true)
        engine.postAlert(alert("ping", sourceId = "a"))
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        assertEquals("a", snapshot.expandedSourceId)

        assertTrue(engine.collapse())
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        engine.dismissAlert("ping")
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertNull(snapshot.expandedSourceId)
    }

    @Test
    fun invalidAlertsAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { engine.postAlert(alert(" ")) }
        assertThrows(IllegalArgumentException::class.java) {
            engine.postAlert(IslandAlert("zero", content(), durationMillis = 0L))
        }
        assertNull(snapshot.alert)
    }

    // endregion

    // region Unavailable

    @Test
    fun unavailableScrubsContentThroughBothEntryPoints() {
        engine.upsert(source("a", title = "Secret title"))
        assertTrue(engine.transition("a", 2L, IslandLifecycle.UNAVAILABLE))
        assertScrubbed(snapshot.sourcesById.getValue("a"))
        assertTrue(snapshot.visibleIds.isEmpty())
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)

        engine.upsert(source("b", lifecycle = IslandLifecycle.UNAVAILABLE, title = "Also secret"))
        assertScrubbed(snapshot.sourcesById.getValue("b"))
        assertConsistent()
    }

    private fun assertScrubbed(record: IslandSource) {
        assertEquals(IslandLifecycle.UNAVAILABLE, record.lifecycle)
        assertEquals("", record.content.title)
        assertNull(record.content.subtitle)
        assertNull(record.content.artwork)
        assertNull(record.content.progress)
        assertTrue(record.content.actions.isEmpty())
        assertEquals(IslandAccessory.None, record.content.accessory)
    }

    @Test
    fun unavailableComesBackOnlyWithFreshContent() {
        engine.upsert(source("a", title = "old"))
        engine.transition("a", 2L, IslandLifecycle.UNAVAILABLE)

        assertFalse("a bare lifecycle change would show an empty activity", engine.transition("a", 3L, IslandLifecycle.ACTIVE))
        assertTrue(snapshot.visibleIds.isEmpty())

        assertTrue(engine.upsert(source("a", revision = 3L, title = "fresh")))
        assertEquals(listOf("a"), snapshot.visibleIds)
        assertEquals("fresh", snapshot.selected?.title)
    }

    @Test
    fun anUnavailableSourceCanStillEnd() {
        engine.upsert(source("a"))
        engine.transition("a", 2L, IslandLifecycle.UNAVAILABLE)
        assertTrue(engine.remove("a", 3L))
        assertFalse("a" in snapshot.sourcesById)
    }

    // endregion

    // region Publishing

    @Test
    fun listenersFireOncePerPublishWithThePublishedSnapshot() {
        val received = ArrayList<IslandSnapshot>()
        removers += engine.addListener { received += it }

        engine.upsert(source("a"))
        assertEquals(1, received.size)
        assertSame(snapshot, received.last())

        assertFalse(engine.upsert(source("a")))
        assertFalse(engine.select("nope"))
        assertFalse(engine.collapse())
        assertFalse(engine.setHidden("nope", true))
        assertFalse(engine.dismissAlert("nope"))
        assertFalse(engine.cycle(1))
        assertEquals("rejected calls publish nothing", 1, received.size)

        engine.setExpanded("a", true)
        engine.postAlert(alert("x"))
        engine.dismissAlert("x")
        engine.setHidden("a", true)
        engine.restoreHidden()
        engine.remove("a", 2L)
        assertEquals(7, received.size)
        assertEquals(
            "versions increase by exactly one",
            (received.first().version until received.first().version + 7L).toList(),
            received.map { it.version },
        )
    }

    @Test
    fun everyListenerIsCalledAndARemovedOneIsNot() {
        var first = 0
        var second = 0
        val removeFirst = engine.addListener { first++ }
        removers += engine.addListener { second++ }

        engine.upsert(source("a"))
        removeFirst()
        engine.upsert(source("b"))
        assertEquals(1, first)
        assertEquals(2, second)
        removeFirst()
    }

    @Test
    fun aListenerMayRemoveItselfWhileBeingCalled() {
        var calls = 0
        var remove: () -> Unit = {}
        remove = engine.addListener {
            calls++
            remove()
        }
        engine.upsert(source("a"))
        engine.upsert(source("b"))
        assertEquals(1, calls)
    }

    @Test
    fun resetDropsEverythingButKeepsVersionsMonotonic() {
        engine.upsert(source("a"))
        engine.upsert(source("b"))
        engine.select("b")
        engine.setHidden("a", true)
        engine.postAlert(alert("x"))
        engine.remove("b", 2L)
        val version = snapshot.version

        engine.reset()
        assertTrue(snapshot.version > version)
        assertTrue(snapshot.sourcesById.isEmpty())
        assertTrue(engine.hiddenSourceIds.isEmpty())
        assertNull(snapshot.alert)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        assertTrue("tombstones are gone too", engine.upsert(source("b")))
        assertNotNull(snapshot.selected)
    }

    @Test
    fun everyMutatingCallChecksItsThread() {
        var guarded = 0
        engine.threadGuard = { guarded++ }
        engine.upsert(source("a"))
        engine.select("a")
        engine.setExpanded("a", true)
        engine.collapse()
        engine.setHidden("a", true)
        engine.restoreHidden()
        engine.postAlert(alert("x"))
        engine.dismissAlert("x")
        engine.dismissAlertsFor("a")
        engine.clearAlerts()
        engine.cycle(1)
        engine.openAlert("x")
        engine.setHeld(true)
        engine.transition("a", 2L, IslandLifecycle.STALE)
        engine.remove("a", 3L)
        engine.discard("a")
        engine.reset()
        assertEquals("every mutating call checks its thread", 17, guarded)
    }

    // endregion

    // region Under a finger

    @Test
    fun aNewPopUpWaitsWhileAFingerIsDownAndShowsWhenItLifts() {
        engine.upsert(source("a"))
        engine.setHeld(true)
        val version = snapshot.version
        engine.postAlert(alert("x"))
        assertNull("nothing takes over under the finger", snapshot.alert)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertEquals("but it is in the queue", listOf("x"), engine.alerts.map { it.id })
        assertTrue(snapshot.version > version)
        assertConsistent()

        assertTrue(engine.setHeld(false))
        assertEquals("x", snapshot.alert?.id)
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        assertConsistent()
    }

    @Test
    fun thePopUpUnderAFingerStaysUntilItEndsAndTheNextOneWaits() {
        engine.postAlert(alert("x"))
        engine.postAlert(alert("y"))
        engine.setHeld(true)
        assertEquals("x", snapshot.alert?.id)

        engine.postAlert(alert("x", title = "updated"))
        assertEquals("what is showing may still update", "updated", snapshot.alert?.content?.title)

        engine.dismissAlert("x")
        assertNull("the one behind it does not slide in under the finger", snapshot.alert)
        assertConsistent()

        engine.setHeld(false)
        assertEquals("y", snapshot.alert?.id)
    }

    @Test
    fun thePillKeepsItsActivityUnderAFingerEvenWhenAMoreUrgentOneStarts() {
        engine.upsert(source("music", IslandSourceKind.MEDIA))
        engine.setHeld(true)
        engine.upsert(source("call", IslandSourceKind.CALL))
        assertEquals("music", snapshot.selectedId)
        assertEquals("the newcomer waits beside it", listOf("music", "call"), snapshot.visibleIds)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)
        assertConsistent()

        engine.setHeld(false)
        assertEquals("call", snapshot.selectedId)
        assertConsistent()
    }

    @Test
    fun anActivityThatEndsUnderAFingerStillGoes() {
        engine.upsert(source("music", IslandSourceKind.MEDIA))
        engine.upsert(source("download", IslandSourceKind.PROGRESS))
        engine.setHeld(true)
        engine.remove("music", 2L)
        assertEquals("download", snapshot.selectedId)
        assertConsistent()
    }

    @Test
    fun holdingAndLettingGoAreReportedOnce() {
        assertFalse(engine.setHeld(false))
        assertTrue(engine.setHeld(true))
        assertFalse(engine.setHeld(true))
        assertTrue(engine.setHeld(false))
    }

    // endregion

    // region Pulling open

    private val more = content("Full text").copy(actions = listOf(IslandAction("reply", "Reply")))

    @Test
    fun aPopUpWithMoreToShowOpensInPlace() {
        engine.postAlert(alert("x").copy(detail = more))
        assertFalse(snapshot.alertOpened)
        assertSame(snapshot.alert?.content, snapshot.alertContent)

        assertTrue(engine.openAlert("x"))
        assertTrue(snapshot.alertOpened)
        assertEquals("x", snapshot.alert?.id)
        assertSame(more, snapshot.alertContent)
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        assertFalse("it is already open", engine.openAlert("x"))
    }

    @Test
    fun onlyTheShowingPopUpWithMoreToShowCanBeOpened() {
        engine.postAlert(alert("plain"))
        engine.postAlert(alert("waiting").copy(detail = more))
        assertFalse("nothing more to show", engine.openAlert("plain"))
        assertFalse("not showing yet", engine.openAlert("waiting"))
        assertFalse(engine.openAlert("unknown"))
        assertFalse(snapshot.alertOpened)
    }

    @Test
    fun theNextPopUpStartsClosed() {
        engine.postAlert(alert("x").copy(detail = more))
        engine.postAlert(alert("y").copy(detail = more))
        engine.openAlert("x")
        engine.dismissAlert("x")
        assertEquals("y", snapshot.alert?.id)
        assertFalse(snapshot.alertOpened)
    }

    @Test
    fun anOpenPopUpThatLosesItsDetailCloses() {
        engine.postAlert(alert("x").copy(detail = more))
        engine.openAlert("x")
        engine.postAlert(alert("x"))
        assertFalse(snapshot.alertOpened)
        assertSame(snapshot.alert?.content, snapshot.alertContent)
    }

    @Test
    fun aPullOnAPillLeadsToItsCard() {
        engine.upsert(source("a"))
        engine.upsert(source("b"))
        val goal = snapshot.pulledOpen(locked = false)!!
        engine.setExpanded(snapshot.selectedId!!, true)
        assertEquals(snapshot.copy(version = goal.version), goal)
        assertNull("an open card has nothing more to open", snapshot.pulledOpen(locked = false))
    }

    @Test
    fun aPullOnAPopUpLeadsToTheCardOfTheActivityBehindIt() {
        engine.upsert(source("call", IslandSourceKind.CALL))
        engine.upsert(source("timer", IslandSourceKind.TIMER))
        engine.setHidden("timer", true)
        engine.postAlert(alert("done", sourceId = "timer"))
        engine.postAlert(alert("other"))
        val goal = snapshot.pulledOpen(locked = false)!!

        // What IslandInteractor does with that pull.
        engine.setHidden("timer", false)
        engine.select("timer")
        engine.setExpanded("timer", true)
        engine.clearAlerts()
        assertEquals(snapshot.copy(version = goal.version), goal)
        assertEquals(IslandPresentation.EXPANDED, goal.presentation)
        assertEquals("timer", goal.expandedSourceId)
    }

    @Test
    fun aPullOnAPopUpWithoutAnActivityOpensItsDetailUnlessThatIsPrivateAndLocked() {
        engine.postAlert(alert("x", sourceId = "notification:gone").copy(detail = more))
        val goal = snapshot.pulledOpen(locked = false)!!
        assertNull("the text is private", snapshot.copy(alert = snapshot.alert!!.let { it.copy(content = it.content.copy(sensitive = true)) }).pulledOpen(locked = true))
        engine.openAlert("x")
        assertEquals(snapshot.copy(version = goal.version), goal)
        assertNull("it is open already", snapshot.pulledOpen(locked = false))
    }

    @Test
    fun aPullOnAPlainPopUpOrOnNothingLeadsNowhere() {
        assertNull(snapshot.pulledOpen(locked = false))
        engine.postAlert(alert("x"))
        assertNull(snapshot.pulledOpen(locked = false))
    }

    @Test
    fun aSwipeUpOnACardLeadsBackToThePill() {
        engine.upsert(source("a"))
        assertNull("a pill has nothing to close", snapshot.pushedClosed())
        engine.setExpanded("a", true)
        val one = snapshot.pushedClosed()!!
        engine.collapse()
        assertEquals(snapshot.copy(version = one.version), one)

        engine.upsert(source("b"))
        engine.setExpanded(snapshot.selectedId!!, true)
        val several = snapshot.pushedClosed()!!
        engine.collapse()
        assertEquals(snapshot.copy(version = several.version), several)
        assertEquals(IslandPresentation.MULTIPLE, several.presentation)
    }

    // endregion

    // region Random walk

    @Test
    fun randomOperationsNeverPublishAnInconsistentSnapshot() {
        val random = java.util.Random(42L)
        val ids = List(8) { "s$it" }
        val kinds = IslandSourceKind.values()
        var revision = 1L
        removers += engine.addListener { assertConsistent() }

        repeat(6_000) {
            val id = ids[random.nextInt(ids.size)]
            revision++
            when (random.nextInt(16)) {
                0, 1, 2 -> engine.upsert(
                    source(id, kinds[random.nextInt(kinds.size)], revision = revision, startedAt = random.nextInt(50).toLong()),
                )
                3 -> engine.transition(id, revision, IslandLifecycle.values()[random.nextInt(6)])
                4 -> engine.remove(id, revision)
                5 -> engine.discard(id)
                6 -> engine.select(if (random.nextInt(4) == 0) null else id)
                7 -> engine.cycle(if (random.nextBoolean()) 1 else -1)
                8 -> engine.setExpanded(id, random.nextBoolean())
                9 -> engine.collapse()
                10 -> engine.setHidden(id, random.nextBoolean())
                11 -> if (random.nextInt(5) == 0) engine.restoreHidden()
                12 -> engine.postAlert(
                    alert("alert${random.nextInt(8)}", sourceId = id.takeIf { random.nextBoolean() })
                        .let { if (random.nextBoolean()) it.copy(detail = content("more")) else it },
                )
                13 -> engine.setHeld(random.nextBoolean())
                14 -> snapshot.alert?.let { engine.openAlert(it.id) }
                else -> engine.dismissAlert("alert${random.nextInt(8)}")
            }
            assertConsistent()
            if (snapshot.alertOpened) assertNotNull("only a pop up with more to show can be open", snapshot.alert?.detail)
            val known = snapshot.sourcesById.keys
            assertTrue("hidden IDs must be known", known.containsAll(engine.hiddenSourceIds))
        }
    }

    // endregion

    // region One place per app

    private fun notif(key: String, app: String, startedAt: Long = 0L, kind: IslandSourceKind = IslandSourceKind.PROGRESS, revision: Long = 1L) =
        source("notif:$key", kind = kind, publisher = app, startedAt = startedAt, revision = revision)

    @Test
    fun severalNotificationsOfOneAppShareOnePlace() {
        engine.upsert(notif("a1", "com.a", startedAt = 1L))
        engine.upsert(notif("a2", "com.a", startedAt = 2L))
        engine.upsert(notif("a3", "com.a", startedAt = 3L))
        engine.upsert(notif("b1", "com.b", startedAt = 0L))

        assertEquals("the newest of each app leads", listOf("notif:a3", "notif:b1"), snapshot.visibleIds)
        assertEquals("the others are counted", 2, snapshot.queuedCount)
        assertEquals(4, snapshot.eligibleCount)
        assertEquals(IslandPresentation.MULTIPLE, snapshot.presentation)
        assertEquals("android-v4", snapshot.policyVersion)
        assertConsistent()
    }

    @Test
    fun oneAppDoesNotPushOtherAppsOut() {
        for (i in 1..5) engine.upsert(notif("a$i", "com.a", startedAt = 10L + i))
        engine.upsert(notif("b", "com.b", startedAt = 2L))
        engine.upsert(notif("c", "com.c", startedAt = 1L))

        assertEquals(listOf("notif:a5", "notif:b", "notif:c"), snapshot.visibleIds)
        assertEquals(4, snapshot.queuedCount)
    }

    @Test
    fun musicAndANotificationOfTheSameAppBothShow() {
        engine.upsert(source("media:com.a", kind = IslandSourceKind.MEDIA, publisher = "com.a"))
        engine.upsert(notif("download", "com.a"))

        assertEquals(setOf("media:com.a", "notif:download"), snapshot.visibleIds.toSet())
        assertEquals(0, snapshot.queuedCount)
    }

    @Test
    fun twoPlayersOfOneAppShareOnePlace() {
        engine.upsert(source("media:one", kind = IslandSourceKind.MEDIA, publisher = "com.a", startedAt = 1L))
        engine.upsert(source("media:two", kind = IslandSourceKind.MEDIA, publisher = "com.a", startedAt = 2L))
        engine.upsert(source("media:other", kind = IslandSourceKind.MEDIA, publisher = "com.b", startedAt = 0L))

        assertEquals(listOf("media:two", "media:other"), snapshot.visibleIds)
        assertEquals(1, snapshot.queuedCount)
    }

    @Test
    fun whatThePhoneItselfShowsIsNeverGrouped() {
        // The torch and charging come from one publisher and keep a place each.
        engine.upsert(source("device:torch", kind = IslandSourceKind.SYSTEM, publisher = "device", startedAt = 2L))
        engine.upsert(source("device:charging", kind = IslandSourceKind.SYSTEM, publisher = "device", startedAt = 1L))

        assertEquals(listOf("device:torch", "device:charging"), snapshot.visibleIds)
        assertEquals(0, snapshot.queuedCount)
    }

    @Test
    fun anActivitySwipedToStandsInForItsApp() {
        engine.upsert(notif("a1", "com.a", startedAt = 1L))
        engine.upsert(notif("a2", "com.a", startedAt = 2L))
        engine.upsert(notif("b1", "com.b", startedAt = 0L))
        assertEquals(listOf("notif:a2", "notif:b1"), snapshot.visibleIds)

        assertTrue(engine.select("notif:a1"))

        assertEquals("its app has no bubble beside it", listOf("notif:a1", "notif:b1"), snapshot.visibleIds)
        assertEquals(1, snapshot.queuedCount)
        assertConsistent()

        // Swiped to the other app: the first app is shown by its leader again.
        assertTrue(engine.select("notif:b1"))
        assertEquals(listOf("notif:b1", "notif:a2"), snapshot.visibleIds)
    }

    @Test
    fun whenTheLeaderEndsTheNextOfItsAppTakesThePlace() {
        engine.upsert(notif("a1", "com.a", startedAt = 1L))
        engine.upsert(notif("a2", "com.a", startedAt = 2L))
        engine.upsert(notif("b1", "com.b", startedAt = 0L))
        var publishes = 0
        removers += engine.addListener { publishes++ }

        engine.remove("notif:a2", 2L)

        assertEquals("in the same publish", 1, publishes)
        assertEquals(listOf("notif:a1", "notif:b1"), snapshot.visibleIds)
        assertEquals(0, snapshot.queuedCount)
    }

    @Test
    fun aHiddenLeaderLetsTheNextOfItsAppLead() {
        engine.upsert(notif("a1", "com.a", startedAt = 1L))
        engine.upsert(notif("a2", "com.a", startedAt = 2L))

        engine.setHidden("notif:a2", true)

        assertEquals(listOf("notif:a1"), snapshot.visibleIds)
        assertEquals(0, snapshot.queuedCount)
    }

    @Test
    fun swipingSidewaysStillVisitsEveryActivityOfAnApp() {
        engine.upsert(notif("a1", "com.a", startedAt = 1L))
        engine.upsert(notif("a2", "com.a", startedAt = 2L))
        engine.upsert(notif("a3", "com.a", startedAt = 3L))
        engine.upsert(notif("b1", "com.b", startedAt = 0L))

        val seen = ArrayList<String?>()
        repeat(4) {
            seen += snapshot.selectedId
            assertTrue(engine.cycle(1))
            assertConsistent()
        }

        assertEquals(listOf("notif:a3", "notif:a2", "notif:a1", "notif:b1"), seen)
        assertEquals("and wraps", "notif:a3", snapshot.selectedId)
    }

    @Test
    fun theHigherPriorityActivityOfAnAppLeadsIt() {
        engine.upsert(notif("upload", "com.chat", startedAt = 9L))
        engine.upsert(notif("call", "com.chat", startedAt = 1L, kind = IslandSourceKind.CALL))

        assertEquals(listOf("notif:call"), snapshot.visibleIds)
        assertEquals(1, snapshot.queuedCount)
    }

    // endregion

    // region The display filter

    private fun fullscreenTrio() {
        engine.upsert(source("media", kind = IslandSourceKind.MEDIA, startedAt = 3L))
        engine.upsert(source("timer", kind = IslandSourceKind.TIMER, startedAt = 2L))
        engine.upsert(source("call", kind = IslandSourceKind.CALL, startedAt = 1L))
    }

    @Test
    fun underTheFloorOnlyWhatIsImportantShows() {
        fullscreenTrio()
        assertEquals(3, snapshot.visibleIds.size)

        assertTrue(engine.setFloor(IslandPriority.NAVIGATION))

        assertEquals(listOf("call"), snapshot.visibleIds)
        assertEquals(0, snapshot.queuedCount)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertEquals("nothing is lost", setOf("media", "timer", "call"), snapshot.sourcesById.keys)
        assertEquals(IslandPriority.NAVIGATION, engine.priorityFloor)
        assertConsistent()

        engine.upsert(source("nav", kind = IslandSourceKind.NAVIGATION))
        assertEquals("directions are important", listOf("call", "nav"), snapshot.visibleIds)
    }

    @Test
    fun withOnlyMusicUnderTheFloorTheIslandIsIdleAndNotHiddenByTheUser() {
        engine.upsert(source("media", kind = IslandSourceKind.MEDIA))

        engine.setFloor(IslandPriority.NAVIGATION)

        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        assertFalse(snapshot.idleBecauseHidden)
        assertTrue(snapshot.hiddenIds.isEmpty())
        assertFalse("it cannot be selected either", engine.select("media"))
    }

    @Test
    fun theFloorIsReportedOnceAndNeverNegative() {
        assertFalse(engine.setFloor(0))
        assertFalse(engine.setFloor(-5))
        assertTrue(engine.setFloor(70))
        assertFalse(engine.setFloor(70))
        var publishes = 0
        removers += engine.addListener { publishes++ }
        engine.setFloor(70)
        assertEquals("the same value publishes nothing", 0, publishes)
        assertTrue(engine.setFloor(0))
        assertEquals(1, publishes)
    }

    @Test
    fun loweringTheFloorGivesBackTheUsersChoiceAndTheBubbles() {
        fullscreenTrio()
        assertTrue(engine.select("media"))
        assertEquals(listOf("media", "call", "timer"), snapshot.visibleIds)

        engine.setFloor(IslandPriority.NAVIGATION)
        assertEquals("call", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)

        engine.setFloor(0)
        assertEquals("media", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.USER, snapshot.selectionOrigin)
        assertEquals(listOf("media", "call", "timer"), snapshot.visibleIds)
        assertConsistent()
    }

    @Test
    fun aChoiceMadeUnderTheFloorReplacesTheOneKeptForLater() {
        fullscreenTrio()
        engine.upsert(source("nav", kind = IslandSourceKind.NAVIGATION))
        engine.select("media")
        engine.setFloor(IslandPriority.NAVIGATION)

        assertTrue(engine.select("nav"))
        engine.setFloor(0)

        assertEquals("nav", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.USER, snapshot.selectionOrigin)
    }

    @Test
    fun aKeptChoiceThatEndedOrWasHiddenIsNotGivenBack() {
        fullscreenTrio()
        engine.select("media")
        engine.setFloor(IslandPriority.NAVIGATION)
        engine.remove("media", 2L)
        engine.setFloor(0)
        assertEquals("call", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)

        engine.select("timer")
        engine.setFloor(IslandPriority.NAVIGATION)
        engine.setHidden("timer", true)
        engine.setHidden("timer", false)
        engine.setFloor(0)
        assertEquals("call", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.AUTOMATIC, snapshot.selectionOrigin)
    }

    @Test
    fun theFloorLeavesHiddenMarksAlone() {
        fullscreenTrio()
        engine.setHidden("media", true)
        engine.setHidden("call", true)

        engine.setFloor(IslandPriority.NAVIGATION)
        assertEquals(setOf("media", "call"), engine.hiddenSourceIds)
        assertEquals(setOf("media", "call"), snapshot.hiddenIds)
        assertTrue("the call is hidden by the user, and says so", snapshot.idleBecauseHidden)

        engine.setFloor(0)
        assertEquals(setOf("media", "call"), engine.hiddenSourceIds)
        assertEquals(listOf("timer"), snapshot.visibleIds)
    }

    @Test
    fun aTimerThatFinishesUnderTheFloorAppears() {
        engine.upsert(source("timer", kind = IslandSourceKind.TIMER))
        engine.setFloor(IslandPriority.NAVIGATION)
        assertTrue(snapshot.visibleIds.isEmpty())

        engine.upsert(source("timer", kind = IslandSourceKind.TIMER, revision = 2L, priority = IslandPriority.TIMER_FINISHED))

        assertEquals(listOf("timer"), snapshot.visibleIds)
    }

    @Test
    fun underTheFloorOnlyAnUrgentPopUpIsTaken() {
        engine.setFloor(IslandPriority.NAVIGATION)

        assertFalse(engine.postAlert(alert("message")))
        assertNull(snapshot.alert)
        assertTrue(engine.alerts.isEmpty())

        assertTrue(engine.postAlert(alert("call").copy(urgent = true)))
        assertEquals("call", snapshot.alert?.id)
        assertConsistent()

        engine.setFloor(0)
        assertTrue("and everything is taken again afterwards", engine.postAlert(alert("message")))
        assertEquals(listOf("call", "message"), engine.alerts.map { it.id })
    }

    @Test
    fun raisingTheFloorLetsOrdinaryPopUpsGo() {
        engine.postAlert(alert("message"))
        engine.postAlert(alert("call").copy(urgent = true))
        engine.postAlert(alert("charging"))
        // Re pinned: the call used to wait behind the message. An urgent pop up now goes in front.
        assertEquals("call", snapshot.alert?.id)
        assertEquals(listOf("call", "message", "charging"), engine.alerts.map { it.id })

        engine.setFloor(IslandPriority.NAVIGATION)

        assertEquals("the urgent one stays", "call", snapshot.alert?.id)
        assertEquals(listOf("call"), engine.alerts.map { it.id })

        // Raising it further lets nothing more go, and lowering it lets nothing go at all.
        engine.setFloor(IslandPriority.CALL)
        engine.setFloor(0)
        assertEquals(listOf("call"), engine.alerts.map { it.id })
    }

    @Test
    fun anOpenCardUnderTheFloorClosesAndDoesNotReopenByItself() {
        engine.upsert(source("media", kind = IslandSourceKind.MEDIA))
        engine.setExpanded("media", true)

        engine.setFloor(IslandPriority.NAVIGATION)
        assertNull(snapshot.expandedSourceId)
        engine.setFloor(0)

        assertEquals(listOf("media"), snapshot.visibleIds)
        assertNull(snapshot.expandedSourceId)
    }

    @Test
    fun nothingIsSwappedUnderAFingerWhenTheFloorDrops() {
        fullscreenTrio()
        engine.select("media")
        engine.setFloor(IslandPriority.NAVIGATION)
        engine.setHeld(true)

        engine.setFloor(0)
        assertEquals("the call stays under the finger", "call", snapshot.selectedId)

        engine.setHeld(false)
        assertEquals("media", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.USER, snapshot.selectionOrigin)
    }

    @Test
    fun withheldSourcesStayOutButNothingAboutThemIsLost() {
        fullscreenTrio()
        engine.setHidden("timer", true)
        engine.select("media")

        assertTrue(engine.setWithheld(setOf("media", "timer", "nobody")))

        assertEquals(listOf("call"), snapshot.visibleIds)
        assertEquals(setOf("media", "timer", "call"), snapshot.sourcesById.keys)
        assertEquals("the hidden mark is kept", setOf("timer"), engine.hiddenSourceIds)
        assertEquals(setOf("media", "timer", "nobody"), engine.withheldIds)
        assertFalse(engine.setWithheld(setOf("media", "timer", "nobody")))
        assertConsistent()

        assertTrue(engine.setWithheld(emptySet()))
        assertEquals("the same selection as before", "media", snapshot.selectedId)
        assertEquals(IslandSelectionOrigin.USER, snapshot.selectionOrigin)
        assertEquals(listOf("media", "call"), snapshot.visibleIds)
        assertEquals(setOf("timer"), engine.hiddenSourceIds)
    }

    @Test
    fun resetTakesTheFilterAway() {
        engine.setFloor(IslandPriority.NAVIGATION)
        engine.setWithheld(setOf("x"))
        engine.reset()
        assertEquals(0, engine.priorityFloor)
        assertTrue(engine.withheldIds.isEmpty())
        engine.upsert(source("x", kind = IslandSourceKind.MEDIA))
        assertEquals(listOf("x"), snapshot.visibleIds)
    }

    @Test
    fun randomOperationsWithGroupsAndTheFilterStayConsistent() {
        val random = java.util.Random(7L)
        val apps = listOf("com.a", "com.b", "com.c")
        // The publisher is fixed by the ID, as it is for real sources.
        val ids = List(9) { if (it < 6) "notif:n$it" else "s$it" }
        fun appOf(id: String) = apps[ids.indexOf(id) % apps.size]
        val kinds = IslandSourceKind.values()
        var revision = 1L
        fun check() {
            assertConsistent()
            val s = snapshot
            val shown = s.visibleIds.map { s.sourcesById.getValue(it) }
            assertEquals("one place per group", shown.size, shown.map(IslandStateEngine::groupKey).toSet().size)
            for (source in shown) {
                assertTrue("nothing under the floor shows", source.priority >= engine.priorityFloor)
                assertFalse("nothing withheld shows", source.id in engine.withheldIds)
            }
            if (engine.priorityFloor > 0) assertTrue("only urgent pop ups under the floor", engine.alerts.all { it.urgent })
        }
        removers += engine.addListener { check() }

        repeat(6_000) {
            val id = ids[random.nextInt(ids.size)]
            revision++
            when (random.nextInt(16)) {
                0, 1, 2, 3 -> engine.upsert(
                    source(id, kinds[random.nextInt(kinds.size)], revision = revision, startedAt = random.nextInt(50).toLong(), publisher = appOf(id)),
                )
                4 -> engine.remove(id, revision)
                5 -> engine.discard(id)
                6 -> engine.select(if (random.nextInt(4) == 0) null else id)
                7 -> engine.cycle(if (random.nextBoolean()) 1 else -1)
                8 -> engine.setExpanded(id, random.nextBoolean())
                9 -> engine.setHidden(id, random.nextBoolean())
                10 -> engine.postAlert(alert("alert${random.nextInt(6)}").copy(urgent = random.nextBoolean()))
                11 -> engine.setHeld(random.nextBoolean())
                12 -> engine.setFloor(listOf(0, 0, IslandPriority.NAVIGATION, IslandPriority.CALL)[random.nextInt(4)])
                13 -> engine.setWithheld(if (random.nextBoolean()) emptySet() else setOf(id))
                14 -> engine.transition(id, revision, IslandLifecycle.values()[random.nextInt(6)])
                else -> engine.dismissAlert("alert${random.nextInt(6)}")
            }
            check()
        }
    }

    // endregion

    // region Pressed buttons that wait for their app

    private fun withButtons(id: String, revision: Long, vararg buttons: Pair<String, String>, progress: Float = 0.5f, enabled: Boolean = true) =
        source(id, revision = revision).let { base ->
            base.copy(
                content = base.content.copy(
                    progress = IslandProgress.Fraction(progress),
                    actions = buttons.map { (actionId, label) -> IslandAction(actionId, label, enabled = enabled) },
                ),
            )
        }

    @Test
    fun aPressedButtonIsNamedInTheSnapshotAndTheSourceIsLeftAsItWas() {
        val posted = withButtons("a", 1L, "action:0" to "Pause", "action:1" to "Cancel")
        engine.upsert(posted)
        assertTrue(snapshot.pendingActions.isEmpty())

        assertTrue(engine.markPending("a", "action:0"))

        assertEquals(setOf(pendingKey("a", "action:0")), snapshot.pendingActions)
        assertTrue(snapshot.isPending("a", "action:0"))
        assertFalse(snapshot.isPending("a", "action:1"))
        assertFalse(snapshot.isPending("b", "action:0"))
        // Owners compare content to tell a change by the app; a pressed button must not be one.
        assertEquals(posted, snapshot.sourcesById["a"])
        assertEquals(posted.content.actions, snapshot.sourcesById.getValue("a").content.actions)
        assertConsistent()
    }

    @Test
    fun onlyAButtonThatIsThereAndSwitchedOnCanWaitAndOnlyOnce() {
        assertFalse("no such activity", engine.markPending("a", "action:0"))
        engine.upsert(withButtons("a", 1L, "action:0" to "Pause"))
        assertFalse("no such button", engine.markPending("a", "action:7"))
        val version = snapshot.version
        assertTrue(engine.markPending("a", "action:0"))
        assertFalse("already waiting", engine.markPending("a", "action:0"))
        assertEquals("one press, one snapshot", version + 1, snapshot.version)

        engine.upsert(withButtons("off", 1L, "action:0" to "Pause", enabled = false))
        assertFalse("switched off", engine.markPending("off", "action:0"))
    }

    @Test
    fun anUpdateThatOnlyMovesTheProgressIsNotAnAnswer() {
        engine.upsert(withButtons("a", 1L, "action:0" to "Pause", "action:1" to "Cancel", progress = 0.1f))
        engine.markPending("a", "action:0")
        engine.releasePending("a", "action:0")
        // A download reposts several times a second.
        for (step in 2L..20L) {
            engine.upsert(withButtons("a", step, "action:0" to "Pause", "action:1" to "Cancel", progress = step / 20f))
            assertTrue("after revision $step", snapshot.isPending("a", "action:0"))
        }
        // Nor is the title, the lifecycle or another activity.
        engine.upsert(withButtons("a", 21L, "action:0" to "Pause", "action:1" to "Cancel").let { it.copy(content = it.content.copy(title = "Nearly there")) })
        engine.transition("a", 22L, IslandLifecycle.STALE)
        engine.upsert(withButtons("b", 1L, "action:0" to "Resume"))
        assertTrue(snapshot.isPending("a", "action:0"))
    }

    @Test
    fun aChangedLabelIsTheAppsAnswer() {
        engine.upsert(withButtons("a", 1L, "action:0" to "Pause", "action:1" to "Cancel"))
        engine.markPending("a", "action:0")
        engine.markPending("a", "action:1")
        engine.releasePending("a", "action:0")
        engine.releasePending("a", "action:1")

        engine.upsert(withButtons("a", 2L, "action:0" to "Resume", "action:1" to "Cancel"))

        assertTrue("every button of the activity is free again", snapshot.pendingActions.isEmpty())
        assertFalse(engine.buttonsJustChanged("a"))
    }

    @Test
    fun aChangedSetOfButtonsIsAnAnswerToo() {
        for (answer in listOf(
            arrayOf("action:0" to "Pause"),
            arrayOf("action:0" to "Pause", "action:1" to "Cancel", "action:2" to "Share"),
            arrayOf("action:1" to "Pause", "action:0" to "Cancel"),
            arrayOf(),
        )) {
            engine.reset()
            engine.upsert(withButtons("a", 1L, "action:0" to "Pause", "action:1" to "Cancel"))
            engine.markPending("a", "action:0")
            engine.releasePending("a", "action:0")
            engine.upsert(withButtons("a", 2L, *answer))
            assertTrue("answer ${answer.map { it.first }}", snapshot.pendingActions.isEmpty())
        }
    }

    @Test
    fun anAnswerInsideTheShortestDimmedTimeIsKeptUntilThatTimeIsOver() {
        engine.upsert(withButtons("a", 1L, "action:0" to "Answer"))
        engine.markPending("a", "action:0")

        // The app answers at once: what sits under the finger is now another button.
        engine.upsert(withButtons("a", 2L, "action:0" to "Hang up"))
        assertTrue("still dimmed", snapshot.isPending("a", "action:0"))
        assertTrue(engine.buttonsJustChanged("a"))
        assertFalse(engine.buttonsJustChanged("b"))

        assertTrue(engine.releasePending("a", "action:0"))
        assertTrue(snapshot.pendingActions.isEmpty())
        assertFalse(engine.buttonsJustChanged("a"))
        assertFalse("nothing left to release", engine.releasePending("a", "action:0"))
    }

    @Test
    fun withoutAnAnswerTheButtonWaitsUntilItIsLetGo() {
        engine.upsert(withButtons("a", 1L, "action:0" to "Mark done"))
        engine.markPending("a", "action:0")
        assertFalse("the short time is over, the app has not answered", engine.releasePending("a", "action:0"))
        assertTrue(snapshot.isPending("a", "action:0"))

        assertTrue(engine.clearPending("a", "action:0"))
        assertTrue(snapshot.pendingActions.isEmpty())
        assertFalse(engine.clearPending("a", "action:0"))
        // The same button can be pressed again afterwards.
        assertTrue(engine.markPending("a", "action:0"))
    }

    @Test
    fun aPressedButtonGoesWithItsActivity() {
        val endings = listOf<(String) -> Unit>(
            { engine.discard(it) },
            { engine.remove(it, 9L) },
            { engine.transition(it, 9L, IslandLifecycle.DISMISSED) },
            // Unavailable takes the buttons away, which is a change of buttons.
            { engine.transition(it, 9L, IslandLifecycle.UNAVAILABLE); engine.releasePending(it, "action:0") },
        )
        for ((index, end) in endings.withIndex()) {
            engine.reset()
            engine.upsert(withButtons("a", 1L, "action:0" to "Pause"))
            engine.upsert(withButtons("b", 1L, "action:0" to "Pause"))
            engine.markPending("a", "action:0")
            engine.markPending("b", "action:0")
            end("a")
            assertEquals("ending $index", setOf(pendingKey("b", "action:0")), snapshot.pendingActions)
            assertConsistent()
        }
    }

    @Test
    fun aDiscardedActivityThatComesBackStartsWithNoButtonWaiting() {
        engine.upsert(withButtons("a", 1L, "action:0" to "Pause"))
        engine.markPending("a", "action:0")
        engine.discard("a")
        engine.upsert(withButtons("a", 1L, "action:0" to "Pause"))
        assertTrue(snapshot.pendingActions.isEmpty())
        assertFalse(engine.buttonsJustChanged("a"))
    }

    @Test
    fun everythingWaitingCanBeLetGoAtOnceAndAResetLeavesNothing() {
        engine.upsert(withButtons("a", 1L, "action:0" to "Pause"))
        engine.upsert(withButtons("b", 1L, "action:0" to "Pause"))
        assertFalse(engine.clearPending())
        engine.markPending("a", "action:0")
        engine.markPending("b", "action:0")
        assertTrue(engine.clearPending())
        assertTrue(snapshot.pendingActions.isEmpty())

        engine.markPending("a", "action:0")
        engine.reset()
        assertTrue(snapshot.pendingActions.isEmpty())
    }

    @Test
    fun waitingButtonsNeverOutliveTheirActivitiesWhateverHappens() {
        val random = java.util.Random(20261215L)
        val ids = listOf("a", "b", "c")
        val labels = listOf("Pause", "Resume", "Cancel")
        var revision = 1L
        repeat(3_000) {
            val id = ids[random.nextInt(ids.size)]
            revision++
            when (random.nextInt(9)) {
                0, 1 -> engine.upsert(withButtons(id, revision, "action:0" to labels[random.nextInt(3)], "action:1" to "Cancel"))
                2 -> engine.markPending(id, "action:${random.nextInt(3)}")
                3 -> engine.releasePending(id, "action:${random.nextInt(2)}")
                4 -> engine.clearPending(id, "action:${random.nextInt(2)}")
                5 -> engine.discard(id)
                6 -> engine.transition(id, revision, IslandLifecycle.values()[random.nextInt(6)])
                7 -> engine.setHidden(id, random.nextBoolean())
                else -> engine.upsert(withButtons(id, revision, "action:0" to "Pause", progress = random.nextFloat()))
            }
            val s = snapshot
            for (key in s.pendingActions) {
                assertTrue("$key waits on an activity that is gone", key.substringBefore('|') in s.sourcesById)
            }
            assertConsistent()
        }
    }

    // endregion

    // region Notification lifecycle: going off, new stages, stopped updating

    @Test
    fun anActivityThatStoppedUpdatingGivesThePillToOneThatIsAlive() {
        engine.upsert(source("upload", IslandSourceKind.PROGRESS))
        engine.upsert(source("note", IslandSourceKind.OTHER))
        assertEquals("upload", snapshot.selectedId)
        engine.upsert(source("upload", IslandSourceKind.PROGRESS, lifecycle = IslandLifecycle.STALE, revision = 2L, priority = IslandPriority.STALE))
        assertEquals("note", snapshot.selectedId)
        // Still there, as a bubble, and still something that may take a slot.
        assertEquals(listOf("note", "upload"), snapshot.visibleIds)
        assertTrue(snapshot.isRunning("upload"))
        // Alive again, it is back where it was.
        engine.upsert(source("upload", IslandSourceKind.PROGRESS, revision = 3L))
        assertEquals("upload", snapshot.selectedId)
        assertConsistent()
    }

    @Test
    fun aStaleActivityAloneStillShows() {
        engine.upsert(source("upload", IslandSourceKind.PROGRESS, lifecycle = IslandLifecycle.STALE, priority = IslandPriority.STALE))
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertEquals("upload", snapshot.selectedId)
    }

    @Test
    fun parkingAnActivityIsNotHidingIt() {
        engine.upsert(source("upload", IslandSourceKind.PROGRESS, lifecycle = IslandLifecycle.STALE, revision = 7L, priority = IslandPriority.STALE))
        assertTrue(engine.discard("upload"))
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        assertTrue(snapshot.hiddenIds.isEmpty())
        assertFalse("nothing to bring back by pulling on the camera", snapshot.idleBecauseHidden)
        assertFalse(engine.restoreHidden())
        assertNull(snapshot.sourcesById["upload"])
        // No tombstone: the same ID is taken again, at any revision, the moment its app updates it.
        assertTrue(engine.upsert(source("upload", IslandSourceKind.PROGRESS, revision = 8L)))
        assertEquals("upload", snapshot.selectedId)
        assertEquals(IslandLifecycle.ACTIVE, snapshot.selected!!.lifecycle)
        assertConsistent()
    }

    @Test
    fun aHiddenActivityThatWasParkedIsNoLongerListedAsHidden() {
        engine.upsert(source("upload", IslandSourceKind.PROGRESS))
        engine.setHidden("upload", true)
        assertTrue("upload" in snapshot.hiddenIds)
        engine.discard("upload")
        assertTrue(snapshot.hiddenIds.isEmpty())
    }

    @Test
    fun aPopUpForARestoredActivityShowsAndPullsOpenToItsCard() {
        engine.upsert(source("ride", IslandSourceKind.LIVE_UPDATE))
        engine.setHidden("ride", true)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        // What the adapter does on a new stage: bring it back, then open for a moment.
        assertTrue(engine.setHidden("ride", false))
        assertTrue(engine.postAlert(alert("notif-update:ride", sourceId = "ride")))
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        assertEquals("ride", snapshot.alert!!.sourceId)
        val goal = snapshot.pulledOpen(locked = false)!!
        assertEquals(IslandPresentation.EXPANDED, goal.presentation)
        assertEquals("ride", goal.expandedSourceId)
        assertNull(goal.alert)
    }

    @Test
    fun aPopUpGoesWhenItsActivityIsDiscarded() {
        engine.upsert(source("ride", IslandSourceKind.LIVE_UPDATE))
        engine.postAlert(alert("first"))
        engine.postAlert(alert("notif-update:ride", sourceId = "ride"))
        engine.postAlert(alert("notif-alert:ride", sourceId = "ride"))
        assertEquals(3, engine.alerts.size)
        engine.discard("ride")
        // Showing or waiting, both are gone. The unrelated one stays.
        assertEquals(listOf("first"), engine.alerts.map { it.id })
    }

    @Test
    fun aCardThatStaysExpandsOnAPullAndLeavesThePillOnASwipe() {
        engine.upsert(source("alarm", IslandSourceKind.TIMER, priority = IslandPriority.TIMER_FINISHED))
        val card = alert("notif-alert:alarm", sourceId = "alarm").copy(untilDismissed = true, urgent = true)
        engine.postAlert(card)
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        // Pull down: the alarm's own card.
        val goal = snapshot.pulledOpen(locked = false)!!
        assertEquals("alarm", goal.expandedSourceId)
        // Swipe away: the card goes and the pill with its bell stays.
        assertTrue(engine.dismissAlert(card.id))
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertEquals("alarm", snapshot.selectedId)
        assertEquals(IslandPriority.TIMER_FINISHED, snapshot.selected!!.priority)
    }

    @Test
    fun aCardThatStaysIsShownOverAFullscreenAppSetToImportantOnly() {
        engine.setFloor(IslandPriority.TIMER_FINISHED)
        assertFalse(engine.postAlert(alert("message")))
        assertTrue(engine.postAlert(alert("alarm").copy(untilDismissed = true, urgent = true)))
        assertEquals("alarm", snapshot.alert!!.id)
    }

    @Test
    fun theEngineSaysWhetherAFingerIsDown() {
        assertFalse(engine.isHeld)
        engine.setHeld(true)
        assertTrue(engine.isHeld)
        engine.setHeld(false)
        assertFalse(engine.isHeld)
        engine.setHeld(true)
        engine.reset()
        assertFalse(engine.isHeld)
    }

    // endregion
}
