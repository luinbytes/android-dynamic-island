package dev.luinbytes.dynamicisland.overlay

import android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
import android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
import android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
import android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
import dev.luinbytes.dynamicisland.overlay.ShadeRule.Sight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When Android's shade counts as open. The window lists are what AOSP 16 would report on the
 * 1344 x 2992 phone of the screenshot, worked out from its source, not recorded on a phone.
 */
class ShadeRuleTest {
    private val width = 1344
    private val height = 2992

    private fun window(type: Int, left: Int, top: Int, right: Int, bottom: Int, titled: Boolean = false) =
        ListedWindow(type, titled, left, top, right, bottom)

    private val app = window(TYPE_APPLICATION, 0, 0, width, height, titled = true)
    private val statusBar = window(TYPE_SYSTEM, 0, 0, width, 159)
    private val navigationBar = window(TYPE_SYSTEM, 0, height - 72, width, height)
    private val island = window(TYPE_ACCESSIBILITY_OVERLAY, 340, 38, 1070, 162, titled = true)
    private val shade = window(TYPE_SYSTEM, 0, 0, width, height)
    private val powerMenu = window(TYPE_SYSTEM, 0, 0, width, height, titled = true)
    private val volume = window(TYPE_SYSTEM, 1150, 800, width, 1900)
    private val banner = window(TYPE_SYSTEM, 0, 100, width, 900)
    private val tileDialog = window(TYPE_SYSTEM, 60, 700, width - 60, 2200, titled = true)
    private val keyboard = window(TYPE_INPUT_METHOD, 0, 1900, width, height)

    private fun sight(vararg windows: ListedWindow) = ShadeRule.sight(windows.toList(), width, height)

    @Test
    fun theShadeIsTheUntitledSystemWindowOverTheWholeScreen() {
        assertEquals(Sight.COVERS, sight(island, navigationBar, shade))
        assertEquals("the app keeps the focus for the first moments", Sight.COVERS, sight(island, shade, app))
        assertEquals("a reply typed in the shade", Sight.COVERS, sight(keyboard, shade))
    }

    @Test
    fun whatElseSitsOverAnAppIsNotTheShade() {
        assertEquals("the status bar", Sight.GONE, sight(island, navigationBar, statusBar, app))
        assertEquals("a banner", Sight.GONE, sight(island, banner, statusBar, app))
        assertEquals("the volume dialog", Sight.GONE, sight(island, volume, statusBar, app))
        assertEquals("the keyboard", Sight.GONE, sight(island, keyboard, statusBar, app))
        assertEquals("the power menu", Sight.UNSEEN, sight(island, powerMenu))
    }

    @Test
    fun theIslandsOwnWindowIsNeverTheShade() {
        val grown = window(TYPE_ACCESSIBILITY_OVERLAY, 0, 0, width, height)
        assertEquals(Sight.GONE, sight(grown, statusBar, app))
    }

    @Test
    fun aSidewaysPhoneIsMeasuredSideways() {
        val sideways = window(TYPE_SYSTEM, 0, 0, height, width)
        assertEquals(Sight.COVERS, ShadeRule.sight(listOf(sideways), height, width))
        assertEquals("the phone turned and the list has not caught up", Sight.UNSEEN, sight(sideways))
    }

    @Test
    fun withNothingToGoOnNothingIsHidden() {
        assertEquals(Sight.GONE, sight())
        assertEquals(Sight.GONE, ShadeRule.sight(listOf(shade, app), 0, 0))
    }

    @Test
    fun theShadeOpensAndCloses() {
        val watch = ShadeWatch()
        watch.look(sight(island, statusBar, app), locked = false)
        assertFalse(watch.open)
        watch.look(sight(island, shade), locked = false)
        assertTrue(watch.open)
        watch.look(sight(island, statusBar, app), locked = false)
        assertFalse(watch.open)
    }

    @Test
    fun aDialogFromATileDoesNotBringThePillBackOverTheShade() {
        val watch = ShadeWatch()
        watch.look(sight(shade), locked = false)
        watch.look(sight(island, tileDialog), locked = false)
        assertTrue(watch.open)
        watch.look(sight(shade), locked = false)
        assertTrue(watch.open)
        watch.look(sight(statusBar, app), locked = false)
        assertFalse(watch.open)
    }

    @Test
    fun thePowerMenuOverAnAppHidesNothing() {
        val watch = ShadeWatch()
        watch.look(sight(statusBar, app), locked = false)
        watch.look(sight(island, powerMenu), locked = false)
        assertFalse(watch.open)
    }

    @Test
    fun theLockScreenIsNotTheShade() {
        val watch = ShadeWatch()
        watch.look(sight(island, shade), locked = true)
        assertFalse(watch.open)
        // The phone is unlocked and the lock screen is still fading.
        watch.look(sight(island, shade), locked = false)
        assertFalse(watch.open)
        watch.look(sight(island, powerMenu), locked = false)
        watch.look(sight(island, shade), locked = false)
        assertFalse(watch.open)
        // It has gone, so the next one is the shade.
        watch.look(sight(statusBar, app), locked = false)
        watch.look(sight(island, shade), locked = false)
        assertTrue(watch.open)
    }

    @Test
    fun aPhoneThatLocksUnderAnOpenShadeShowsThePill() {
        val watch = ShadeWatch()
        watch.look(sight(shade), locked = false)
        watch.look(sight(powerMenu), locked = true)
        assertFalse(watch.open)
        watch.look(sight(shade), locked = true)
        assertFalse(watch.open)
    }

    @Test
    fun aLostSignalShowsThePill() {
        val watch = ShadeWatch()
        watch.look(sight(shade), locked = false)
        watch.look(sight(), locked = false)
        assertFalse(watch.open)
        watch.look(sight(shade), locked = false)
        watch.reset()
        assertFalse(watch.open)
    }
}
