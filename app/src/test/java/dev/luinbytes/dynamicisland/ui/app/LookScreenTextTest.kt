package dev.luinbytes.dynamicisland.ui.app

import dev.luinbytes.dynamicisland.core.FullscreenMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words under "In fullscreen apps" on the Look tab. */
class LookScreenTextTest {
    @Test
    fun importantOnlySaysWhatItKeepsAndWhatWaits() {
        val text = fullscreenDescription(FullscreenMode.IMPORTANT, sideways = false)
        assertTrue(text.startsWith("Important only keeps calls, finished timers and directions."))
        assertTrue(text.contains("Music, downloads, charging and ordinary pop ups wait"))
    }

    @Test
    fun aPhoneThatHidesInLandscapeIsToldThatComesFirst() {
        val note = "In landscape is set to Hide and still hides everything"
        assertTrue(fullscreenDescription(FullscreenMode.IMPORTANT, sideways = true).contains(note))
        assertTrue(fullscreenDescription(FullscreenMode.SHOW, sideways = true).contains(note))
        // Hide already hides everything, and a tablet or a phone with the switch off has no such rule.
        assertFalse(fullscreenDescription(FullscreenMode.HIDE, sideways = true).contains(note))
        for (mode in FullscreenMode.entries) assertFalse(fullscreenDescription(mode, sideways = false).contains(note))
    }

    @Test
    fun everyModeHasItsOwnWordsWithoutDashes() {
        val texts = FullscreenMode.entries.flatMap { mode -> listOf(true, false).map { fullscreenDescription(mode, it) } }
        assertEquals(FullscreenMode.entries.size, texts.map { it.substringBefore('.') }.toSet().size)
        for (text in texts) {
            assertFalse(text, text.contains(" - ") || text.contains('–') || text.contains('—'))
            assertTrue(text, text.endsWith("."))
        }
    }
}
