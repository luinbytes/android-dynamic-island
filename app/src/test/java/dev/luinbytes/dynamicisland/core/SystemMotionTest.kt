package dev.luinbytes.dynamicisland.core

import android.app.Application
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

/** The phone's own "Remove animations" turns Reduce motion on for what is drawn, and never for what is stored. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SystemMotionTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @After
    fun reset() {
        SystemMotion.onChange = null
        SystemMotion.setForTest(false)
    }

    @Test
    fun animationsAreOffWhenEitherReadingSaysSo() {
        assertFalse(SystemMotion.systemReduced(scale = 1f, animatorsEnabled = true))
        assertFalse("a slower or faster scale is still animation", SystemMotion.systemReduced(scale = 0.5f, animatorsEnabled = true))
        assertFalse(SystemMotion.systemReduced(scale = 10f, animatorsEnabled = true))
        assertTrue("Remove animations", SystemMotion.systemReduced(scale = 0f, animatorsEnabled = true))
        assertTrue("Battery Saver: the setting does not move", SystemMotion.systemReduced(scale = 1f, animatorsEnabled = false))
        assertTrue(SystemMotion.systemReduced(scale = 0f, animatorsEnabled = false))
    }

    @Test
    fun aFrameIsCalmWhenTheUserOrThePhoneAsksForIt() {
        val own = IslandSettings(reduceMotion = false)
        assertFalse(frameSettings(own, systemReduced = false).reduceMotion)
        assertTrue(frameSettings(own, systemReduced = true).reduceMotion)
        assertTrue(frameSettings(own.copy(reduceMotion = true), systemReduced = false).reduceMotion)
        assertTrue(frameSettings(own.copy(reduceMotion = true), systemReduced = true).reduceMotion)
    }

    @Test
    fun nothingButReduceMotionChangesAndTheStoredChoiceIsLeftAlone() {
        val own = IslandSettings(widthScale = 1.1f, accentGlow = true, haptics = false, popUpSeconds = 7, reduceMotion = false)
        val drawn = frameSettings(own, systemReduced = true)
        assertEquals(own, drawn.copy(reduceMotion = false))
        assertFalse("the input is not touched", own.reduceMotion)
        // With nothing to add, the very same object goes through, so nothing is redrawn for it.
        assertSame(own, frameSettings(own, systemReduced = false))
        val calm = own.copy(reduceMotion = true)
        assertSame(calm, frameSettings(calm, systemReduced = true))
    }

    @Test
    fun thePhonesSettingIsReadAtStartAndFollowedAfterwards() {
        val resolver = app.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val changes = ArrayList<Boolean>()
        SystemMotion.onChange = { changes += it }
        SystemMotion.start(app)
        SystemMotion.refresh()
        assertTrue("animations were already removed when the app started", SystemMotion.reduced)

        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        resolver.notifyChange(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), null)
        shadowOf(Looper.getMainLooper()).idle()
        SystemMotion.refresh()
        assertFalse(SystemMotion.reduced)

        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        SystemMotion.refresh()
        assertTrue(SystemMotion.reduced)
        // Told once per change, however often it is read.
        SystemMotion.refresh()
        SystemMotion.refresh()
        assertEquals(listOf(false, true), changes.takeLast(2))
        assertEquals(changes.size, changes.zipWithNext().count { (a, b) -> a != b } + 1)
    }

    @Test
    fun theNoteOnTheLookScreenHasNoDashes() {
        val note = SystemMotion.FORCED_NOTE
        assertFalse(note.contains(" - ") || note.contains('–') || note.contains('—'))
        assertTrue(note.startsWith("On because"))
    }
}
