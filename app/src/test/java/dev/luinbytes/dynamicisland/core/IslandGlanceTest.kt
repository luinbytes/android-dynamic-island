package dev.luinbytes.dynamicisland.core

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * When the pull down glance may open, what opens it and what takes it away again. The engine
 * keeps it ready and apart from the activities; it shows only as the card it is pulled open to.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IslandGlanceTest {
    private val engine = IslandStateEngine
    private val snapshot: IslandSnapshot get() = engine.snapshot

    private val glance = IslandGlance(
        date = "Mon 21 Dec",
        event = IslandGlance.Event("Standup", "10:30"),
        batteries = listOf(IslandGlance.Battery(IslandGlance.Device.PHONE, 82)),
    )

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
    }

    @After
    fun tearDown() {
        IslandInteractor.touch(false)
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun ready(revision: Long = 1L, what: IslandGlance = glance) = engine.setGlance(what.source(revision))

    private fun start(id: String) = engine.upsert(
        IslandSource(
            id, IslandSourceKind.OTHER, IslandLifecycle.ACTIVE, 1L, "test", 0L,
            IslandContent(IslandTemplate.STATUS, IslandIcon.Glyph(IslandGlyph.APP), IslandPalette.WHITE, id),
        ),
    )

    private fun popUp(id: String) = engine.postAlert(
        IslandAlert(id, IslandContent(IslandTemplate.MESSAGE, IslandIcon.Glyph(IslandGlyph.APP), IslandPalette.WHITE, id)),
    )

    private fun open() = engine.setExpanded(IslandGlance.ID, true)

    @Test
    fun aReadyGlanceTakesNoPlaceUntilItIsPulledOpen() {
        ready()
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        assertEquals(IslandGlance.ID, snapshot.glance?.id)
        assertFalse(snapshot.glanceOpen)
        assertTrue("it is not an activity", snapshot.sourcesById.isEmpty())
        assertEquals(0, snapshot.eligibleCount)

        assertTrue(open())
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
        assertTrue(snapshot.glanceOpen)
        assertEquals(IslandGlance.ID, snapshot.selectedId)
        assertEquals(listOf(IslandGlance.ID), snapshot.visibleIds)
        assertEquals(glance, snapshot.selected?.content?.glance)

        assertTrue(engine.collapse())
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
        assertFalse(snapshot.glanceOpen)
        assertTrue(snapshot.sourcesById.isEmpty())
    }

    @Test
    fun theSameGlanceAgainPublishesNothing() {
        ready()
        val version = snapshot.version
        assertFalse(ready())
        assertEquals(version, snapshot.version)
        assertTrue("a newer word does", ready(2L, glance.copy(date = "Tue 22 Dec")))
        assertEquals("Tue 22 Dec", snapshot.glance?.content?.glance?.date)
    }

    @Test
    fun itOpensOnlyWhileNothingElseIsOnTheIsland() {
        assertFalse("there is none", open())

        ready()
        start("case:a")
        assertFalse("an activity shows", open())

        engine.setHidden("case:a", true)
        assertTrue(snapshot.idleBecauseHidden)
        assertFalse("a pull brings the hidden one back instead", open())
        assertNull(snapshot.pulledOpen(locked = false))

        engine.reset()
        ready()
        engine.setFloor(IslandPriority.CALL)
        assertNull("a fullscreen app keeps it away", snapshot.glance)
        assertFalse(open())

        engine.setFloor(0)
        popUp("alert:a")
        assertFalse("a pop up shows", open())
    }

    @Test
    fun aSidewaysSwipeOnTheStatusBarBringsBackWhatWasHiddenOrOpensTheGlance() {
        ready()
        start("case:a")
        engine.setHidden("case:a", true)
        IslandInteractor.swipe(IslandSwipe.RIGHT)
        assertEquals("case:a", snapshot.selectedId)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)

        engine.reset()
        ready()
        IslandInteractor.swipe(IslandSwipe.LEFT)
        assertTrue(snapshot.glanceOpen)
    }

    @Test
    fun itGoesTheMomentSomethingLiveArrives() {
        ready()
        open()
        start("case:a")
        assertFalse(snapshot.glanceOpen)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        assertEquals("case:a", snapshot.selectedId)

        engine.reset()
        ready()
        open()
        popUp("alert:a")
        assertFalse(snapshot.glanceOpen)
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        engine.dismissAlerts { true }
        assertEquals("it does not come back by itself", IslandPresentation.IDLE, snapshot.presentation)
    }

    @Test
    fun aFingerOnItKeepsItUntilTheFingerLifts() {
        ready()
        open()
        engine.setHeld(true)
        start("case:a")
        popUp("alert:a")
        assertTrue(snapshot.glanceOpen)
        assertNull(snapshot.alert)

        engine.setHeld(false)
        assertFalse(snapshot.glanceOpen)
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
    }

    @Test
    fun itClosesWhenItsOwnerTakesItAway() {
        ready()
        open()
        engine.setHeld(true)
        assertTrue(engine.setGlance(null))
        assertFalse(snapshot.glanceOpen)
        assertNull(snapshot.glance)
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)

        engine.setHeld(false)
        ready()
        open()
        engine.setFloor(IslandPriority.CALL)
        assertFalse("the floor goes up under a finger too", snapshot.glanceOpen)
    }

    @Test
    fun aNewerGlanceUpdatesTheOpenCardInPlace() {
        ready()
        open()
        ready(2L, glance.copy(batteries = listOf(IslandGlance.Battery(IslandGlance.Device.PHONE, 81))))
        assertTrue(snapshot.glanceOpen)
        assertEquals(81, snapshot.selected?.content?.glance?.batteries?.single()?.percent)
    }

    @Test
    fun thePullAndThePushTheRendererPreviewsMatchWhatHappens() {
        ready()
        val goal = snapshot.pulledOpen(locked = false)
        assertTrue(goal?.glanceOpen == true)
        open()
        assertEquals(goal?.copy(version = snapshot.version), snapshot)
        assertNull("it has no pill to close to", snapshot.pushedClosed())
    }

    @Test
    fun aPullOrAHoldOnTheRestingCameraOpensItAndATapDoesNot() {
        ready()
        IslandInteractor.tap()
        assertFalse(snapshot.glanceOpen)

        IslandInteractor.swipe(IslandSwipe.DOWN)
        assertTrue(snapshot.glanceOpen)
        IslandInteractor.swipe(IslandSwipe.DOWN)
        assertTrue("a second pull changes nothing", snapshot.glanceOpen)
        IslandInteractor.swipe(IslandSwipe.LEFT)
        assertTrue("there is nothing beside it", snapshot.glanceOpen)
        IslandInteractor.swipe(IslandSwipe.UP)
        assertFalse(snapshot.glanceOpen)

        IslandInteractor.longPress()
        assertTrue(snapshot.glanceOpen)
        IslandInteractor.outsideTouch()
        assertFalse(snapshot.glanceOpen)
    }

    @Test
    fun aPullOnTheCameraStillBringsBackWhatWasHidden() {
        ready()
        start("case:a")
        engine.setHidden("case:a", true)
        IslandInteractor.swipe(IslandSwipe.DOWN)
        assertFalse(snapshot.glanceOpen)
        assertEquals("case:a", snapshot.selectedId)
    }

    @Test
    fun aLockedPhoneShowsOnlyTheTimeOfAPrivateEvent() {
        val private = glance.copy(event = IslandGlance.Event("Doctor", "16:00", private = true))
        val content = private.source(1L).content
        assertEquals("Doctor", content.forDisplay(locked = false).glance?.event?.title)
        val locked = content.forDisplay(locked = true).glance
        assertEquals(PRIVATE_EVENT_TITLE, locked?.event?.title)
        assertEquals("16:00", locked?.event?.time)
        assertEquals(private.batteries, locked?.batteries)
        assertEquals("a public event shows", "Standup", glance.source(1L).content.forDisplay(locked = true).glance?.event?.title)
    }

    @Test
    fun aBatteryIsLowAtTwentyAndUnderUnlessItCharges() {
        fun low(percent: Int, charging: Boolean = false) = IslandGlance.Battery(IslandGlance.Device.PHONE, percent, charging).low
        assertTrue(low(20))
        assertFalse(low(21))
        assertFalse(low(5, charging = true))
    }

    @Test
    fun theBatteryBesideAnActivityOpensItOverTheActivityAndGivesThePillBack() {
        ready()
        start("case:a")
        start("case:b")
        val pill = snapshot
        IslandInteractor.tapStatus()
        assertTrue(snapshot.glanceOpen)
        assertEquals("a swipe up leads back to the pill", pill.presentation, snapshot.pushedClosed()?.presentation)
        assertEquals(pill.selectedId, snapshot.pushedClosed()?.selectedId)

        start("case:a")
        ready(2L, glance.copy(date = "Tue 22 Dec"))
        assertTrue("what was live already may go on", snapshot.glanceOpen)
        IslandInteractor.swipe(IslandSwipe.LEFT)
        assertTrue(snapshot.glanceOpen)

        IslandInteractor.swipe(IslandSwipe.UP)
        assertFalse(snapshot.glanceOpen)
        assertEquals(pill.presentation, snapshot.presentation)
        assertEquals("a sideways swipe on the card moved nothing", pill.selectedId, snapshot.selectedId)
        assertNull(snapshot.behindRestCard)
    }

    @Test
    fun somethingNewStillClosesACardOpenedBesideAnActivity() {
        ready()
        start("case:a")
        IslandInteractor.tapStatus()
        start("case:new")
        assertFalse(snapshot.glanceOpen)

        IslandInteractor.tapStatus()
        popUp("alert:a")
        assertFalse(snapshot.glanceOpen)
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        IslandInteractor.tapStatus()
        assertFalse("never over a pop up", snapshot.glanceOpen)
    }

    @Test
    fun theActivityMayEndUnderTheCard() {
        ready()
        start("case:a")
        IslandInteractor.tapStatus()
        engine.discard("case:a")
        assertTrue(snapshot.glanceOpen)
        assertNull("nothing to go back to", snapshot.pushedClosed())
        engine.collapse()
        assertEquals(IslandPresentation.IDLE, snapshot.presentation)
    }

    @Test
    fun theNotificationsOpenBesideAnActivityOnlyFromTheClock() {
        val card = glance.source(1L).copy(id = "notif:all")
        start("case:a")
        assertFalse(engine.setNotifications(card))
        assertTrue(engine.besideActivity { engine.setNotifications(card) })
        assertEquals("notif:all", snapshot.expandedSourceId)
        assertTrue("and stay as they change", engine.setNotifications(card.copy(revision = 2L)))
        popUp("alert:a")
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        engine.dismissAlerts { true }
        assertEquals("a pop up gives them back", "notif:all", snapshot.expandedSourceId)
        start("case:new")
        assertFalse(engine.notificationsOpen)
    }

    @Test
    fun aPopUpPulledDownOverTheNotificationsOpensItsActivity() {
        start("case:a")
        assertTrue(engine.besideActivity { engine.setNotifications(glance.source(1L).copy(id = "notif:all")) })
        engine.postAlert(IslandAlert("update:a", glance.source(1L).content, sourceId = "case:a"))
        assertEquals("what the drag previews", "case:a", snapshot.pulledOpen(locked = false)?.expandedSourceId)
        IslandInteractor.touch(true)
        IslandInteractor.swipe(IslandSwipe.DOWN)
        IslandInteractor.touch(false)
        assertEquals("case:a", snapshot.expandedSourceId)
        assertFalse(engine.notificationsOpen)
    }
}
