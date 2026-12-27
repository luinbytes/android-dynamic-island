package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowCameraManager

/**
 * The flashlight's brightness as [DeviceSignals] reads and sets it. A test phone has no flash
 * driver, so this pins what must hold without one: nothing is set while the flashlight is off or
 * has one level, and no call can throw into the Island.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TorchLevelSignalsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val cameras = app.getSystemService(CameraManager::class.java)
    private val seen = ArrayList<DeviceSignalSnapshot>()
    private val signals = DeviceSignals(app, onAudioOutput = {}, onChanged = { seen += it })

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun addBackCamera(maxLevel: Int?) {
        val characteristics = ShadowCameraCharacteristics.newCameraCharacteristics()
        shadowOf(characteristics).set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
        shadowOf(characteristics).set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
        if (maxLevel != null) shadowOf(characteristics).set(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL, maxLevel)
        shadowOf(cameras).addCamera("0", characteristics)
    }

    @After
    fun tearDown() = signals.stop()

    @Test
    fun aPhoneWithoutAFlashSetsNothing() {
        signals.start()
        idle()
        assertFalse(signals.setTorchLevel(3))
        assertEquals(1, signals.snapshot.torchMaxLevel)
        assertNull(signals.snapshot.torchLevel)
    }

    @Test
    fun aFlashWithOneBrightnessHasNoLevel() {
        addBackCamera(maxLevel = null)
        signals.start()
        cameras.setTorchMode("0", true)
        idle()
        assertEquals(true, signals.snapshot.torchEnabled)
        assertEquals(1, signals.snapshot.torchMaxLevel)
        assertNull(signals.snapshot.torchLevel)
        assertFalse(signals.setTorchLevel(3))
    }

    @Test
    fun theBrightnessIsNeverSetWhileTheFlashlightIsOff() {
        addBackCamera(maxLevel = 45)
        signals.start()
        idle()
        // Setting a level would switch it on, and only the torch's own controls ask for that.
        assertFalse(signals.setTorchLevel(20))
        assertNull(signals.snapshot.torchLevel)
        cameras.setTorchMode("0", true)
        idle()
        cameras.setTorchMode("0", false)
        idle()
        assertEquals(false, signals.snapshot.torchEnabled)
        assertNull("off has no level", signals.snapshot.torchLevel)
        assertFalse(signals.setTorchLevel(20))
    }

    @Test
    fun withTheFlashlightOnSettingALevelNeverThrows() {
        addBackCamera(maxLevel = 45)
        signals.start()
        cameras.setTorchMode("0", true)
        idle()
        assertEquals(45, signals.snapshot.torchMaxLevel)
        // Whether the test phone takes the level or refuses it, the answer is a plain yes or no.
        signals.setTorchLevel(900)
        signals.setTorchLevel(-5)
        idle()
        val level = signals.snapshot.torchLevel
        assertEquals("a level, when there is one, is inside the range", true, level == null || level in 1..45)
    }

    /** Takes a level, which the test phone's own flash refuses. */
    @Implements(CameraManager::class)
    class DimmableFlash : ShadowCameraManager() {
        @Implementation(minSdk = 33)
        protected fun turnOnTorchWithStrengthLevel(cameraId: String, level: Int) {
            asked += "$cameraId at $level"
        }

        companion object {
            val asked = ArrayList<String>()
        }
    }

    @Test
    @Config(shadows = [DimmableFlash::class])
    fun theTorchControlsSwitchItOnAtTheirLevel() {
        addBackCamera(maxLevel = 45)
        signals.start()
        cameras.setTorchMode("0", false)
        idle()
        assertFalse(signals.setTorchLevel(27))
        assertTrue(signals.setTorchLevel(27, turnOn = true))
        assertTrue(signals.setTorchLevel(900, turnOn = true))
        assertEquals(listOf("0 at 27", "0 at 45"), DimmableFlash.asked)
    }
}
