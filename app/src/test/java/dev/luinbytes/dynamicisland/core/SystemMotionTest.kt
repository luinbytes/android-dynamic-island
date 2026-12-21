package dev.luinbytes.dynamicisland.core

import android.app.Application
import android.content.Intent
import android.os.PowerManager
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

/** What the phone says (animations removed, Battery Saver) makes what is drawn calmer, and never what is stored. */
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

    /** The motion a frame is drawn with, for a choice and what the phone says. */
    private fun drawn(choice: IslandMotion, withSaver: Boolean, systemReduced: Boolean = false, powerSave: Boolean = false): IslandMotion =
        frameSettings(IslandSettings(motion = choice, stillWithBatterySaver = withSaver), systemReduced, powerSave).motion

    @Test
    fun stillOffNeverGoesStillEvenOnBatterySaver() {
        for (choice in listOf(IslandMotion.FULL, IslandMotion.REDUCED)) {
            assertEquals(choice, drawn(choice, withSaver = false))
            assertEquals("Battery Saver alone changes nothing", choice, drawn(choice, withSaver = false, powerSave = true))
        }
    }

    @Test
    fun stillOnIsStillWhateverThePhoneSays() {
        for (reduced in listOf(false, true)) {
            for (saver in listOf(false, true)) {
                assertEquals(IslandMotion.STILL, drawn(IslandMotion.STILL, withSaver = false, systemReduced = reduced, powerSave = saver))
                assertEquals(IslandMotion.STILL, drawn(IslandMotion.STILL, withSaver = true, systemReduced = reduced, powerSave = saver))
            }
        }
    }

    @Test
    fun stillWithBatterySaverFollowsBatterySaver() {
        assertEquals(IslandMotion.FULL, drawn(IslandMotion.FULL, withSaver = true, powerSave = false))
        assertEquals(IslandMotion.STILL, drawn(IslandMotion.FULL, withSaver = true, powerSave = true))
        assertEquals("a Reduced choice stays Reduced off Battery Saver", IslandMotion.REDUCED, drawn(IslandMotion.REDUCED, withSaver = true))
        assertEquals(IslandMotion.STILL, drawn(IslandMotion.REDUCED, withSaver = true, powerSave = true))
        assertEquals("Battery Saver wins over animations removed", IslandMotion.STILL, drawn(IslandMotion.FULL, withSaver = true, systemReduced = true, powerSave = true))
    }

    @Test
    fun aPhoneWithAnimationsRemovedMakesAFullChoiceReducedAndNoCalmer() {
        assertEquals(IslandMotion.REDUCED, drawn(IslandMotion.FULL, withSaver = false, systemReduced = true))
        assertEquals(IslandMotion.REDUCED, drawn(IslandMotion.REDUCED, withSaver = false, systemReduced = true))
        assertEquals(IslandMotion.REDUCED, drawn(IslandMotion.FULL, withSaver = true, systemReduced = true, powerSave = false))
    }

    @Test
    fun nothingButTheMotionChangesAndTheStoredChoiceIsLeftAlone() {
        val own = IslandSettings(widthScale = 1.1f, accentGlow = true, haptics = false, popUpSeconds = 7, stillWithBatterySaver = true)
        val frame = frameSettings(own, systemReduced = false, powerSave = true)
        assertEquals(IslandMotion.STILL, frame.motion)
        assertEquals("nothing else changes", own, frame.copy(motion = IslandMotion.FULL))
        assertEquals("the input is not touched", IslandMotion.FULL, own.motion)
        // With nothing to change, the very same object goes through, so nothing is redrawn for it.
        assertSame(own, frameSettings(own, systemReduced = false, powerSave = false))
        val calm = own.copy(motion = IslandMotion.REDUCED)
        assertSame(calm, frameSettings(calm, systemReduced = true, powerSave = false))
        val still = own.copy(motion = IslandMotion.STILL)
        assertSame(still, frameSettings(still, systemReduced = true, powerSave = true))
    }

    @Test
    fun thePhonesStateIsReadAtStartAndFollowedAfterwards() {
        val resolver = app.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val changes = ArrayList<Boolean>()
        SystemMotion.onChange = { changes += SystemMotion.reduced }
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

        // Battery Saver is followed by its broadcast alone, with no read asked for.
        assertFalse(SystemMotion.powerSave)
        val told = changes.size
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(SystemMotion.powerSave)
        assertEquals(told + 1, changes.size)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(false)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(SystemMotion.powerSave)
        assertEquals(told + 2, changes.size)
    }

    @Test
    fun theNoteOnTheLookScreenHasNoDashes() {
        val note = SystemMotion.FORCED_NOTE
        assertFalse(note.contains(" - ") || note.contains('–') || note.contains('—'))
        assertTrue(note.startsWith("Reduced for now"))
    }
}
