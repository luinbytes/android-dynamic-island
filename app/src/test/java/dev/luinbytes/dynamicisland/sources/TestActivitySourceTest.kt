package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.os.Looper
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.CardRowKind
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The activity behind "Show a test activity": it shows, it can be ended, and it ends itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TestActivitySourceTest {
    private val engine = IslandStateEngine
    private val id = TestActivitySource.SOURCE_ID

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        TestActivitySource.end("test set up")
    }

    @After
    fun tearDown() {
        TestActivitySource.end("test tear down")
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    @Test
    fun theButtonPutsOneActivityInTheIsland() {
        TestActivitySource.show(now = 1_000L)
        val source = engine.snapshot.sourcesById.getValue(id)
        assertEquals(IslandSourceKind.PROGRESS, source.kind)
        assertEquals(IslandSamples.testActivity(1_000L), source.content)
        assertEquals(listOf(id), engine.snapshot.visibleIds)
        assertEquals(IslandPresentation.COMPACT, engine.snapshot.presentation)
        assertTrue(TestActivitySource.showing)
    }

    @Test
    fun theIdBelongsToThisAdapterSoItsButtonIsRouted() {
        assertEquals(TestActivitySource.idPrefix, id.substringBefore(':'))
        assertEquals(TestActivitySource.ACTION_END, IslandSamples.testActivity().actions.single().id)
    }

    @Test
    fun pressingItAgainStartsTheMinuteAgainAndKeepsOneActivity() {
        TestActivitySource.show(now = 1_000L)
        TestActivitySource.show(now = 31_000L)
        assertEquals(listOf(id), engine.snapshot.visibleIds)
        assertEquals(31_000L + IslandSamples.TEST_ACTIVITY_MS, TestActivitySource.endsAt)
        val progress = engine.snapshot.sourcesById.getValue(id).content.progress as IslandProgress.Timed
        assertEquals(31_000L, progress.startElapsedRealtime)
    }

    @Test
    fun endRemovesItAndASecondPressDoesNothing() {
        TestActivitySource.show()
        assertTrue(TestActivitySource.performAction(id, TestActivitySource.ACTION_END))
        assertFalse(id in engine.snapshot.visibleIds)
        assertFalse(TestActivitySource.showing)
        assertFalse(TestActivitySource.performAction(id, TestActivitySource.ACTION_END))
    }

    @Test
    fun anUnknownButtonOrSourceIsRefused() {
        TestActivitySource.show()
        assertFalse(TestActivitySource.performAction(id, "pause"))
        assertFalse(TestActivitySource.performAction("test:other", TestActivitySource.ACTION_END))
        assertTrue(TestActivitySource.showing)
    }

    @Test
    fun itEndsItselfAfterAMinute() {
        TestActivitySource.show()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(IslandSamples.TEST_ACTIVITY_MS - 1L))
        assertTrue(id in engine.snapshot.visibleIds)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2L))
        assertFalse(id in engine.snapshot.visibleIds)
        assertNull(TestActivitySource.endsAt)
    }

    @Test
    fun aMinuteThatPassedWhileThePhoneSleptEndsItWhenTheScreenComesOn() {
        TestActivitySource.show(now = 1_000L)
        TestActivitySource.checkExpiry(now = 1_000L + IslandSamples.TEST_ACTIVITY_MS - 1L)
        assertTrue(TestActivitySource.showing)
        TestActivitySource.checkExpiry(now = 1_000L + IslandSamples.TEST_ACTIVITY_MS)
        assertFalse(TestActivitySource.showing)
        assertFalse(id in engine.snapshot.visibleIds)
    }

    @Test
    fun itCanBeShownAgainAfterItEnded() {
        TestActivitySource.show()
        TestActivitySource.end("test")
        TestActivitySource.show()
        assertEquals(listOf(id), engine.snapshot.visibleIds)
    }

    @Test
    fun itOpensNothingWhenItIsNotShowing() {
        assertFalse(TestActivitySource.open(id))
    }

    @Test
    fun theCardIsATitleABarAndOneButtonAndThePillCarriesARing() {
        val content = IslandSamples.testActivity(0L)
        assertEquals(IslandTemplate.PROGRESS, content.template)
        assertTrue(content.accessory is IslandAccessory.Ring)
        assertEquals(IslandProgress.Timed(0L, IslandSamples.TEST_ACTIVITY_MS), content.progress)
        val rows = IslandCards.plan(content, IslandPresentation.EXPANDED, 300f).rows.map { it.kind }
        assertTrue("a progress bar", CardRowKind.PROGRESS in rows)
        assertEquals("nothing of a timer card", false, CardRowKind.TIMER in rows)
    }

    @Test
    fun theButtonBringsItBackAfterASwipe() {
        TestActivitySource.show()
        engine.setHidden(id, true)
        assertTrue(engine.snapshot.visibleIds.isEmpty())
        TestActivitySource.show()
        assertEquals(listOf(id), engine.snapshot.visibleIds)
    }
}
