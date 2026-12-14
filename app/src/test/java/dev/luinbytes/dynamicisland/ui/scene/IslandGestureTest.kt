package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.RectPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandGestureTest {
    // One pixel per dp keeps the numbers readable.
    private val rules = GestureRules.of(1f)

    private fun gesture(
        surface: GestureSurface,
        pullTravel: Float = 0f,
        pushTravel: Float = 50f,
        lone: Boolean = false,
    ) = IslandGesture(rules, GestureContext(surface, pullTravel, pushTravel, lone))

    private fun pill(lone: Boolean = false) = gesture(GestureSurface.PILL, pullTravel = 100f, lone = lone)

    private val swipeDown = GestureEnd.Swipe(IslandSwipe.DOWN)
    private val swipeUp = GestureEnd.Swipe(IslandSwipe.UP)

    // region Tap and hold

    @Test
    fun liftingCloseToWhereTheFingerLandedIsATap() {
        val gesture = pill()
        assertEquals(GestureStep(), gesture.onMove(5f, 5f))
        assertNull("the body has not moved", gesture.drag)
        assertEquals(GestureEnd.Tap, gesture.onLift(5f, 5f, 0f, 0f))
    }

    @Test
    fun stayingDownIsAHoldAndTheLiftAfterItIsNothing() {
        val gesture = pill()
        assertTrue(gesture.canHold)
        assertTrue(gesture.onHold())
        assertFalse("only once", gesture.onHold())
        assertEquals(GestureEnd.None, gesture.onLift(0f, 0f, 0f, 0f))
    }

    @Test
    fun aFingerThatHasTravelledNoLongerHoldsOrTaps() {
        val wandered = pill(lone = true)
        wandered.onMove(-30f, 0f)
        assertFalse(wandered.canHold)
        assertFalse(wandered.onHold())
        assertEquals("coming back does not make it a tap again", GestureEnd.None, wandered.onLift(0f, 0f, 0f, 0f))

        val dragging = pill()
        dragging.onMove(0f, 30f)
        assertFalse(dragging.canHold)
    }

    // endregion

    // region Pull down

    @Test
    fun theBodyFollowsAPullFromTheFirstPixelPastTheSlop() {
        val gesture = pill()
        gesture.onMove(0f, 7f)
        assertNull(gesture.drag)
        gesture.onMove(0f, 8f)
        assertEquals(Drag(DragKind.PULL, 0f, 0f, armed = false), gesture.drag)
        gesture.onMove(0f, 28f)
        assertEquals(0.2f, gesture.drag!!.progress, 1e-4f)
    }

    @Test
    fun aPullCommitsPastFortyPercentOfItsTravelAndTicksOnce() {
        val gesture = pill()
        assertFalse(gesture.onMove(0f, 40f).tick)
        assertFalse(gesture.drag!!.armed)
        assertTrue("the tick is felt at the commit point", gesture.onMove(0f, 48f).tick)
        assertTrue(gesture.drag!!.armed)
        assertFalse("and not again while it stays past it", gesture.onMove(0f, 70f).tick)
        assertEquals(swipeDown, gesture.onLift(0f, 70f, 0f, 0f))
    }

    @Test
    fun aPullLetGoEarlySpringsBack() {
        val gesture = pill()
        gesture.onMove(0f, 30f)
        assertEquals(GestureEnd.None, gesture.onLift(0f, 30f, 0f, 100f))
    }

    @Test
    fun aPullTakenBackUnderTheCommitPointIsCalledOffAndTicksAgainIfRedone() {
        val gesture = pill()
        gesture.onMove(0f, 60f)
        gesture.onMove(0f, 20f)
        assertFalse(gesture.drag!!.armed)
        assertTrue(gesture.onMove(0f, 60f).tick)
        gesture.onMove(0f, 20f)
        assertEquals(GestureEnd.None, gesture.onLift(0f, 20f, 0f, -50f))
    }

    @Test
    fun aDownwardFlingCommitsAShortPull() {
        assertEquals(swipeDown, pill().apply { onMove(0f, 20f) }.onLift(0f, 20f, 0f, 900f))
        assertEquals("too slow", GestureEnd.None, pill().apply { onMove(0f, 20f) }.onLift(0f, 20f, 0f, 300f))
        assertEquals("flung back up", GestureEnd.None, pill().apply { onMove(0f, 20f) }.onLift(0f, 20f, 0f, -900f))
    }

    @Test
    fun pastTheEndOfItsTravelTheBodyOnlyStretches() {
        val gesture = pill()
        gesture.onMove(0f, 108f)
        assertEquals(Drag(DragKind.PULL, 1f, 0f, armed = true), gesture.drag)
        gesture.onMove(0f, 208f)
        val far = gesture.drag!!
        assertEquals(1f, far.progress, 0f)
        assertTrue("it gives a little", far.stretch > 20f)
        gesture.onMove(0f, 5_008f)
        assertTrue("and never more than the band", gesture.drag!!.stretch < rules.band)
        assertTrue(gesture.drag!!.stretch > far.stretch)
    }

    @Test
    fun aPullWithNowhereToGoStretchesAndNeverCommits() {
        for (surface in listOf(GestureSurface.CARD, GestureSurface.POP_UP)) {
            val gesture = gesture(surface)
            assertFalse(gesture.onMove(0f, 300f).tick)
            val drag = gesture.drag!!
            assertEquals(0f, drag.progress, 0f)
            assertTrue(drag.stretch > 0f && drag.stretch < rules.band)
            assertEquals("$surface", GestureEnd.None, gesture.onLift(0f, 300f, 0f, 5_000f))
        }
    }

    @Test
    fun aPopUpWithMoreToShowPullsOpenLikeAPill() {
        val gesture = gesture(GestureSurface.POP_UP, pullTravel = 80f)
        assertTrue(gesture.onMove(2f, 50f).tick)
        assertEquals(swipeDown, gesture.onLift(2f, 50f, 0f, 0f))
    }

    @Test
    fun theHiddenIslandComesBackOnAShortPullOrATap() {
        val pull = gesture(GestureSurface.RESTORE)
        assertFalse(pull.onMove(0f, 20f).tick)
        assertTrue(pull.onMove(0f, 28f).tick)
        assertEquals(swipeDown, pull.onLift(0f, 28f, 0f, 0f))

        assertEquals(GestureEnd.Tap, gesture(GestureSurface.RESTORE).onLift(1f, 1f, 0f, 0f))

        // Nothing else means anything there.
        val up = gesture(GestureSurface.RESTORE)
        up.onMove(0f, -60f)
        assertEquals(GestureEnd.None, up.onLift(0f, -60f, 0f, -5_000f))
        val sideways = gesture(GestureSurface.RESTORE)
        assertNull(sideways.onMove(-200f, 0f).swipe)
        assertEquals(GestureEnd.None, sideways.onLift(-200f, 0f, -5_000f, 0f))
    }

    // endregion

    // region Swipe up

    @Test
    fun aSwipeUpShrinksTheBodyAndCommitsPastFortyPercent() {
        val gesture = gesture(GestureSurface.CARD, pushTravel = 200f)
        gesture.onMove(0f, -58f)
        assertEquals(Drag(DragKind.PUSH, 0.25f, 0f, armed = false), gesture.drag)
        assertTrue(gesture.onMove(0f, -100f).tick)
        assertEquals(swipeUp, gesture.onLift(0f, -100f, 0f, 0f))
    }

    @Test
    fun aSwipeUpLetGoEarlySpringsBackUnlessItWasFlung() {
        val slow = gesture(GestureSurface.CARD, pushTravel = 200f)
        slow.onMove(0f, -40f)
        assertEquals(GestureEnd.None, slow.onLift(0f, -40f, 0f, -100f))

        val flung = gesture(GestureSurface.POP_UP, pushTravel = 200f)
        flung.onMove(0f, -40f)
        assertEquals(swipeUp, flung.onLift(0f, -40f, 0f, -900f))
    }

    @Test
    fun aSwipeUpNeverGoesFurtherThanClosed() {
        val gesture = gesture(GestureSurface.PILL, pushTravel = 50f)
        gesture.onMove(0f, -400f)
        assertEquals(Drag(DragKind.PUSH, 1f, 0f, armed = true), gesture.drag)
    }

    @Test
    fun aDragKeepsItsDirectionHoweverTheFingerWanders() {
        val gesture = pill()
        gesture.onMove(0f, 30f)
        // Back up past the start, and far sideways: still the same pull, now at nothing.
        assertNull(gesture.onMove(-80f, -40f).swipe)
        assertEquals(Drag(DragKind.PULL, 0f, 0f, armed = false), gesture.drag)
        assertEquals(GestureEnd.None, gesture.onLift(-80f, -40f, -2_000f, -2_000f))
    }

    // endregion

    // region Sideways

    @Test
    fun aShortSidewaysSwipeSwitchesWhenThereIsSomethingToSwitchTo() {
        assertEquals(IslandSwipe.LEFT, pill().onMove(-24f, 2f).swipe)
        assertEquals(IslandSwipe.RIGHT, pill().onMove(30f, 2f).swipe)
        assertEquals(IslandSwipe.LEFT, gesture(GestureSurface.CARD).onMove(-30f, 2f).swipe)
    }

    @Test
    fun aSwitchIsOverAtOnceAndTheRestOfTheTouchIsIgnored() {
        val gesture = pill()
        assertEquals(IslandSwipe.LEFT, gesture.onMove(-30f, 0f).swipe)
        assertEquals(GestureStep(), gesture.onMove(-90f, 0f))
        assertEquals(GestureEnd.None, gesture.onLift(-90f, 0f, -3_000f, 0f))
    }

    @Test
    fun hidingTheOnlyActivityNeedsALongerTravel() {
        val gesture = pill(lone = true)
        assertNull(gesture.onMove(-40f, 2f).swipe)
        assertEquals(IslandSwipe.LEFT, gesture.onMove(-56f, 2f).swipe)
    }

    @Test
    fun orAFlingInTheSameDirection() {
        fun lift(dx: Float, velocityX: Float) = pill(lone = true).apply { onMove(dx, 2f) }.onLift(dx, 2f, velocityX, 0f)
        assertEquals(GestureEnd.Swipe(IslandSwipe.RIGHT), lift(30f, 1_200f))
        assertEquals("too slow", GestureEnd.None, lift(30f, 300f))
        assertEquals("flung back the other way", GestureEnd.None, lift(30f, -1_200f))
        assertEquals("not far enough to be sideways: a sloppy tap", GestureEnd.Tap, lift(10f, 1_200f))
    }

    @Test
    fun aPullDownStillWinsWhileASidewaysSwipeIsUndecided() {
        val gesture = pill(lone = true)
        assertEquals(GestureStep(), gesture.onMove(-30f, 10f))
        assertNull(gesture.drag)
        gesture.onMove(-30f, 35f)
        assertEquals(DragKind.PULL, gesture.drag!!.kind)
        assertNull("and it can no longer hide anything", gesture.onMove(-90f, 35f).swipe)
    }

    @Test
    fun liftingAfterAnUndecidedSidewaysMoveIsNotATap() {
        val gesture = pill(lone = true)
        gesture.onMove(-30f, 0f)
        assertEquals(GestureEnd.None, gesture.onLift(-30f, 0f, 0f, 0f))
    }

    @Test
    fun aPopUpFollowsASidewaysDragAndGoesPastFiftySixOrOnAFling() {
        val gesture = gesture(GestureSurface.POP_UP)
        assertNull("it is dragged, not switched", gesture.onMove(-36f, 0f).swipe)
        assertEquals(Drag(DragKind.SLIDE, 0.5f, -28f, armed = false), gesture.drag)
        assertTrue(gesture.onMove(-56f, 0f).tick)
        assertEquals(GestureEnd.Swipe(IslandSwipe.LEFT), gesture.onLift(-56f, 0f, 0f, 0f))

        val early = gesture(GestureSurface.POP_UP).apply { onMove(30f, 0f) }
        assertEquals(GestureEnd.None, early.onLift(30f, 0f, 200f, 0f))
        val flung = gesture(GestureSurface.POP_UP).apply { onMove(30f, 0f) }
        assertEquals(GestureEnd.Swipe(IslandSwipe.RIGHT), flung.onLift(30f, 0f, 900f, 0f))
    }

    @Test
    fun aPopUpNeverSlidesFurtherThanItsReach() {
        val gesture = gesture(GestureSurface.POP_UP)
        gesture.onMove(4_000f, 0f)
        val drag = gesture.drag!!
        assertEquals(1f, drag.progress, 0f)
        assertTrue(drag.stretch > rules.deliberateX && drag.stretch < rules.maxSlide)
    }

    // endregion

    // region Shape and guard

    @Test
    fun theRubberBandIsGentleAndBounded() {
        assertEquals(0f, rules.rubberBand(0f), 0f)
        assertEquals(0f, rules.rubberBand(-10f), 0f)
        var last = 0f
        for (over in listOf(1f, 10f, 100f, 1_000f, 100_000f)) {
            val moved = rules.rubberBand(over)
            assertTrue("less than the finger", moved < over)
            assertTrue("further for more", moved > last)
            assertTrue("never past the band", moved < rules.band)
            last = moved
        }
    }

    @Test
    fun theRulesScaleWithDensity() {
        val dense = GestureRules.of(3f)
        assertEquals(24f, dense.slop, 0f)
        assertEquals(168f, dense.deliberateX, 0f)
        assertEquals(0.4f, dense.commitFraction, 0f)
    }

    @Test
    fun aPulledBodyIsAtFullWidthByTheCommitPointAndItsHeightFollowsTheFinger() {
        val pill = BodyShape(RectPx(100f, 0f, 200f, 40f), 20f, 20f)
        val card = BodyShape(RectPx(20f, 0f, 380f, 240f), 20f, 40f)
        val home = BodyShape(RectPx(130f, 0f, 170f, 40f), 20f, 20f)
        fun pulled(progress: Float, stretch: Float = 0f, to: BodyShape? = card) =
            pill.dragged(Drag(DragKind.PULL, progress, stretch, progress >= 0.4f), to, home, leaving = true, commit = 0.4f)

        assertEquals("half way to the commit point: half the width, a fifth of the height", BodyShape(RectPx(60f, 0f, 290f, 80f), 20f, 24f), pulled(0.2f))
        assertEquals(RectPx(20f, 0f, 380f, 120f), pulled(0.4f).rect)
        assertEquals("the sides have arrived; only the bottom still moves", RectPx(20f, 0f, 380f, 190f), pulled(0.75f).rect)
        assertEquals("the band is added under the open card", card.rect.copy(bottom = 252f), pulled(1f, stretch = 12f).rect)
        assertEquals("with nothing to open it only stretches", pill.rect.copy(bottom = 49f), pulled(0f, stretch = 9f, to = null).rect)
    }

    @Test
    fun aPushedBodyKeepsItsWidthUntilTheCommitPointThenNarrows() {
        val pill = BodyShape(RectPx(100f, 0f, 200f, 40f), 20f, 20f)
        val card = BodyShape(RectPx(20f, 0f, 380f, 240f), 20f, 40f)
        fun pushed(progress: Float, leaving: Boolean = false) =
            card.dragged(Drag(DragKind.PUSH, progress, 0f, progress >= 0.4f), null, pill, leaving, commit = 0.4f)

        assertEquals(RectPx(20f, 0f, 380f, 160f), pushed(0.4f).rect)
        val late = pushed(0.7f).rect
        assertEquals(60f, late.left, 0.01f)
        assertEquals(290f, late.right, 0.01f)
        assertEquals(100f, late.bottom, 0.01f)
        assertEquals(pill, pushed(1f))
        assertEquals("a card that closes stays solid", 1f, pushed(0.7f).alpha, 0f)
        assertEquals("one that is taken away fades", 0.5f, pushed(1f, leaving = true).alpha, 0f)
    }

    @Test
    fun aSlidBodyMovesSidewaysAndFades() {
        val pill = BodyShape(RectPx(100f, 0f, 200f, 40f), 20f, 20f)
        val slid = pill.dragged(Drag(DragKind.SLIDE, 0.5f, -28f, false), null, pill, leaving = true, commit = 0.4f)
        assertEquals(pill.rect.offset(-28f, 0f), slid.rect)
        assertEquals(0.75f, slid.alpha, 0f)
    }

    @Test
    fun tapsAreRefusedWhileACardOpensUnderAFingerAndForAQuarterSecondAfter() {
        val guard = TapGuard()
        assertTrue(guard.allows(0L))
        guard.onSettled(10L)
        assertTrue("settling means nothing unless a finger opened something", guard.allows(20L))

        guard.onExpanding(1_000L)
        assertFalse(guard.allows(1_000L))
        assertFalse("still opening", guard.allows(1_300L))
        guard.onSettled(1_400L)
        assertFalse(guard.allows(1_400L))
        assertFalse(guard.allows(1_649L))
        assertTrue(guard.allows(1_650L))
    }

    @Test
    fun anExpansionThatNeverSettlesDoesNotBlockTapsForEver() {
        val guard = TapGuard()
        guard.onExpanding(1_000L)
        assertFalse(guard.allows(2_000L))
        assertTrue(guard.allows(2_200L))
    }

    // endregion
}
