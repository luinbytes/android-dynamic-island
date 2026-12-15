package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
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
        // As in the scene: a hold opens what a pull opens.
        holds: Boolean = pullTravel > 0f,
    ) = IslandGesture(rules, GestureContext(surface, pullTravel, pushTravel, lone, holds))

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

    @Test
    fun aHoldIsOnlyAGestureWhereItOpensSomething() {
        val nowhere = listOf(
            gesture(GestureSurface.CARD),
            gesture(GestureSurface.RESTORE),
            gesture(GestureSurface.POP_UP),
            gesture(GestureSurface.PILL, pullTravel = 0f),
            // A card never holds, whatever it is told.
            gesture(GestureSurface.CARD, holds = true),
        )
        for (gesture in nowhere) {
            assertFalse(gesture.canHold)
            assertFalse(gesture.onHold())
        }
        assertTrue(gesture(GestureSurface.POP_UP, pullTravel = 80f).canHold)
    }

    @Test
    fun aFingerThatRestsWhereAHoldDoesNothingCanStillDragOrTap() {
        val card = gesture(GestureSurface.CARD, pushTravel = 200f)
        assertFalse("the timeout changes nothing", card.onHold())
        card.onMove(0f, -100f)
        assertEquals(DragKind.PUSH, card.drag!!.kind)
        assertEquals(swipeUp, card.onLift(0f, -100f, 0f, 0f))

        val restore = gesture(GestureSurface.RESTORE)
        assertFalse(restore.onHold())
        restore.onMove(0f, 40f)
        assertEquals(swipeDown, restore.onLift(0f, 40f, 0f, 0f))

        val rested = gesture(GestureSurface.CARD)
        assertFalse(rested.onHold())
        assertEquals(GestureEnd.Tap, rested.onLift(1f, 1f, 0f, 0f))
    }

    @Test
    fun aTouchTakenAwayCompletesNothingHoweverFarItHadGot() {
        val pulled = pill()
        assertTrue(pulled.onMove(0f, 90f).tick)
        pulled.onCancel()
        assertNull(pulled.drag)
        assertEquals(GestureEnd.None, pulled.onLift(0f, 90f, 0f, 2_000f))

        val pushed = gesture(GestureSurface.PILL, pushTravel = 50f)
        pushed.onMove(0f, -60f)
        assertTrue(pushed.drag!!.armed)
        pushed.onCancel()
        assertEquals(GestureEnd.None, pushed.onLift(0f, -60f, 0f, -2_000f))

        val slid = gesture(GestureSurface.POP_UP)
        slid.onMove(-80f, 0f)
        slid.onCancel()
        assertEquals(GestureEnd.None, slid.onLift(-80f, 0f, -2_000f, 0f))

        val resting = pill()
        resting.onCancel()
        assertFalse(resting.canHold)
        assertEquals("not a tap either", GestureEnd.None, resting.onLift(0f, 0f, 0f, 0f))
        assertEquals(GestureStep(), resting.onMove(0f, 90f))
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
    fun aTallCardAsksNoLongerAPullThanAShortOne() {
        val gesture = gesture(GestureSurface.PILL, pullTravel = 300f)
        assertFalse(gesture.onMove(0f, 40f).tick)
        assertTrue("forty past the slop opens it, however far the card has to grow", gesture.onMove(0f, 48f).tick)
        assertEquals(swipeDown, gesture.onLift(0f, 48f, 0f, 0f))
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
    fun aFingerRestingAtTheCommitPointTicksOnce() {
        // Travel 100, slop 8: armed from 48 down, and called off only under 40.
        val gesture = pill()
        assertTrue(gesture.onMove(0f, 48f).tick)
        for (dy in listOf(46f, 49f, 44f, 48f, 41f, 50f, 40f, 48f)) {
            assertFalse("no second tick at $dy", gesture.onMove(0f, dy).tick)
            assertTrue("still armed at $dy", gesture.drag!!.armed)
        }
        assertEquals("letting go there still opens it", swipeDown, gesture.onLift(0f, 44f, 0f, 0f))

        val retreat = pill()
        retreat.onMove(0f, 48f)
        assertFalse(retreat.onMove(0f, 39f).tick)
        assertFalse("a real retreat calls it off", retreat.drag!!.armed)
        assertFalse("and coming part of the way back does not arm it", retreat.onMove(0f, 45f).tick)
        assertFalse(retreat.drag!!.armed)
        assertTrue("only the commit point does, with a new tick", retreat.onMove(0f, 48f).tick)
    }

    @Test
    fun everyKindOfDragHoldsItsCommitThroughASmallRetreat() {
        // Push travel 200: armed at 88 up, called off under 80.
        val push = gesture(GestureSurface.CARD, pushTravel = 200f)
        assertTrue(push.onMove(0f, -88f).tick)
        assertFalse(push.onMove(0f, -82f).tick)
        assertTrue(push.drag!!.armed)
        assertFalse(push.onMove(0f, -90f).tick)
        push.onMove(0f, -79f)
        assertFalse(push.drag!!.armed)

        // A slide arms at 56 and is called off under 48.
        val slide = gesture(GestureSurface.POP_UP)
        assertTrue(slide.onMove(56f, 0f).tick)
        assertFalse(slide.onMove(50f, 0f).tick)
        assertTrue(slide.drag!!.armed)
        slide.onMove(47f, 0f)
        assertFalse(slide.drag!!.armed)

        // The hidden Island arms 20 past the slop and is called off under 12 past it.
        val restore = gesture(GestureSurface.RESTORE)
        assertTrue(restore.onMove(0f, 28f).tick)
        assertFalse(restore.onMove(0f, 21f).tick)
        assertTrue(restore.drag!!.armed)
        restore.onMove(0f, 19f)
        assertFalse(restore.drag!!.armed)
    }

    @Test
    fun theRetreatThatCallsADragOffIsNeverMoreThanHalfWayBack() {
        // Travel 20: armed at 8 past the slop. Eight back would be the start; four is the most.
        val short = gesture(GestureSurface.PILL, pullTravel = 20f)
        assertTrue(short.onMove(0f, 16f).tick)
        short.onMove(0f, 13f)
        assertTrue(short.drag!!.armed)
        short.onMove(0f, 11f)
        assertFalse(short.drag!!.armed)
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
    fun anUpwardTwitchNeverTakesAnythingAway() {
        // A sloppy tap that drifts up as the finger leaves reads as fast, but it has gone nowhere.
        for (surface in listOf(GestureSurface.PILL, GestureSurface.POP_UP, GestureSurface.CARD)) {
            for (dy in listOf(-9f, -15f, -19f)) {
                val twitch = gesture(surface, pushTravel = 50f)
                twitch.onMove(0f, dy)
                assertEquals("$surface $dy", GestureEnd.None, twitch.onLift(0f, dy, 0f, -3_000f))
            }
        }
        val meant = gesture(GestureSurface.PILL, pushTravel = 50f)
        meant.onMove(0f, -24f)
        assertEquals("a real flick still does", swipeUp, meant.onLift(0f, -24f, 0f, -900f))
        val slow = gesture(GestureSurface.PILL, pushTravel = 50f)
        slow.onMove(0f, -24f)
        assertEquals("too slow, and short of the commit point", GestureEnd.None, slow.onLift(0f, -24f, 0f, -300f))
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
    }

    @Test
    fun switchingFromAnOpenCardTakesADeliberateSwipe() {
        // A finger that wanders beside the seek bar or between buttons must not change the card.
        val card = gesture(GestureSurface.CARD)
        assertNull(card.onMove(-30f, 2f).swipe)
        assertNull("nothing follows the finger meanwhile", card.drag)
        assertEquals(IslandSwipe.LEFT, card.onMove(-56f, 2f).swipe)
        assertEquals(IslandSwipe.RIGHT, gesture(GestureSurface.CARD).onMove(60f, 2f).swipe)

        val wandered = gesture(GestureSurface.CARD)
        wandered.onMove(-30f, 2f)
        assertEquals("neither a switch nor a tap", GestureEnd.None, wandered.onLift(-30f, 2f, -2_000f, 0f))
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
    fun aSidewaysTwitchNeverDismissesAPopUp() {
        // The pop up starts to follow the finger at 8, and a finger leaving the glass reads as
        // fast. Short of 24 it has gone nowhere, whichever way and however fast.
        for (dx in listOf(9f, 15f, 23f, -9f, -15f, -23f)) {
            val twitch = gesture(GestureSurface.POP_UP).apply { onMove(dx, 0f) }
            assertEquals("the body does follow it", DragKind.SLIDE, twitch.drag?.kind)
            val speed = if (dx > 0f) 3_000f else -3_000f
            assertEquals("$dx", GestureEnd.None, twitch.onLift(dx, 0f, speed, 0f))
        }
        val meant = gesture(GestureSurface.POP_UP).apply { onMove(-24f, 0f) }
        assertEquals("a real flick still does", GestureEnd.Swipe(IslandSwipe.LEFT), meant.onLift(-24f, 0f, -900f, 0f))
        val slow = gesture(GestureSurface.POP_UP).apply { onMove(-24f, 0f) }
        assertEquals("too slow, and short of the commit point", GestureEnd.None, slow.onLift(-24f, 0f, -300f, 0f))
        val back = gesture(GestureSurface.POP_UP).apply { onMove(-30f, 0f) }
        assertEquals("flung back the way it came", GestureEnd.None, back.onLift(-30f, 0f, 900f, 0f))
        val far = gesture(GestureSurface.POP_UP).apply { onMove(60f, 0f) }
        assertEquals("far enough needs no speed", GestureEnd.Swipe(IslandSwipe.RIGHT), far.onLift(60f, 0f, 0f, 0f))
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
        assertEquals(24f, dense.hysteresis, 0f)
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
    fun aTouchOnNothingIsOutsideAndOneOnABubbleOrTheWayThereIsNot() {
        val pill = RectPx(100f, 0f, 200f, 40f)
        val card = RectPx(20f, 0f, 380f, 240f)
        val bubble = RectPx(210f, 0f, 250f, 40f)
        fun place(x: Float, y: Float, body: RectPx = pill, target: RectPx = pill, slop: Float = 8f) =
            touchPlace(x, y, body, target, listOf(bubble), slop, slop)

        assertEquals(TouchPlace.BODY, place(150f, 20f))
        assertEquals("within the slop", TouchPlace.BODY, place(94f, 44f))
        assertEquals(TouchPlace.OUTSIDE, place(80f, 20f))
        assertEquals(TouchPlace.OTHER, place(230f, 20f))
        assertEquals("the gap past the bubble", TouchPlace.OUTSIDE, place(256f, 20f))

        // An open card has no slop: its margin is outside.
        assertEquals(TouchPlace.BODY, place(21f, 239f, body = card, target = card, slop = 0f))
        assertEquals(TouchPlace.OUTSIDE, place(16f, 100f, body = card, target = card, slop = 0f))
        assertEquals(TouchPlace.OUTSIDE, place(200f, 244f, body = card, target = card, slop = 0f))

        // A card that is still opening: where it will be is not outside, and not yet the body.
        assertEquals(TouchPlace.OTHER, place(40f, 200f, body = pill, target = card, slop = 0f))
        // One that is still closing answers as the body for as long as it is drawn there.
        assertEquals(TouchPlace.BODY, place(40f, 200f, body = card, target = pill, slop = 0f))
    }

    @Test
    fun aCardCountsAsJustOpenedHoweverItWasOpened() {
        val layout = IslandLayouts.home(DevicePresets.centerHole, IslandSettings())
        val content = IslandContent(IslandTemplate.STATUS, IslandIcon.Glyph(IslandGlyph.TIMER), IslandPalette.TIMER, "Timer")
        fun stage(family: StageFamily, id: String = "a") = Stage(family, id, id, content, redacted = false, layout = layout)
        val pill = stage(StageFamily.COMPACT)
        val card = stage(StageFamily.EXPANDED)
        val popUp = stage(StageFamily.ALERT, "x")

        assertTrue("a tap, a pull, a hold or a screen reader", opensIntoCard(pill, false, card, false))
        assertTrue("from the pop up of its activity", opensIntoCard(popUp, false, card, false))
        assertTrue("a pop up pulled open to its buttons", opensIntoCard(popUp, false, popUp, true))
        assertTrue(opensIntoCard(pill, false, popUp, true))

        assertFalse("already open", opensIntoCard(card, false, card, false))
        assertFalse("switching between open cards", opensIntoCard(card, false, stage(StageFamily.EXPANDED, "b"), false))
        assertFalse("already pulled open", opensIntoCard(popUp, true, popUp, true))
        assertFalse("a pop up that merely arrives", opensIntoCard(pill, false, popUp, false))
        assertFalse("closing", opensIntoCard(card, false, pill, false))
        assertFalse("nothing was showing before", opensIntoCard(null, false, card, false))
        assertFalse(opensIntoCard(card, false, null, false))
    }

    @Test
    fun anExpansionThatNeverSettlesDoesNotBlockTapsForEver() {
        val guard = TapGuard()
        guard.onExpanding(1_000L)
        assertFalse(guard.allows(2_000L))
        assertTrue(guard.allows(2_200L))
    }

    // endregion

    // region The slim capsule

    private fun slim(holds: Boolean = false) = gesture(GestureSurface.SLIM, pullTravel = 100f, pushTravel = 50f, holds = holds)

    @Test
    fun theSlimCapsuleTakesATap() {
        assertEquals(GestureEnd.Tap, slim().onLift(0f, 0f, 0f, 0f))
        assertEquals(GestureEnd.Tap, slim().apply { onMove(3f, 2f) }.onLift(3f, 2f, 0f, 0f))
    }

    @Test
    fun theSlimCapsuleNeverFollowsADragOrCompletesASwipe() {
        // Every direction, far past every threshold, slow and flung: the Back gesture's strip is not ours.
        for ((dx, dy) in listOf(200f to 0f, -200f to 0f, 0f to 200f, 0f to -200f, 150f to 150f, 30f to 0f, 0f to 30f)) {
            for (speed in listOf(0f, 5_000f, -5_000f)) {
                val gesture = slim()
                var x = 0f
                var y = 0f
                repeat(10) {
                    x += dx / 10f
                    y += dy / 10f
                    val step = gesture.onMove(x, y)
                    assertNull(step.swipe)
                    assertFalse(step.tick)
                    assertNull(gesture.drag)
                }
                assertEquals("$dx,$dy at $speed", GestureEnd.None, gesture.onLift(dx, dy, speed, speed))
            }
        }
    }

    @Test
    fun aFingerThatWanderedOffTheSlimCapsuleAndCameBackIsNoTap() {
        val gesture = slim()
        gesture.onMove(60f, 0f)
        gesture.onMove(0f, 0f)
        assertEquals(GestureEnd.None, gesture.onLift(0f, 0f, 0f, 0f))
    }

    @Test
    fun aHoldOnTheSlimCapsuleIsNothingEvenWhereSomethingCouldOpen() {
        for (holds in listOf(false, true)) {
            val gesture = slim(holds)
            assertFalse(gesture.canHold)
            assertFalse(gesture.onHold())
            // Still a tap when the finger lifts, however long it rested.
            assertEquals(GestureEnd.Tap, gesture.onLift(0f, 0f, 0f, 0f))
        }
    }

    @Test
    fun aTouchTakenFromTheSlimCapsuleIsNothing() {
        val gesture = slim()
        gesture.onCancel()
        assertEquals(GestureEnd.None, gesture.onLift(0f, 0f, 0f, 0f))
    }

    // endregion
}
