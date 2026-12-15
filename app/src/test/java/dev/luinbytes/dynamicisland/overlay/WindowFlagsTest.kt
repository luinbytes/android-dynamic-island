package dev.luinbytes.dynamicisland.overlay

import android.view.WindowManager.LayoutParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the Island's window may take the keyboard, over every combination of what it can be
 * asked for, and when a reply field is judged to have got its keyboard. Plain JVM.
 */
class WindowFlagsTest {
    private val each = listOf(false, true)

    private fun all(check: (flags: Int, touches: Boolean, secure: Boolean, typing: Boolean, locked: Boolean, envelope: Boolean) -> Unit) {
        for (touches in each) for (secure in each) for (typing in each) for (locked in each) for (envelope in each) {
            check(WindowFlags.of(touches, secure, typing, locked, envelope), touches, secure, typing, locked, envelope)
        }
    }

    private fun has(flags: Int, flag: Int) = flags and flag != 0

    @Test
    fun theWindowNeverTakesTheKeyboardOnALockedPhone() = all { flags, _, _, _, locked, _ ->
        if (locked) {
            assertTrue(has(flags, LayoutParams.FLAG_NOT_FOCUSABLE))
            assertFalse(WindowFlags.focusable(flags))
        }
    }

    @Test
    fun theWindowTakesTheKeyboardOnlyForAReplyField() = all { flags, _, _, typing, locked, _ ->
        assertEquals(typing && !locked, WindowFlags.focusable(flags))
        assertEquals(typing && !locked, !has(flags, LayoutParams.FLAG_NOT_FOCUSABLE))
        assertEquals(WindowFlags.takesFocus(typing, locked), WindowFlags.focusable(flags))
    }

    @Test
    fun theKeyboardIsNeverKeptAwayFromAWindowThatCanTakeIt() = all { flags, _, _, _, _, _ ->
        assertFalse(has(flags, LayoutParams.FLAG_ALT_FOCUSABLE_IM))
    }

    @Test
    fun aTouchOutsideAlwaysReachesWhatIsUnderneath() = all { flags, _, _, _, _, _ ->
        assertTrue(has(flags, LayoutParams.FLAG_NOT_TOUCH_MODAL))
        assertTrue(has(flags, LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH))
        assertTrue(has(flags, LayoutParams.FLAG_LAYOUT_IN_SCREEN))
        assertTrue(has(flags, LayoutParams.FLAG_LAYOUT_NO_LIMITS))
        assertTrue(has(flags, LayoutParams.FLAG_HARDWARE_ACCELERATED))
    }

    @Test
    fun secureAndTouchesAreWhatTheyWereBeforeThereWasAField() = all { flags, touches, secure, _, _, envelope ->
        assertEquals(secure, has(flags, LayoutParams.FLAG_SECURE))
        // The envelope limits touches with its region and keeps the flag off.
        assertEquals(!touches && !envelope, has(flags, LayoutParams.FLAG_NOT_TOUCHABLE))
    }

    @Test
    fun nothingElseIsEverSet() = all { flags, _, _, _, _, _ ->
        val known = WindowFlags.ALWAYS or LayoutParams.FLAG_SECURE or LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE
        assertEquals(0, flags and known.inv())
    }

    // region Did the keyboard come

    private fun verdict(ms: Long, focused: Boolean, ime: Boolean? = null, accepting: Boolean = false, typed: Boolean = false) =
        KeyboardWatch.verdict(ms, focused, ime, accepting, typed)

    @Test
    fun aWindowThatIsNeverGivenFocusIsAFailureAfterASecond() {
        assertEquals(KeyboardWatch.Verdict.WAIT, verdict(250L, focused = false))
        assertEquals(KeyboardWatch.Verdict.WAIT, verdict(999L, focused = false))
        assertEquals(KeyboardWatch.Verdict.NO_FOCUS, verdict(1_000L, focused = false))
        assertEquals("a keyboard seen somewhere is not ours without focus", KeyboardWatch.Verdict.NO_FOCUS, verdict(1_500L, focused = false, ime = true, accepting = true))
    }

    @Test
    fun aFocusedWindowWithAKeyboardOnScreenOrConnectedIsReady() {
        assertEquals(KeyboardWatch.Verdict.READY, verdict(250L, focused = true, ime = true))
        assertEquals(KeyboardWatch.Verdict.READY, verdict(250L, focused = true, ime = null, accepting = true))
        // Insets that never reach the window must not close a field that has a keyboard connected.
        assertEquals(KeyboardWatch.Verdict.READY, verdict(5_000L, focused = true, ime = false, accepting = true))
    }

    @Test
    fun aFocusedWindowWithNoKeyboardIsAFailureAfterTwoSeconds() {
        assertEquals(KeyboardWatch.Verdict.WAIT, verdict(1_500L, focused = true, ime = false))
        assertEquals(KeyboardWatch.Verdict.WAIT, verdict(1_999L, focused = true))
        assertEquals(KeyboardWatch.Verdict.NO_KEYBOARD, verdict(2_000L, focused = true, ime = false))
        assertEquals(KeyboardWatch.Verdict.NO_KEYBOARD, verdict(2_000L, focused = true))
    }

    @Test
    fun anythingTypedSettlesItWhateverElseIsReported() {
        for (focused in each) for (ime in listOf(null, false, true)) for (accepting in each) {
            assertEquals(KeyboardWatch.Verdict.READY, verdict(10_000L, focused, ime, accepting, typed = true))
        }
    }

    @Test
    fun oneFailureIsNotYetAReasonToStopTrying() {
        assertTrue(KeyboardWatch.STRIKES >= 2)
        assertTrue(KeyboardWatch.FOCUS_MS < KeyboardWatch.KEYBOARD_MS)
        assertTrue(KeyboardWatch.STEP_MS < KeyboardWatch.FOCUS_MS)
    }

    // endregion
}
