package dev.luinbytes.dynamicisland.core

import android.app.Application
import dev.luinbytes.dynamicisland.IslandRuntime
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
 * What each gesture does to the engine. The IDs here belong to no adapter, so nothing is opened
 * and no button is pressed; haptics have no device to play on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IslandInteractorTest {
    private val engine = IslandStateEngine
    private val snapshot: IslandSnapshot get() = engine.snapshot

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

    private fun content(title: String) = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.APP),
        accent = IslandPalette.WHITE,
        title = title,
        subtitle = "Subtitle",
    )

    private fun start(id: String, kind: IslandSourceKind = IslandSourceKind.OTHER) = engine.upsert(
        IslandSource(id, kind, IslandLifecycle.ACTIVE, 1L, "test", 0L, 0L, content(id)),
    )

    private fun popUp(id: String, sourceId: String? = null, more: Boolean = false) = engine.postAlert(
        IslandAlert(id, content(id), sourceId = sourceId, detail = content("$id in full").takeIf { more }),
    )

    @Test
    fun aPillExpandsOnATapAPullAndAHold() {
        for (gesture in listOf<() -> Unit>({ IslandInteractor.tap() }, { IslandInteractor.swipe(IslandSwipe.DOWN) }, { IslandInteractor.longPress() })) {
            engine.reset()
            start("case:a")
            gesture()
            assertEquals("case:a", snapshot.expandedSourceId)
        }
    }

    @Test
    fun aSwipeThatLandsOnWhatTheFingerTouchedSaysItWasTaken() {
        start("case:a")
        IslandInteractor.touch(true)
        assertTrue(IslandInteractor.swipe(IslandSwipe.DOWN))
        IslandInteractor.touch(false)
        assertEquals("case:a", snapshot.expandedSourceId)
        // Without a finger down, as from a screen reader, there is nothing to have been replaced.
        assertTrue(IslandInteractor.swipe(IslandSwipe.UP))
    }

    @Test
    fun aHoldExpandsEvenWhenATapIsSetToOpenTheApp() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, tapAction = IslandTapAction.OPEN_APP))
        start("case:a")
        IslandInteractor.longPress()
        assertEquals("case:a", snapshot.expandedSourceId)
    }

    @Test
    fun aCardCollapsesOnASwipeUpAndIgnoresAPullAndAHold() {
        start("case:a")
        IslandInteractor.tap()
        IslandInteractor.swipe(IslandSwipe.DOWN)
        IslandInteractor.longPress()
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
        IslandInteractor.swipe(IslandSwipe.UP)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
    }

    @Test
    fun sidewaysOnAPillSwitchesAndHidesOnlyTheLastOne() {
        start("case:a")
        start("case:b")
        val first = snapshot.selectedId
        IslandInteractor.swipe(IslandSwipe.LEFT)
        assertTrue(snapshot.selectedId != first)
        assertTrue(snapshot.hiddenIds.isEmpty())

        engine.reset()
        start("case:a")
        IslandInteractor.swipe(IslandSwipe.RIGHT)
        assertEquals(setOf("case:a"), snapshot.hiddenIds)
        assertTrue(snapshot.idleBecauseHidden)
        IslandInteractor.swipe(IslandSwipe.DOWN)
        assertEquals("a pull on the camera brings it back", "case:a", snapshot.selectedId)
    }

    @Test
    fun sidewaysOnAPillWalksEveryActivityOfAnAppThoughTheyShareOnePlace() {
        fun notification(key: String, app: String, startedAt: Long) = engine.upsert(
            IslandSource("notif:$key", IslandSourceKind.PROGRESS, IslandLifecycle.ACTIVE, 1L, app, startedAt, startedAt, content(key)),
        )
        notification("a1", "com.a", 1L)
        notification("a2", "com.a", 2L)
        notification("b1", "com.b", 0L)
        assertEquals(listOf("notif:a2", "notif:b1"), snapshot.visibleIds)

        // The same order as before apps were grouped: newest first, whatever the app.
        val seen = ArrayList<String?>()
        repeat(3) {
            seen += snapshot.selectedId
            IslandInteractor.swipe(IslandSwipe.LEFT)
        }
        assertEquals(listOf("notif:a2", "notif:a1", "notif:b1"), seen)
        assertEquals("notif:a2", snapshot.selectedId)
        assertTrue("with others to switch to, nothing is hidden", snapshot.hiddenIds.isEmpty())
    }

    @Test
    fun aPopUpGoesOnASwipeUpOrSideways() {
        for (direction in listOf(IslandSwipe.UP, IslandSwipe.LEFT, IslandSwipe.RIGHT)) {
            popUp("x", more = true)
            IslandInteractor.swipe(direction)
            assertNull("$direction", snapshot.alert)
        }
    }

    @Test
    fun aPopUpPulledDownOrHeldOpensToItsDetail() {
        for (gesture in listOf<() -> Unit>({ IslandInteractor.swipe(IslandSwipe.DOWN) }, { IslandInteractor.longPress() })) {
            engine.reset()
            popUp("x", sourceId = "case:gone", more = true)
            gesture()
            assertTrue(snapshot.alertOpened)
            assertEquals("x in full", snapshot.alertContent?.title)
        }
    }

    @Test
    fun aPopUpWithNothingMoreStaysAsItIsWhenPulled() {
        popUp("x")
        IslandInteractor.swipe(IslandSwipe.DOWN)
        IslandInteractor.longPress()
        assertEquals("x", snapshot.alert?.id)
        assertFalse(snapshot.alertOpened)
    }

    @Test
    fun aPopUpPulledDownOpensTheCardOfItsActivityEvenAHiddenOne() {
        start("case:call", IslandSourceKind.CALL)
        start("case:timer", IslandSourceKind.TIMER)
        engine.setHidden("case:timer", true)
        popUp("done", sourceId = "case:timer", more = true)
        popUp("other")
        val shown = snapshot.pulledOpen(locked = false)!!

        IslandInteractor.swipe(IslandSwipe.DOWN)
        assertEquals("exactly what the renderer was shown", shown, snapshot.copy(version = shown.version))
        assertEquals("case:timer", snapshot.expandedSourceId)
        assertNull("every pop up gives way to the card", snapshot.alert)
        assertTrue(engine.alerts.isEmpty())
    }

    @Test
    fun sidewaysOnAnOpenCardSwitchesAndStaysOpen() {
        start("case:a")
        start("case:b")
        IslandInteractor.tap()
        val first = snapshot.expandedSourceId!!
        var published = 0
        val stop = engine.addListener { published++ }

        IslandInteractor.swipe(IslandSwipe.LEFT)
        stop()
        val second = snapshot.expandedSourceId
        assertEquals(IslandPresentation.EXPANDED, snapshot.presentation)
        assertTrue("another activity, still open: $second", second != null && second != first)
        assertEquals(second, snapshot.selectedId)
        assertEquals("in one step, with no closed card in between", 1, published)

        IslandInteractor.swipe(IslandSwipe.RIGHT)
        assertEquals(first, snapshot.expandedSourceId)
    }

    @Test
    fun sidewaysOnTheOnlyOpenCardChangesNothing() {
        start("case:a")
        IslandInteractor.tap()
        IslandInteractor.swipe(IslandSwipe.LEFT)
        assertEquals("case:a", snapshot.expandedSourceId)
        assertTrue(snapshot.hiddenIds.isEmpty())
    }

    @Test
    fun aGestureLandsOnWhatWasUnderTheFingerNotOnWhatWaitedForItToLift() {
        // Music in the pill, finger down, and a pop up arrives: it waits. The swipe up that the
        // lift completes is for the music. The scene reports the lift after the gesture.
        start("case:music", IslandSourceKind.MEDIA)
        IslandInteractor.touch(true)
        popUp("x", more = true)
        assertNull("it waits for the finger", snapshot.alert)
        IslandInteractor.swipe(IslandSwipe.UP)
        IslandInteractor.touch(false)
        assertEquals("the music is what was swiped away", setOf("case:music"), snapshot.hiddenIds)
        assertEquals("and the pop up nobody saw is now showing", "x", snapshot.alert?.id)

        // The same for a tap and a pull down: they open the pill, not the pop up behind it.
        for (gesture in listOf<() -> Unit>({ IslandInteractor.tap() }, { IslandInteractor.swipe(IslandSwipe.DOWN) }, { IslandInteractor.longPress() })) {
            engine.reset()
            start("case:music", IslandSourceKind.MEDIA)
            IslandInteractor.touch(true)
            popUp("x", more = true)
            gesture()
            assertEquals("case:music", snapshot.expandedSourceId)
            assertFalse(snapshot.alertOpened)
            IslandInteractor.touch(false)
        }
    }

    @Test
    fun aMoreUrgentActivityDoesNotTakeTheGestureMeantForThePill() {
        start("case:timer", IslandSourceKind.TIMER)
        IslandInteractor.touch(true)
        start("case:call", IslandSourceKind.CALL)
        assertEquals("the pill keeps what the finger is on", "case:timer", snapshot.selectedId)
        IslandInteractor.swipe(IslandSwipe.UP)
        IslandInteractor.touch(false)
        assertEquals(setOf("case:timer"), snapshot.hiddenIds)
        assertEquals("case:call", snapshot.selectedId)
    }

    @Test
    fun aTouchOutsideClosesAPopUpThatWasPulledOpen() {
        popUp("x", more = true)
        popUp("y")
        IslandInteractor.outsideTouch()
        assertEquals("in its short form it is left to run its time", "x", snapshot.alert?.id)

        IslandInteractor.swipe(IslandSwipe.DOWN)
        assertTrue(snapshot.alertOpened)
        IslandInteractor.outsideTouch()
        assertEquals("the one that was open has gone, the next one shows", "y", snapshot.alert?.id)
        assertFalse(snapshot.alertOpened)
    }

    @Test
    fun aTouchOutsideClosesBothAPulledOpenPopUpAndTheCardUnderIt() {
        start("case:music", IslandSourceKind.MEDIA)
        IslandInteractor.tap()
        popUp("x", more = true)
        IslandInteractor.swipe(IslandSwipe.DOWN)
        assertTrue(snapshot.alertOpened)
        IslandInteractor.outsideTouch()
        assertNull(snapshot.alert)
        assertNull(snapshot.expandedSourceId)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
    }

    @Test
    fun aTouchBesideTheIslandInsideItsWindowClosesLikeOneOutside() {
        start("case:music", IslandSourceKind.MEDIA)
        IslandInteractor.tap()
        // The scene has already reported this very finger as down.
        IslandInteractor.touch(true)
        IslandInteractor.touchBeside()
        assertNull(snapshot.expandedSourceId)
        IslandInteractor.touch(false)

        popUp("x", more = true)
        IslandInteractor.longPress()
        assertTrue(snapshot.alertOpened)
        IslandInteractor.touch(true)
        IslandInteractor.touchBeside()
        IslandInteractor.touch(false)
        assertNull(snapshot.alert)
    }

    @Test
    fun nothingIsReplacedOrClosedUnderAFinger() {
        start("case:music", IslandSourceKind.MEDIA)
        IslandInteractor.tap()
        IslandInteractor.touch(true)
        assertTrue(IslandRuntime.touching)

        popUp("x")
        IslandInteractor.outsideTouch()
        assertNull(snapshot.alert)
        assertEquals("case:music", snapshot.expandedSourceId)

        IslandInteractor.touch(false)
        assertFalse(IslandRuntime.touching)
        assertEquals("the pop up that waited", "x", snapshot.alert?.id)
        IslandInteractor.outsideTouch()
        assertNull(snapshot.expandedSourceId)
    }

    @Test
    fun aGestureMeantForACallPopUpDoesNotLandOnTheMusicWhenTheCallEnds() {
        // The owner's case: a swipe up armed on a call pop up, the call ends under the finger,
        // and the lift must not hide the music that shows in its place.
        for (direction in IslandSwipe.entries) {
            engine.reset()
            start("case:music", IslandSourceKind.MEDIA)
            popUp("call", more = true)
            IslandInteractor.touch(true)
            IslandInteractor.dragTick()
            engine.dismissAlert("call")
            assertEquals("the music is there now", IslandPresentation.COMPACT, snapshot.presentation)

            assertFalse("$direction: the scene is told the swipe was dropped", IslandInteractor.swipe(direction))
            IslandInteractor.touch(false)
            assertTrue("$direction: nothing was hidden", snapshot.hiddenIds.isEmpty())
            assertNull("$direction: nothing was opened", snapshot.expandedSourceId)
            assertEquals("case:music", snapshot.selectedId)
        }
        // The same for the tap and the hold that the lift would have completed.
        for (gesture in listOf<() -> Unit>({ IslandInteractor.tap() }, { IslandInteractor.longPress() })) {
            engine.reset()
            start("case:music", IslandSourceKind.MEDIA)
            popUp("call", more = true)
            IslandInteractor.touch(true)
            engine.dismissAlert("call")
            gesture()
            IslandInteractor.touch(false)
            assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
            assertTrue(snapshot.hiddenIds.isEmpty())
        }
    }

    @Test
    fun aGestureMeantForAPopUpDoesNotLandOnThePopUpThatReplacesIt() {
        popUp("x", more = true)
        popUp("y", more = true)
        IslandInteractor.touch(true)
        engine.dismissAlert("x")
        // Nothing takes the place of the held pop up while the finger is down: the Island is empty.
        IslandInteractor.swipe(IslandSwipe.DOWN)
        IslandInteractor.swipe(IslandSwipe.UP)
        IslandInteractor.touch(false)
        assertEquals("the one that waited is untouched", "y", snapshot.alert?.id)
        assertFalse(snapshot.alertOpened)
    }

    @Test
    fun aGestureMeantForAnActivityThatEndedDoesNotLandOnTheNextOne() {
        // The pill: the timer under the finger is cancelled and the music takes the pill.
        start("case:music", IslandSourceKind.MEDIA)
        start("case:timer", IslandSourceKind.TIMER)
        engine.select("case:timer")
        IslandInteractor.touch(true)
        engine.discard("case:timer")
        assertEquals("case:music", snapshot.selectedId)
        IslandInteractor.swipe(IslandSwipe.UP)
        IslandInteractor.tap()
        IslandInteractor.touch(false)
        assertTrue(snapshot.hiddenIds.isEmpty())
        assertNull(snapshot.expandedSourceId)

        // An open card: the same, and a swipe up does not hide the pill that is left.
        engine.reset()
        start("case:music", IslandSourceKind.MEDIA)
        start("case:timer", IslandSourceKind.TIMER)
        engine.select("case:timer")
        engine.setExpanded("case:timer", true)
        IslandInteractor.touch(true)
        engine.discard("case:timer")
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
        for (direction in IslandSwipe.entries) IslandInteractor.swipe(direction)
        IslandInteractor.tap()
        IslandInteractor.touch(false)
        assertTrue(snapshot.hiddenIds.isEmpty())
        assertNull(snapshot.expandedSourceId)

        // The resting camera: something starts under the finger, and the tap is not for it.
        engine.reset()
        IslandInteractor.touch(true)
        start("case:music", IslandSourceKind.MEDIA)
        IslandInteractor.tap()
        IslandInteractor.swipe(IslandSwipe.DOWN)
        IslandInteractor.touch(false)
        assertNull(snapshot.expandedSourceId)
    }

    @Test
    fun theSameThingUpdatingOrGainingABubbleIsStillTheSameThing() {
        start("case:music", IslandSourceKind.MEDIA)
        IslandInteractor.touch(true)
        // A new track, and a second activity that turns the lone pill into a pill with a bubble.
        engine.upsert(IslandSource("case:music", IslandSourceKind.MEDIA, IslandLifecycle.ACTIVE, 2L, "test", 0L, 0L, content("next")))
        start("case:other")
        assertEquals(IslandPresentation.MULTIPLE, snapshot.presentation)
        IslandInteractor.tap()
        IslandInteractor.touch(false)
        assertEquals("case:music", snapshot.expandedSourceId)
    }

    @Test
    fun whatAFingerLandedOnIsForgottenWhenItLiftsOrIsGivenUpOn() {
        // Lifted: the next gesture, a screen reader's with no finger at all, acts on what shows.
        popUp("call", more = true)
        IslandInteractor.touch(true)
        engine.dismissAlert("call")
        IslandInteractor.touch(false)
        start("case:music", IslandSourceKind.MEDIA)
        IslandInteractor.swipe(IslandSwipe.DOWN)
        assertEquals("case:music", snapshot.expandedSourceId)

        // Given up on: the screen went dark with the finger down and its lift was never seen.
        engine.reset()
        popUp("call", more = true)
        IslandInteractor.touch(true)
        IslandRuntime.noteTouch(false)
        engine.dismissAlert("call")
        start("case:music", IslandSourceKind.MEDIA)
        IslandInteractor.tap()
        assertEquals("case:music", snapshot.expandedSourceId)

        // And the finger that lands after that is a new one, with a target of its own.
        IslandInteractor.touch(true)
        IslandInteractor.swipe(IslandSwipe.UP)
        IslandInteractor.touch(false)
        assertEquals(IslandPresentation.COMPACT, snapshot.presentation)
    }

    @Test
    fun aDroppedGestureSaysSoInTheLogWithoutContent() {
        IslandLog.clear()
        start("case:music", IslandSourceKind.MEDIA)
        popUp("call", more = true)
        IslandInteractor.touch(true)
        engine.dismissAlert("call")
        IslandInteractor.swipe(IslandSwipe.UP)
        IslandInteractor.touch(false)
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("[gesture] swipe UP dropped: the finger landed on ALERT call and COMPACT case:music is there now"))
    }
}
