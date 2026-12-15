package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android's camera and microphone dot against the Island. The dot is Android's and is drawn
 * above everything; the only thing that gives way is the live detail in the camera row of a
 * card, and only while a camera or the microphone is in use.
 */
class PrivacyDotTest {
    private val eps = GeometryFixtures.EPS

    /** Card and pop up requests: full width, and cut to their content. */
    private val cards: List<LayoutRequest> = buildList {
        addAll(GeometryFixtures.requests.filter { it.mode.isCard() && !it.isWing })
        for (hug in listOf(120f, 200f, 320f)) {
            for (trailing in listOf(0f, 36f, 96f)) {
                add(LayoutRequest(IslandPresentation.ALERT, leadingDp = 60f, trailingDp = trailing, bodyHeightDp = 38f, hugWidthDp = hug))
            }
        }
    }

    private fun IslandPresentation.isCard() = this == IslandPresentation.EXPANDED || this == IslandPresentation.ALERT

    private val displays: List<DisplaySpec> =
        GeometryFixtures.portraitPresets + GeometryFixtures.landscapePresets + GeometryFixtures.randomDisplays(150)

    @Test
    fun thereIsNoDotWhileNothingIsInUseOrThePhoneDoesNotSayWhereItGoes() {
        val display = DevicePresets.pixel9ProXl
        assertNull(IslandGeometry.privacyDot(display))
        assertNull(IslandGeometry.privacyDot(display.copy(sensorsInUse = true)))
        assertNull(IslandGeometry.privacyDot(indicator(display, inUse = false)))
        assertNull(IslandGeometry.privacyDot(display.copy(privacyIndicator = RectPx.Zero, sensorsInUse = true)))
        assertNotNull(IslandGeometry.privacyDot(indicator(display)))
    }

    @Test
    fun theDotIsTheSquareAtTheOuterEndOfTheRoomAndroidReserves() {
        val display = DevicePresets.pixel9ProXl
        val d = display.density
        for (atEnd in listOf(true, false)) {
            val shown = indicator(display, atEnd)
            val room = shown.privacyIndicator!!
            val dot = IslandGeometry.privacyDot(shown)!!
            // The status bar here is 66 dp tall; the dot is taken to be no more than 24 dp.
            assertEquals(24f * d, dot.width, eps)
            assertEquals(dot.width, dot.height, eps)
            assertEquals(room.centerY, dot.centerY, eps)
            if (atEnd) assertEquals(room.right, dot.right, eps) else assertEquals(room.left, dot.left, eps)
        }
        // Room shorter than that: the square is as tall as the room.
        val low = display.copy(privacyIndicator = RectPx(1000f, 10f, 1300f, 40f), sensorsInUse = true)
        assertEquals(RectPx(1270f, 10f, 1300f, 40f), IslandGeometry.privacyDot(low))
    }

    @Test
    fun withNothingInUseEveryLayoutIsExactlyWhatItWasWithoutAnIndicator() {
        for (display in displays) {
            for (tuning in GeometryFixtures.allTunings) {
                for (request in GeometryFixtures.requests + cards) {
                    val plain = IslandGeometry.layout(display, tuning, request)
                    for (atEnd in listOf(true, false)) {
                        assertEquals(plain, IslandGeometry.layout(indicator(display, atEnd, inUse = false), tuning, request))
                    }
                    // In use, but the phone never said where its indicator goes.
                    assertEquals(plain, IslandGeometry.layout(display.copy(sensorsInUse = true), tuning, request))
                }
            }
        }
    }

    @Test
    fun pillsWingsAndBubblesNeverMoveForTheDot() {
        val others = GeometryFixtures.requests.filter { !it.mode.isCard() || it.isWing }
        assertTrue(others.size > 40)
        for (display in displays) {
            for (tuning in GeometryFixtures.allTunings) {
                for (request in others) {
                    val plain = IslandGeometry.layout(display, tuning, request)
                    for (atEnd in listOf(true, false)) {
                        assertEquals(plain, IslandGeometry.layout(indicator(display, atEnd), tuning, request))
                    }
                }
            }
        }
    }

    @Test
    fun inACardOnlyTheValueInTheCameraRowGivesWayAndItNeverRunsUnderTheDot() {
        var moved = 0
        for (display in displays) {
            for (tuning in GeometryFixtures.allTunings) {
                for (request in cards) {
                    val plain = IslandGeometry.layout(display, tuning, request)
                    for (atEnd in listOf(true, false)) {
                        val shown = indicator(display, atEnd)
                        val dot = IslandGeometry.privacyDot(shown)!!
                        val layout = IslandGeometry.layout(shown, tuning, request)
                        val where = "${display.name} $tuning $request atEnd=$atEnd"
                        // A pop up cut to its content may give the cut up to keep the value's
                        // room, so the card is compared only where it stayed the size it was.
                        if (request.hugWidthDp <= 0f) {
                            assertEquals(where, plain.copy(trailing = layout.trailing), layout)
                        }
                        assertEquals(where, plain.sensor, layout.sensor)
                        assertEquals(where, plain.visible, layout.visible)
                        assertEquals(where, plain.pill.top, layout.pill.top, eps)
                        assertEquals(where, plain.pill.bottom, layout.pill.bottom, eps)
                        layout.sensor?.let { sensor ->
                            if (plain.pill.left <= sensor.left && plain.pill.right >= sensor.right) {
                                assertTrue(where, layout.pill.left <= sensor.left + eps && layout.pill.right >= sensor.right - eps)
                            }
                        }
                        val value = layout.trailing
                        if (value.isEmpty) continue
                        val least = IslandSizing.MIN_REGION_DP * display.density
                        val keepOut = RectPx(dot.left - 4f * display.density, dot.top, dot.right + 4f * display.density, dot.bottom)
                        if (value.intersects(dot)) {
                            // The one exception: so little would be left that nothing could be shown in it.
                            val left = if (atEnd) keepOut.left - value.left else value.right - keepOut.right
                            assertTrue("$where value=$value dot=$dot", left < least)
                        } else if (request.hugWidthDp <= 0f && value != plain.trailing) {
                            moved++
                            assertTrue(where, value.width >= least - eps)
                            assertTrue(where, value.width < plain.trailing.width)
                            // It ends 4 dp before the dot and starts where it always did.
                            if (atEnd) {
                                assertEquals(where, plain.trailing.left, value.left, eps)
                                assertEquals(where, keepOut.left, value.right, eps)
                            } else {
                                assertEquals(where, plain.trailing.right, value.right, eps)
                                assertEquals(where, keepOut.right, value.left, eps)
                            }
                            assertEquals(where, plain.trailing.top, value.top, eps)
                            assertEquals(where, plain.trailing.bottom, value.bottom, eps)
                        }
                    }
                }
            }
        }
        assertTrue("the dot moved a value somewhere: $moved", moved > 100)
    }

    @Test
    fun onAPixelTheValueOfACardEndsBeforeTheDotAndTheContentIsPlannedForTheRoomThatIsLeft() {
        val display = DevicePresets.pixel9ProXl
        val tuning = GeometryTuning()
        val mode = IslandPresentation.EXPANDED
        val request = LayoutRequest(mode, bodyHeightDp = 84f)
        val plain = IslandGeometry.layout(display, tuning, request)
        val shown = indicator(display)
        val dot = IslandGeometry.privacyDot(shown)!!
        val layout = IslandGeometry.layout(shown, tuning, request)

        assertTrue("the dot rests in the card's own top row", plain.trailing.intersects(dot))
        assertFalse(layout.trailing.intersects(dot))
        assertEquals(dot.left - 4f * display.density, layout.trailing.right, eps)
        assertEquals(plain.copy(trailing = layout.trailing), layout)

        val before = IslandGeometry.cardHeaderValueWidthDp(display, tuning, mode)
        val after = IslandGeometry.cardHeaderValueWidthDp(shown, tuning, mode)
        assertEquals(layout.trailing.width / display.density, after, 0.01f)
        assertEquals((plain.trailing.right - layout.trailing.right) / display.density, before - after, 0.01f)
        // The name's half and the rows under the header keep their room.
        assertEquals(IslandGeometry.cardHeaderWidthDp(display, tuning, mode), IslandGeometry.cardHeaderWidthDp(shown, tuning, mode), 0.01f)
        assertEquals(IslandGeometry.cardBodyWidthDp(display, tuning, mode), IslandGeometry.cardBodyWidthDp(shown, tuning, mode), 0.01f)

        // A dot at the other end is nowhere near the value, so nothing moves at all.
        assertEquals(plain, IslandGeometry.layout(indicator(display, atEnd = false), tuning, request))
    }

    @Test
    fun aDotAboveOrBelowTheCameraRowMovesNothing() {
        val display = DevicePresets.pixel9ProXl
        val request = LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 84f)
        val plain = IslandGeometry.layout(display, GeometryTuning(), request)
        val w = display.widthPx.toFloat()
        val under = display.copy(privacyIndicator = RectPx(w - 300f, plain.trailing.bottom + 1f, w - 30f, plain.trailing.bottom + 61f), sensorsInUse = true)
        assertEquals(plain, IslandGeometry.layout(under, GeometryTuning(), request))
        val beside = display.copy(privacyIndicator = RectPx(w - 20f, 0f, w, 199f), sensorsInUse = true)
        assertEquals("outside the card altogether", plain, IslandGeometry.layout(beside, GeometryTuning(), request))
    }

    companion object {
        /**
         * [display] with the room for the indicator as a Pixel reports it: a strip as tall as
         * the status bar at the top corner, at the end of the row or at its start.
         */
        fun indicator(display: DisplaySpec, atEnd: Boolean = true, inUse: Boolean = true, insetDp: Float = 24f): DisplaySpec {
            val d = display.density
            val height = if (display.statusBarHeightPx > 0) display.statusBarHeightPx.toFloat() else 24f * d
            val width = 64f * d
            val inset = insetDp * d
            val room = if (atEnd) {
                RectPx(display.widthPx - inset - width, 0f, display.widthPx - inset, height)
            } else {
                RectPx(inset, 0f, inset + width, height)
            }
            return display.copy(privacyIndicator = room, sensorsInUse = inUse)
        }
    }
}
