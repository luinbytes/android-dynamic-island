package dev.luinbytes.dynamicisland.statusbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The icon colour as `dumpsys window displays` tells it. The text follows AOSP's DisplayPolicy and AppearanceRegion. */
class StatusBarAppearanceTest {
    private fun dump(vararg regions: String, display: Int = 0) =
        """
        WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
          Display: mDisplayId=$display (organized)
            init=1344x2992 480dpi
          DisplayPolicy
            mLastAppearance=LIGHT_NAVIGATION_BARS
            mLastStatusBarAppearanceRegions=
        """.trimIndent().lines() + regions.map { "          AppearanceRegion{$it}" }

    private fun read(lines: List<String>) = StatusBarAppearance.darkIcons(lines.asSequence())

    @Test
    fun aLightAppWantsDarkIcons() =
        assertEquals(true, read(dump("LIGHT_STATUS_BARS LIGHT_NAVIGATION_BARS bounds=[0,0][1344,2992]")))

    @Test
    fun aDarkAppWantsLightIcons() {
        assertEquals(false, read(dump(" bounds=[0,0][1344,2992]")))
        assertEquals(false, read(dump("LIGHT_NAVIGATION_BARS bounds=[0,0][1344,2992]")))
    }

    @Test
    fun inSplitScreenTheUpperAppDecides() =
        assertEquals(true, read(dump(" bounds=[0,1500][1344,2992]", "LIGHT_STATUS_BARS bounds=[0,0][1344,1480]")))

    @Test
    fun anotherDisplayDoesNotCount() {
        assertNull(read(dump("LIGHT_STATUS_BARS bounds=[0,0][1920,1080]", display = 10)))
        assertEquals(
            false,
            read(dump("LIGHT_STATUS_BARS bounds=[0,0][1920,1080]", display = 2) + dump(" bounds=[0,0][1344,2992]")),
        )
    }

    @Test
    fun noAnswerWithoutTheRegions() {
        assertNull(read(emptyList()))
        assertNull(read(dump()))
    }
}
