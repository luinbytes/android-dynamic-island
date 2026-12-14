package dev.luinbytes.dynamicisland.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fullscreen probe, pass by pass. Saying "hidden" takes the Island off the screen, so every
 * case here that is not plainly a status bar going away has to come out as not hidden.
 */
class ProbeRuleTest {
    /** One inset pass: what this window says, the bar height it reports, and what the display says. */
    private class Pass(val visible: Boolean, val barHeight: Int, val display: Boolean? = null)

    /** Runs the passes in order, as the window would, and gives the verdict after each. */
    private fun run(vararg passes: Pass): List<Boolean> {
        var seen = false
        return passes.map { pass ->
            val verdict = ProbeRule.judge(pass.visible, pass.barHeight, seen, pass.display)
            seen = verdict.seenVisible
            verdict.hidden
        }
    }

    @Test
    fun aBarThatWasWatchedGoingAwayIsHiddenAndComesBack() {
        assertEquals(
            listOf(false, true, true, false),
            run(Pass(true, 96), Pass(false, 96, display = false), Pass(false, 96, display = false), Pass(true, 96)),
        )
        // Where the display cannot be asked, before API 31, the window's word is enough.
        assertEquals(listOf(false, true, false), run(Pass(true, 96), Pass(false, 96), Pass(true, 96)))
    }

    @Test
    fun aWindowThatReadsHiddenFromItsFirstPassIsNeverBelieved() {
        // Seen on Android 17 through the accessibility layer: hidden from the start, for good.
        assertEquals(listOf(false, false, false), run(Pass(false, 96), Pass(false, 96), Pass(false, 96)))
        assertEquals(listOf(false, false), run(Pass(false, 96, display = false), Pass(false, 96, display = false)))
    }

    @Test
    fun thePassBeforeTheSystemHasSaidAnythingDoesNotCountAsHavingSeenTheBar() {
        // A new window first reads "visible" with no bar at all, and only then gets real state.
        assertEquals(listOf(false, false, false), run(Pass(true, 0), Pass(false, 96), Pass(false, 96)))
        val first = ProbeRule.judge(visible = true, barHeight = 0, seenVisible = false, displaySaysVisible = null)
        assertFalse(first.seenVisible)
        assertFalse(first.hidden)
    }

    @Test
    fun aWindowThatIsNotToldAboutTheBarNeverHides() {
        assertEquals(listOf(false, false, false), run(Pass(true, 96), Pass(false, 0), Pass(false, 0, display = false)))
    }

    @Test
    fun theDisplaySayingVisibleOverrulesAWindowWhoseViewWentStale() {
        // One good pass, then this window is told "hidden" while the bar is plainly there.
        assertEquals(
            listOf(false, false, false),
            run(Pass(true, 96), Pass(false, 96, display = true), Pass(false, 96, display = true)),
        )
        // The display coming round to hidden is a real fullscreen app after all.
        assertEquals(
            listOf(false, false, true),
            run(Pass(true, 96), Pass(false, 96, display = true), Pass(false, 96, display = false)),
        )
    }

    @Test
    fun everyVerdictSaysWhyInWordsTheLogCanCarry() {
        val reasons = listOf(
            ProbeRule.judge(true, 96, false, null),
            ProbeRule.judge(true, 0, false, null),
            ProbeRule.judge(false, 0, true, null),
            ProbeRule.judge(false, 96, false, null),
            ProbeRule.judge(false, 96, true, true),
            ProbeRule.judge(false, 96, true, false),
            ProbeRule.judge(false, 96, true, null),
        ).map { it.reason }
        assertEquals("each case reads differently", reasons.size, reasons.toSet().size)
        assertTrue(reasons.all { it.isNotBlank() })
        // Having seen the bar is never forgotten, whatever a later pass says.
        assertTrue(ProbeRule.judge(false, 0, true, null).seenVisible)
        assertTrue(ProbeRule.judge(false, 96, true, true).seenVisible)
    }
}
