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
}
