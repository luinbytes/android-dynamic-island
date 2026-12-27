package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Looper
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.BarRinger
import dev.luinbytes.dynamicisland.statusbar.PhoneSwitch
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics

/** The status card and its switches, against the phone's own services where an app may use them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StatusCardSwitchesTest {
    private val engine = IslandStateEngine
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var bar: BarFacts? = BarFacts(battery = BarBattery(48), wifiOn = false, bluetoothOn = true, carrier = "Vodafone", signal = 3)
    private var carrying = true
    private val pressed = ArrayList<Pair<PhoneSwitch, Int>>()
    private var helper = true

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandRuntime.lockedForTest = false
        IslandSettingsStore.setForTest(IslandSettings(pullDownGlance = false, ringerAlerts = true, torchActivity = true))
        GlanceSource.bar = { bar }
        GlanceSource.carrying = { carrying }
        GlanceSource.press = { switch, value -> helper.also { if (it) pressed += switch to value } }
        GlanceSource.nextEvent = null
        GlanceSource.start(app)
    }

    @After
    fun tearDown() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        bar = null
        GlanceSource.refresh()
        IslandRuntime.lockedForTest = null
        IslandSettingsStore.setForTest(IslandSettings())
        engine.reset()
    }

    private val card: IslandGlance.Status? get() = engine.readyGlance?.status

    private fun switch(id: String): IslandAction = card!!.switches.first { it.id == id }

    private fun press(id: String) = GlanceSource.performAction(IslandGlance.ID, id)

    private fun phone(change: (BarFacts) -> BarFacts) {
        bar = change(bar!!)
        GlanceSource.refresh()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun theCardIsThereWhateverTheGlanceSettingSaysAndGoesWithTheStatusBar() {
        assertNotNull(card)
        carrying = false
        GlanceSource.refresh()
        assertNull("the setting decides again", engine.readyGlance)
        IslandSettingsStore.setForTest(IslandSettings(pullDownGlance = true))
        GlanceSource.refresh()
        assertNotNull("in landscape too, where the phone's own bar shows", card)
        bar = null
        GlanceSource.refresh()
        assertNull("the plain glance", card)
        assertNotNull(engine.readyGlance)
    }

    @Test
    fun aRadioWaitsForThePhoneAndIsNeverShownOnBeforeItIs() {
        assertTrue(press("wifi"))
        assertEquals(listOf(PhoneSwitch.WIFI to 1), pressed)
        assertFalse("still off", switch("wifi").toggle!!.on)
        assertFalse(switch("wifi").enabled)
        assertFalse("a second press goes nowhere", press("wifi"))
        phone { it.copy(wifiOn = true) }
        assertTrue(switch("wifi").toggle!!.on)
        assertTrue(switch("wifi").enabled)
        assertTrue(press("wifi"))
        assertEquals(PhoneSwitch.WIFI to 0, pressed.last())
    }

    @Test
    fun aRadioThatNeverTurnsCanBePressedAgain() {
        press("airplane")
        assertFalse(switch("airplane").enabled)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertTrue(switch("airplane").enabled)
        assertFalse(switch("airplane").toggle!!.on)
        helper = false
        assertFalse(press("airplane"))
        assertTrue("nothing to wait for without the helper", switch("airplane").enabled)
    }

    @Test
    fun doNotDisturbGoesThroughTheHelperAndTheSoundIsTheAppsOwn() {
        assertTrue(press("dnd"))
        phone { it.copy(doNotDisturb = true, ringer = BarRinger.SILENT) }
        assertFalse(press("sound"))
        assertTrue(press("dnd"))
        assertEquals(listOf(PhoneSwitch.DO_NOT_DISTURB to 1, PhoneSwitch.DO_NOT_DISTURB to 0), pressed)
    }

    @Test
    fun aLockedPhoneKeepsItsRadios() {
        IslandRuntime.lockedForTest = true
        for (id in listOf("wifi", "bluetooth", "airplane")) assertFalse(id, press(id))
        assertTrue(pressed.isEmpty())
        assertTrue(press("dnd"))
    }

    @Test
    fun onALockedPhoneTheCarriedPillOpensItWhateverTheGlanceSettingSays() {
        IslandRuntime.lockedForTest = true
        val touches = listOf<() -> Unit>(
            IslandInteractor::tapStatus,
            IslandInteractor::longPress,
            { IslandInteractor.swipe(IslandSwipe.DOWN) },
            { IslandInteractor.swipe(IslandSwipe.LEFT) },
        )
        touches.forEachIndexed { index, touch ->
            touch()
            assertTrue("touch $index", engine.snapshot.glanceOpen)
            engine.collapse()
        }
        val shown = engine.snapshot.glance!!.content.forDisplay(locked = true)
        assertEquals(listOf("dnd", "sound", "torch"), shown.actions.map { it.id })
        assertNotNull(shown.glance!!.status)
    }

    @Test
    fun theAlarmHasItsDayOnlyWhenItIsNotTheNextTime() {
        val time = android.text.format.DateFormat.getTimeFormat(app)
        val now = System.currentTimeMillis()
        val soon = now + 60 * 60_000L
        val later = now + 3 * 24 * 60 * 60_000L
        phone { it.copy(alarmAt = soon) }
        assertEquals(time.format(java.util.Date(soon)), card?.alarm)
        phone { it.copy(alarmAt = later) }
        assertTrue(card!!.alarm!!.endsWith(" " + time.format(java.util.Date(later))))
    }

    @Test
    fun theLogSaysWhichPartsAndNeverWho() {
        phone { it.copy(signal = 2) }
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log.contains("status=battery,mobile"))
        assertFalse(log.contains("Vodafone"))
    }

    /** One story in one test: [DeviceSource] is started once per process, as on a phone. */
    @Test
    fun theCardStaysOpenThroughWhatItsOwnSwitchesDo() {
        val cameras = app.getSystemService(CameraManager::class.java)
        val characteristics = ShadowCameraCharacteristics.newCameraCharacteristics()
        Shadow.extract<ShadowCameraCharacteristics>(characteristics).apply {
            set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
            set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
        }
        shadowOf(cameras).addCamera("0", characteristics)
        DeviceSource.start(app)
        cameras.setTorchMode("0", false)
        idle()
        assertTrue(engine.setExpanded(IslandGlance.ID, true))

        assertTrue(press("sound"))
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, audio.ringerMode)
        app.sendBroadcast(Intent(AudioManager.RINGER_MODE_CHANGED_ACTION).setPackage(app.packageName))
        idle()
        assertTrue("no pop up over the switch that says it", engine.alerts.isEmpty())

        assertTrue(press("torch"))
        idle()
        assertTrue(switch("torch").toggle!!.on)
        assertTrue(engine.snapshot.glanceOpen)

        engine.collapse()
        idle()
        assertEquals("the flashlight's own pill once the card is gone", "system:torch", engine.snapshot.selectedId)
        assertEquals(IslandPresentation.COMPACT, engine.snapshot.presentation)
    }
}
