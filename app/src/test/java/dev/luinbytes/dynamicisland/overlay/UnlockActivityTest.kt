package dev.luinbytes.dynamicisland.overlay

import android.app.Application
import android.app.KeyguardManager
import android.content.ComponentName
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** The empty screen that asks Android for its unlock prompt: it must end on every path. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnlockActivityTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val keyguard get() = shadowOf(app.getSystemService(KeyguardManager::class.java))
    private var ran = 0

    @Before
    fun setUp() {
        IslandLog.clear()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, UnlockActivity::class.java))
        IslandRuntime.lockedForTest = true
        IslandRuntime.unlockPromptForTest = { true }
        keyguard.setKeyguardLocked(true)
    }

    @After
    fun tearDown() {
        IslandRuntime.onUnlockResult(false, "test over")
        IslandRuntime.lockedForTest = null
        IslandRuntime.unlockPromptForTest = null
        keyguard.setKeyguardLocked(false)
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun ask() = assertTrue(IslandRuntime.requestUnlock("test") { ran++ })

    private fun pass(millis: Long) = ShadowLooper.idleMainLooper(millis, TimeUnit.MILLISECONDS)

    @Test
    fun unlockingRunsWhatWaitedOnceAndCloses() {
        ask()
        val controller = Robolectric.buildActivity(UnlockActivity::class.java).setup()
        assertFalse(controller.get().isFinishing)
        assertEquals(0, ran)

        // The user unlocks: Robolectric answers the pending request with success.
        keyguard.setKeyguardLocked(false)
        pass(0L)
        assertEquals(1, ran)
        assertTrue(controller.get().isFinishing)
        assertFalse(IslandRuntime.awaitingUnlock)

        controller.pause().stop().destroy()
        assertEquals("closing it afterwards runs nothing again", 1, ran)
    }

    @Test
    fun aPhoneThatIsAlreadyUnlockedCarriesOnAtOnce() {
        ask()
        keyguard.setKeyguardLocked(false)
        val controller = Robolectric.buildActivity(UnlockActivity::class.java).setup()
        assertEquals(1, ran)
        assertTrue(controller.get().isFinishing)
    }

    @Test
    fun leavingThePromptRunsNothingAndClears() {
        ask()
        val controller = Robolectric.buildActivity(UnlockActivity::class.java).setup()
        controller.pause().stop()
        assertEquals(0, ran)
        assertFalse(IslandRuntime.awaitingUnlock)
        assertTrue(controller.get().isFinishing)
        // Unlocking later, by any means, must not run what was dropped.
        keyguard.setKeyguardLocked(false)
        pass(1_000L)
        assertEquals(0, ran)
    }

    @Test
    fun anUnansweredPromptClosesItselfAfterHalfAMinute() {
        ask()
        val controller = Robolectric.buildActivity(UnlockActivity::class.java).setup()
        pass(IslandRuntime.UNLOCK_TIMEOUT_MS + 100L)
        assertTrue(controller.get().isFinishing)
        assertEquals(0, ran)
        assertFalse(IslandRuntime.awaitingUnlock)
    }

    @Test
    fun startedWithNothingToWaitForItClosesAtOnce() {
        val controller = Robolectric.buildActivity(UnlockActivity::class.java).setup()
        assertTrue(controller.get().isFinishing)
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("nothing to wait for"))
    }

    @Test
    fun itIsDeclaredPrivateAndOutOfTheWay() {
        // The manifest is what keeps other apps from starting it and keeps it out of recents.
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        val entry = manifest.substringAfter("android:name=\".overlay.UnlockActivity\"").substringBefore("/>")
        assertTrue(entry, entry.contains("android:exported=\"false\""))
        assertTrue(entry, entry.contains("android:excludeFromRecents=\"true\""))
        assertTrue(entry, entry.contains("android:noHistory=\"true\""))
        assertTrue(entry, entry.contains("android:taskAffinity=\"\""))
        for (change in listOf("orientation", "screenSize", "smallestScreenSize", "screenLayout", "uiMode")) {
            assertTrue("started again by $change, which drops what waits", entry.substringAfter("configChanges=\"").substringBefore('"').split('|').contains(change))
        }
        assertFalse("no new permission for it", manifest.contains("DISABLE_KEYGUARD") || manifest.contains("USE_FULL_SCREEN_INTENT"))
    }
}
