package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How many round buttons the row of a call card shows beside the caller's name. */
class CallButtonsTest {
    private fun count(width: Float, avatar: Boolean = false, wanted: Int = 3, required: Int = 1) =
        IslandCards.callButtonCount(width, avatar, wanted, required)

    @Test
    fun aRoomyCardShowsEveryButton() {
        assertEquals(3, count(368f))
        assertEquals(3, count(368f, avatar = true))
        assertEquals(2, count(368f, wanted = 2))
        assertEquals(1, count(368f, wanted = 1))
        assertEquals(0, count(368f, wanted = 0))
    }

    @Test
    fun theNameKeepsItsRoomAndTheExtrasGiveWay() {
        // 96 for the name, 8 before the buttons, and the last target hangs 4 over the edge.
        assertEquals(3, count(244f))
        assertEquals(2, count(243f))
        assertEquals(2, count(196f))
        assertEquals(1, count(195f))
        // A photo takes 52 more.
        assertEquals(3, count(296f, avatar = true))
        assertEquals(2, count(295f, avatar = true))
    }

    @Test
    fun hangUpIsNeverGivenUp() {
        for (width in listOf(-10f, 0f, 60f, 120f, 147f)) {
            assertEquals("$width", 1, count(width, avatar = true))
            assertEquals("$width", 1, count(width, wanted = 1))
        }
    }

    @Test
    fun declineAndAnswerAreNeverGivenUp() {
        for (width in listOf(0f, 100f, 150f, 200f)) {
            assertEquals("$width", 2, count(width, avatar = true, wanted = 2, required = 2))
        }
        // What must stay is never more than what there is.
        assertEquals(1, count(0f, wanted = 1, required = 2))
        assertEquals(0, count(0f, wanted = 0, required = 2))
    }

    @Test
    fun onEveryPresetTheNameKeepsNinetySixDpAndHangUpStays() {
        val tuning = GeometryTuning()
        for (display in DevicePresets.all) for (avatar in listOf(false, true)) for (wanted in 1..3) {
            val width = IslandGeometry.cardBodyWidthDp(display, tuning, IslandPresentation.EXPANDED)
            val shown = count(width, avatar, wanted)
            val name = "${display.name} avatar=$avatar wanted=$wanted width=$width"
            assertTrue(name, shown in 1..wanted)
            if (shown > 1) {
                val used = (if (avatar) IslandCards.AVATAR_DP + IslandCards.AVATAR_GAP_DP else 0f) +
                    IslandCards.CALL_BUTTONS_GAP_DP + shown * IslandCards.TOUCH_ROW_DP - 4f
                assertTrue("$name leaves ${width - used} for the name", width - used >= IslandCards.CALL_NAME_MIN_DP)
            }
        }
    }

    @Test
    fun aPhoneOfOrdinaryWidthShowsSpeakerMuteAndHangUp() {
        val width = IslandGeometry.cardBodyWidthDp(DevicePresets.pixel9ProXl, GeometryTuning(), IslandPresentation.EXPANDED)
        assertEquals(3, count(width, avatar = true))
    }
}
