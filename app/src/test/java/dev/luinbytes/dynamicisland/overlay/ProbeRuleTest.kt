package dev.luinbytes.dynamicisland.overlay

import dev.luinbytes.dynamicisland.core.FullscreenMode
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandSourceKind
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
    private class Pass(val visible: Boolean, val barHeight: Int, val display: Boolean? = null, val displayHeight: Int = 0)

    /** Runs the passes in order, as the window would, and gives the verdict after each. */
    private fun run(vararg passes: Pass): List<Boolean> {
        var seen = false
        return passes.map { pass ->
            val verdict = ProbeRule.judge(pass.visible, pass.barHeight, seen, pass.display, pass.displayHeight)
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
    fun aWindowThatReadsHiddenFromItsFirstPassIsNotBelievedOnItsOwn() {
        // Seen on Android 17 through the accessibility layer: hidden from the start, for good.
        assertEquals(listOf(false, false, false), run(Pass(false, 96), Pass(false, 96), Pass(false, 96)))
        // With the display saying the bar is there, it is never believed either.
        assertEquals(listOf(false, false), run(Pass(false, 96, display = true), Pass(false, 96, display = true)))
    }

    @Test
    fun aProbeAddedWhileTheBarIsAlreadyHiddenReportsHiddenWhenTheDisplayAgrees() {
        // The rule changed here. This used to pin "not hidden" for a window that had never seen
        // the bar, even with the display agreeing, which left the Island over a video that was
        // already playing when the probe was added. The display's own "not visible" now stands
        // in for having seen the bar.
        assertEquals(listOf(true, true), run(Pass(false, 96, display = false), Pass(false, 96, display = false)))
        // After the pass a new window gets before the system has told it anything, too.
        assertEquals(listOf(false, true), run(Pass(true, 0), Pass(false, 96, display = false, displayHeight = 96)))
        // And the bar coming back is seen as usual.
        assertEquals(listOf(true, false, true), run(Pass(false, 96, display = false), Pass(true, 96), Pass(false, 96, display = false)))
    }

    @Test
    fun aBlindWindowFollowsTheDisplay() {
        // Android 17, accessibility layer: this window is not told about the bar, or always
        // reads it as hidden. The display knows the bar and its height.
        assertEquals(
            listOf(false, true, false),
            run(
                Pass(true, 0, display = true, displayHeight = 96),
                Pass(true, 0, display = false, displayHeight = 96),
                Pass(true, 0, display = true, displayHeight = 96),
            ),
        )
        assertEquals(
            listOf(false, true, false),
            run(
                Pass(false, 96, display = true, displayHeight = 96),
                Pass(false, 96, display = false, displayHeight = 96),
                Pass(false, 96, display = true, displayHeight = 96),
            ),
        )
        // A display with no status bar at all is never a fullscreen app.
        assertEquals(listOf(false, false), run(Pass(true, 0, display = false), Pass(false, 0, display = false)))
    }

    @Test
    fun aWindowThatSeesTheBarOverrulesADisplayThatSaysItIsGone() {
        // Hidden is the dangerous answer, so one witness of a visible bar is enough to refuse it.
        assertEquals(listOf(false), run(Pass(true, 96, display = false, displayHeight = 96)))
    }

    /**
     * Every combination of inputs. The rows that come out hidden are listed by hand: all the
     * others must not.
     */
    @Test
    fun theWholeTruthTable() {
        data class Row(val visible: Boolean, val height: Int, val seen: Boolean, val display: Boolean?, val displayHeight: Int)
        val hidden = setOf(
            // No display answer: this window alone, and only once it has watched the bar.
            Row(false, 96, true, null, 0),
            Row(false, 96, true, null, 96),
            // The display says gone and knows the bar: hidden unless this window sees the bar.
            Row(false, 96, false, false, 96),
            Row(false, 96, true, false, 96),
            Row(false, 0, false, false, 96),
            Row(false, 0, true, false, 96),
            Row(true, 0, false, false, 96),
            Row(true, 0, true, false, 96),
            // The display says gone without a height, and this window knows the bar.
            Row(false, 96, false, false, 0),
            Row(false, 96, true, false, 0),
        )
        var rows = 0
        for (visible in listOf(true, false)) for (height in listOf(0, 96)) for (seen in listOf(true, false)) {
            for (display in listOf(null, true, false)) for (displayHeight in listOf(0, 96)) {
                rows++
                val row = Row(visible, height, seen, display, displayHeight)
                val verdict = ProbeRule.judge(visible, height, seen, display, displayHeight)
                assertEquals("$row: ${verdict.reason}", row in hidden, verdict.hidden)
                assertEquals("$row remembers having seen the bar", seen || (visible && height > 0), verdict.seenVisible)
                assertTrue(verdict.reason.isNotBlank())
                if (display == true) assertFalse("$row: a display that says visible always wins", verdict.hidden)
                if (visible && height > 0) assertFalse("$row: a window that sees the bar always wins", verdict.hidden)
            }
        }
        assertEquals(48, rows)
    }

    @Test
    fun theDisplayIsAskedOnlyWhenItsAnswerCanMatter() {
        val sees = ProbeRule.Bar(visible = true, height = 96)
        val gone = ProbeRule.Bar(visible = false, height = 96)
        val blind = ProbeRule.Bar(visible = true, height = 0)
        val blindGone = ProbeRule.Bar(visible = false, height = 0)
        assertFalse("a window that sees the bar has settled it", ProbeRule.asksDisplay(canAsk = true, window = sees))
        for (window in listOf(gone, blind, blindGone)) {
            assertTrue("$window", ProbeRule.asksDisplay(canAsk = true, window = window))
            assertFalse("never before API 31: $window", ProbeRule.asksDisplay(canAsk = false, window = window))
        }
    }

    @Test
    fun onlyAProbeThatNothingWakesAsksOnATimer() {
        val sees = ProbeRule.Bar(visible = true, height = 96)
        val gone = ProbeRule.Bar(visible = false, height = 96)
        val blind = ProbeRule.Bar(visible = true, height = 0)
        val shown = ProbeRule.Bar(visible = true, height = 96)
        val hidden = ProbeRule.Bar(visible = false, height = 96)
        // A window that sees the bar reports changes by itself.
        assertFalse(ProbeRule.polls(true, sees, seenVisible = true, display = null))
        assertFalse(ProbeRule.polls(true, sees, seenVisible = false, display = null))
        // One that has never seen it may be blind: nothing else will say when the bars change,
        // in either direction, and a failed call is tried again.
        for (display in listOf(shown, hidden, null)) {
            assertTrue(ProbeRule.polls(true, blind, seenVisible = false, display = display))
            assertTrue(ProbeRule.polls(true, gone, seenVisible = false, display = display))
        }
        // A witness that says hidden while the display says visible: one of them is behind.
        assertTrue(ProbeRule.polls(true, gone, seenVisible = true, display = shown))
        // Both agree it is hidden: the window will say when the bar is back.
        assertFalse(ProbeRule.polls(true, gone, seenVisible = true, display = hidden))
        assertFalse(ProbeRule.polls(true, gone, seenVisible = true, display = null))
        // Never where the display cannot be asked.
        assertFalse(ProbeRule.polls(false, blind, seenVisible = false, display = null))
        assertFalse(ProbeRule.polls(false, gone, seenVisible = true, display = null))
    }

    @Test
    fun theProbeGoesUnderTheStatusBarWheneverTheAppMayDrawThere() {
        assertEquals(IslandLayer.OVERLAY, ProbeRule.probeLayer(IslandLayer.ACCESSIBILITY, canDrawOverlays = true))
        assertEquals(IslandLayer.ACCESSIBILITY, ProbeRule.probeLayer(IslandLayer.ACCESSIBILITY, canDrawOverlays = false))
        assertEquals(IslandLayer.OVERLAY, ProbeRule.probeLayer(IslandLayer.OVERLAY, canDrawOverlays = true))
        assertEquals(IslandLayer.OVERLAY, ProbeRule.probeLayer(IslandLayer.OVERLAY, canDrawOverlays = false))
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
            ProbeRule.judge(true, 96, true, true),
            ProbeRule.judge(true, 96, true, false, 96),
            ProbeRule.judge(true, 0, true, false, 0),
            ProbeRule.judge(true, 0, true, false, 96),
        ).map { it.reason }
        assertEquals("each case reads differently", reasons.size, reasons.toSet().size)
        assertTrue(reasons.all { it.isNotBlank() })
        // Having seen the bar is never forgotten, whatever a later pass says.
        assertTrue(ProbeRule.judge(false, 0, true, null).seenVisible)
        assertTrue(ProbeRule.judge(false, 96, true, true).seenVisible)
    }

    /** Stands in for a window host: only its identity matters. */
    private class Host

    @Test
    fun aProbeRecreatedOnTheSameHostStillKnowsTheBarWasSeen() {
        // API 30, where the display cannot be asked. Screen off removes the probe, screen on over
        // a fullscreen app adds a new one. Without the memory it would not be believed until the
        // bar had been shown once more.
        val memory = ProbeMemory<Host>()
        val host = Host()
        memory.probeOn(host)
        assertFalse("nothing was seen yet", memory.seenVisibleOn(host))
        val first = ProbeRule.judge(visible = true, barHeight = 96, seenVisible = memory.seenVisibleOn(host), displaySaysVisible = null)
        memory.remember(host, first.seenVisible)

        // The new probe, on the same host.
        memory.probeOn(host)
        val start = memory.seenVisibleOn(host)
        assertTrue(start)
        val early = ProbeRule.judge(visible = true, barHeight = 0, seenVisible = start, displaySaysVisible = null)
        assertFalse("the pass before the system has said anything is still not hidden", early.hidden)
        val real = ProbeRule.judge(visible = false, barHeight = 96, seenVisible = early.seenVisible, displaySaysVisible = null)
        assertTrue("hidden from the new probe's first real pass", real.hidden)
        // The same passes with nothing remembered are refused, as before.
        assertFalse(ProbeRule.judge(visible = false, barHeight = 96, seenVisible = false, displaySaysVisible = null).hidden)
    }

    @Test
    fun whatAProbeSawDoesNotCarryOverToAnotherHost() {
        val memory = ProbeMemory<Host>()
        val overlay = Host()
        val accessibility = Host()
        memory.probeOn(overlay)
        memory.remember(overlay, true)
        assertFalse("another host starts from nothing", memory.seenVisibleOn(accessibility))
        memory.probeOn(accessibility)
        assertFalse(memory.seenVisibleOn(accessibility))
        assertFalse("and going back does not bring it back", memory.seenVisibleOn(overlay))
        // No probe for a while (screen off) keeps it; that is the case the memory is for.
        memory.probeOn(overlay)
        memory.remember(overlay, true)
        memory.probeOn(overlay)
        assertTrue(memory.seenVisibleOn(overlay))
        // A verdict that has not seen the bar is remembered as such.
        memory.remember(accessibility, false)
        assertFalse(memory.seenVisibleOn(accessibility))
        assertFalse(memory.seenVisibleOn(overlay))
    }

    @Test
    fun aRefusedHostIsAskedAgainOnceThePermissionChangesOrAHostIsRebuilt() {
        val memory = ProbeMemory<Host>()
        val overlay = Host()
        memory.permissionIs(true)
        assertFalse(memory.hasRefused(overlay))
        memory.refusedBy(overlay)
        assertTrue(memory.hasRefused(overlay))
        assertFalse("only the host that refused", memory.hasRefused(Host()))
        // The same answer pass after pass changes nothing.
        memory.permissionIs(true)
        memory.permissionIs(true)
        assertTrue(memory.hasRefused(overlay))
        // Taken away and given back: each change clears it.
        memory.permissionIs(false)
        assertFalse(memory.hasRefused(overlay))
        memory.refusedBy(overlay)
        memory.permissionIs(true)
        assertFalse(memory.hasRefused(overlay))
        // A host built anew clears it too.
        memory.refusedBy(overlay)
        memory.hostRebuilt()
        assertFalse(memory.hasRefused(overlay))
        // Forgetting a refusal does not forget what was seen.
        memory.probeOn(overlay)
        memory.remember(overlay, true)
        memory.refusedBy(overlay)
        memory.hostRebuilt()
        assertTrue(memory.seenVisibleOn(overlay))
    }

    @Test
    fun theFullscreenSettingDecidesWhatAHiddenStatusBarMeans() {
        val important = IslandPriority.NAVIGATION
        assertEquals(70, important)
        // Status bar showing: no mode changes anything.
        for (mode in FullscreenMode.entries) {
            assertEquals(ProbeRule.FullscreenPlan(blocked = false, floor = 0), ProbeRule.fullscreenPlan(mode, statusBarHidden = false))
        }
        // Status bar hidden.
        assertEquals(ProbeRule.FullscreenPlan(blocked = true, floor = 0), ProbeRule.fullscreenPlan(FullscreenMode.HIDE, true))
        assertEquals(ProbeRule.FullscreenPlan(blocked = false, floor = important), ProbeRule.fullscreenPlan(FullscreenMode.IMPORTANT, true))
        assertEquals(ProbeRule.FullscreenPlan(blocked = false, floor = 0), ProbeRule.fullscreenPlan(FullscreenMode.SHOW, true))
    }

    @Test
    fun importantOnlyLetsCallsFinishedTimersAndDirectionsThrough() {
        val floor = ProbeRule.fullscreenPlan(FullscreenMode.IMPORTANT, true).floor
        assertTrue(IslandPriority.CALL >= floor)
        assertTrue(IslandPriority.TIMER_FINISHED >= floor)
        assertTrue(IslandPriority.forKind(IslandSourceKind.NAVIGATION) >= floor)
        for (kind in listOf(
            IslandSourceKind.TIMER, IslandSourceKind.MEDIA, IslandSourceKind.LIVE_UPDATE,
            IslandSourceKind.PROGRESS, IslandSourceKind.SYSTEM, IslandSourceKind.OTHER,
        )) {
            assertTrue("$kind waits", IslandPriority.forKind(kind) < floor)
        }
        assertTrue(IslandPriority.MEDIA_PLAYING < floor)
        assertTrue(IslandPriority.STALE < floor)
    }

    @Test
    fun theProbeIsWantedUnlessTheStatusBarDoesNotMatter() {
        assertTrue(ProbeRule.needsProbe(FullscreenMode.HIDE, 35))
        assertTrue(ProbeRule.needsProbe(FullscreenMode.IMPORTANT, 35))
        assertFalse(ProbeRule.needsProbe(FullscreenMode.SHOW, 35))
        // API 28 reads the cutout through it, whatever the mode.
        for (mode in FullscreenMode.entries) assertTrue(ProbeRule.needsProbe(mode, 28))
        assertFalse(ProbeRule.needsProbe(FullscreenMode.SHOW, 27))
        assertFalse(ProbeRule.needsProbe(FullscreenMode.SHOW, 29))
    }
}
