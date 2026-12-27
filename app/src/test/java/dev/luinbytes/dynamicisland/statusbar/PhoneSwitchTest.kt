package dev.luinbytes.dynamicisland.statusbar

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The helper runs these commands and no others. */
class PhoneSwitchTest {
    private fun said(switch: PhoneSwitch, value: Int, sdk: Int = 37) = switch.command(value, sdk)?.joinToString(" ")

    @Test
    fun eachSwitchHasOneCommandForOnAndOneForOff() {
        assertEquals("/system/bin/cmd wifi set-wifi-enabled enabled", said(PhoneSwitch.WIFI, 1))
        assertEquals("/system/bin/cmd wifi set-wifi-enabled disabled", said(PhoneSwitch.WIFI, 0))
        assertEquals("/system/bin/cmd bluetooth_manager enable", said(PhoneSwitch.BLUETOOTH, 1))
        assertEquals("/system/bin/svc bluetooth disable", said(PhoneSwitch.BLUETOOTH, 0, sdk = 32))
        assertEquals("the user's own exceptions still come through", "/system/bin/cmd notification set_dnd priority", said(PhoneSwitch.DO_NOT_DISTURB, 1))
        assertEquals("/system/bin/cmd notification set_dnd off", said(PhoneSwitch.DO_NOT_DISTURB, 0))
        assertEquals("/system/bin/cmd audio set-ringer-mode NORMAL", said(PhoneSwitch.RINGER, AudioManager.RINGER_MODE_NORMAL))
        assertEquals("/system/bin/cmd audio set-ringer-mode VIBRATE", said(PhoneSwitch.RINGER, AudioManager.RINGER_MODE_VIBRATE))
        assertEquals("/system/bin/cmd connectivity airplane-mode enable", said(PhoneSwitch.AIRPLANE, 1))
    }

    @Test
    fun anythingElseIsNothing() {
        for (switch in PhoneSwitch.entries) assertNull(switch.name, switch.command(7, 37))
        assertNull(PhoneSwitch.of(0))
        assertEquals(PhoneSwitch.entries.toList(), PhoneSwitch.entries.map { PhoneSwitch.of(it.id) })
    }
}
