package dev.luinbytes.dynamicisland.sources.device

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Looper
import dev.luinbytes.dynamicisland.core.IslandLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice

/**
 * What [AccessoryBattery] listens for and what it believes: only when asked and allowed, only a
 * level from 0 to 100, only from a device that is paired and has a name. And the name stays out
 * of the log.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AccessoryBatteryTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val levels = ArrayList<Pair<String, Int>>()
    private val battery = AccessoryBattery(app) { name, percent -> levels += name to percent }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun actions(): Set<String> = shadowOf(app).registeredReceivers
        .flatMap { wrapper -> wrapper.intentFilter.actionsIterator().asSequence().toList() }
        .toSet()

    private fun headset(name: String? = "Pixel Buds", alias: String? = null, paired: Boolean = true): BluetoothDevice {
        val device = ShadowBluetoothDevice.newInstance("00:11:22:33:44:55")
        val shadow = shadowOf(device)
        shadow.setName(name)
        if (alias != null) shadow.setAlias(alias)
        shadow.setBondState(if (paired) BluetoothDevice.BOND_BONDED else BluetoothDevice.BOND_NONE)
        return device
    }

    private fun report(level: Int?, device: BluetoothDevice? = headset()) {
        val intent = Intent(AccessoryBattery.ACTION_BATTERY_LEVEL_CHANGED)
        if (level != null) intent.putExtra(AccessoryBattery.EXTRA_BATTERY_LEVEL, level)
        if (device != null) intent.putExtra(BluetoothDevice.EXTRA_DEVICE, device)
        app.sendBroadcast(intent)
        idle()
    }

    @Before
    fun setUp() {
        IslandLog.clear()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
    }

    @After
    fun tearDown() {
        battery.watch(false)
    }

    @Test
    fun theBroadcastIsNamedByItsTextBecauseTheSdkDoesNotListIt() {
        assertEquals("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED", AccessoryBattery.ACTION_BATTERY_LEVEL_CHANGED)
        assertEquals("android.bluetooth.device.extra.BATTERY_LEVEL", AccessoryBattery.EXTRA_BATTERY_LEVEL)
    }

    @Test
    fun onlyALevelFromZeroToAHundredIsALevel() {
        assertEquals(0, AccessoryBattery.level(0))
        assertEquals(82, AccessoryBattery.level(82))
        assertEquals(100, AccessoryBattery.level(100))
        // What Android sends for "not known", among other things when the device leaves.
        assertNull(AccessoryBattery.level(-1))
        assertNull(AccessoryBattery.level(101))
        assertNull(AccessoryBattery.level(Int.MIN_VALUE))
    }

    @Test
    fun itListensOnlyOnAndroid12OrNewerWhenAskedAndAllowedAndWhileHeadphonePopUpsAreOn() {
        assertTrue(AccessoryBattery.wanted(sdk = 31, setting = true, audioAlerts = true, permitted = true))
        assertTrue(AccessoryBattery.wanted(sdk = 36, setting = true, audioAlerts = true, permitted = true))
        assertFalse(AccessoryBattery.wanted(sdk = 30, setting = true, audioAlerts = true, permitted = true))
        assertFalse(AccessoryBattery.wanted(sdk = 35, setting = false, audioAlerts = true, permitted = true))
        assertFalse(AccessoryBattery.wanted(sdk = 35, setting = true, audioAlerts = false, permitted = true))
        assertFalse(AccessoryBattery.wanted(sdk = 35, setting = true, audioAlerts = true, permitted = false))
    }

    @Test
    fun thePermissionIsReadFromAndroidEachTime() {
        assertTrue(AccessoryBattery.permitted(app))
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        assertFalse(AccessoryBattery.permitted(app))
    }

    @Test
    @Config(sdk = [30])
    fun beforeAndroid12ItIsNeverSupportedOrPermitted() {
        assertFalse(AccessoryBattery.supported)
        assertFalse(AccessoryBattery.permitted(app))
    }

    @Test
    fun nothingIsRegisteredUntilItIsWatchedAndNothingIsLeftAfter() {
        assertFalse(AccessoryBattery.ACTION_BATTERY_LEVEL_CHANGED in actions())
        assertFalse(battery.listening)

        battery.watch(true)
        battery.watch(true)
        assertTrue(battery.listening)
        assertEquals(1, shadowOf(app).registeredReceivers.count { it.intentFilter.hasAction(AccessoryBattery.ACTION_BATTERY_LEVEL_CHANGED) })

        battery.watch(false)
        assertFalse(battery.listening)
        assertFalse(AccessoryBattery.ACTION_BATTERY_LEVEL_CHANGED in actions())
        report(82)
        assertTrue(levels.isEmpty())
    }

    @Test
    fun aPairedHeadsetsLevelIsPassedOnWithItsName() {
        battery.watch(true)
        report(82)
        assertEquals(listOf("Pixel Buds" to 82), levels)
        assertEquals(1, battery.heard)
    }

    @Test
    fun theNameTheUserGaveTheHeadsetWinsOverItsOwn() {
        battery.watch(true)
        report(64, headset(name = "Pixel Buds Pro", alias = "Work buds"))
        assertEquals(listOf("Work buds" to 64), levels)
    }

    @Test
    fun aLevelThatIsUnknownOutOfRangeOrMissingIsDropped() {
        battery.watch(true)
        report(-1)
        report(101)
        report(null)
        assertTrue(levels.isEmpty())
        assertEquals(0, battery.heard)
    }

    @Test
    fun aLevelWithNoDeviceAnUnpairedDeviceOrANamelessOneIsDropped() {
        battery.watch(true)
        // Anyone can send to an exported receiver; a made up broadcast has no paired device in it.
        report(82, device = null)
        report(82, headset(paired = false))
        report(82, headset(name = null))
        report(82, headset(name = "  "))
        assertTrue(levels.isEmpty())
    }

    @Test
    fun theLogSaysWhatArrivedButNeverTheNameOrAddress() {
        battery.watch(true)
        report(82, headset(name = "Pixel Buds Pro", alias = "Work buds"))
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("accessory battery broadcast level=82 usable=true hasDevice=true paired=true hasName=true"))
        assertFalse(log, log.contains("Work buds"))
        assertFalse(log, log.contains("Pixel Buds"))
        assertFalse(log, log.contains("00:11:22"))
    }
}
