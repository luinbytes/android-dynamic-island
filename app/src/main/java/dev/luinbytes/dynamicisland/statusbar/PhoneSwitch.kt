package dev.luinbytes.dynamicisland.statusbar

import android.media.AudioManager

/**
 * The phone's switches an app may not press, and the one shell command behind each. [id] is all
 * that crosses to [StatusBarControlService], so nothing else can ever be run there. Append only.
 */
internal enum class PhoneSwitch(val id: Int) {
    WIFI(1),
    BLUETOOTH(2),
    DO_NOT_DISTURB(3),

    /** The value is one of `AudioManager.RINGER_MODE_*`. */
    RINGER(4),
    AIRPLANE(5),
    ;

    /** The command for [value], which is 1 for on and 0 for off but for [RINGER]. Null for a value there is no command for. */
    fun command(value: Int, sdk: Int): List<String>? {
        if (this != RINGER && value != ON && value != OFF) return null
        val on = value == ON
        return when (this) {
            WIFI -> listOf(CMD, "wifi", "set-wifi-enabled", if (on) "enabled" else "disabled")
            // Android 13 moved Bluetooth into a module with a command of its own.
            BLUETOOTH ->
                if (sdk >= 33) listOf(CMD, "bluetooth_manager", if (on) "enable" else "disable")
                else listOf("/system/bin/svc", "bluetooth", if (on) "enable" else "disable")
            // "on" would be total silence. "priority" lets through whoever the user lets through, as the tile does.
            DO_NOT_DISTURB -> listOf(CMD, "notification", "set_dnd", if (on) "priority" else "off")
            RINGER -> when (value) {
                AudioManager.RINGER_MODE_NORMAL -> listOf(CMD, "audio", "set-ringer-mode", "NORMAL")
                AudioManager.RINGER_MODE_VIBRATE -> listOf(CMD, "audio", "set-ringer-mode", "VIBRATE")
                else -> null
            }
            AIRPLANE -> listOf(CMD, "connectivity", "airplane-mode", if (on) "enable" else "disable")
        }
    }

    companion object {
        const val OFF = 0
        const val ON = 1
        private const val CMD = "/system/bin/cmd"

        fun of(id: Int): PhoneSwitch? = entries.firstOrNull { it.id == id }
    }
}
