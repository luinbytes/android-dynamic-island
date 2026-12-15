package dev.luinbytes.dynamicisland.sources.media

import android.media.AudioDeviceInfo
import dev.luinbytes.dynamicisland.core.IslandGlyph

/** Where sound goes, as far as the music card tells it apart. */
internal enum class OutputKind {
    /** The phone's own speaker or earpiece. Nothing extra is said about it. */
    PHONE,
    HEADPHONES,
    SPEAKER,

    /** A screen, a dock or a line out: something outside the phone that has no better word. */
    EXTERNAL,

    /** The player plays on another device and the phone only steers it. */
    CAST,
}

/**
 * One output. [name] is what its owner called it, or a plain word such as "Headphones" where it
 * has no name of its own. Null where there is nothing true to say. It is shown, never logged.
 */
internal data class OutputRoute(val kind: OutputKind, val name: String?) {
    companion object {
        val Phone = OutputRoute(OutputKind.PHONE, null)

        /** One word for every kind of playback on another device. Which device, Android does not tell. */
        val Casting = OutputRoute(OutputKind.CAST, "Casting")
    }
}

/**
 * The naming rules for audio outputs, in one place, so the pop up for a pair of headphones and
 * the music card use the same words. No platform calls: types are the plain numbers of
 * [AudioDeviceInfo].
 */
internal object MediaRoute {
    const val HEADPHONES = "Headphones"
    const val BLUETOOTH = "Bluetooth audio"
    const val HEARING_AID = "Hearing aids"

    private val SPEAKER_WORDS = listOf("speaker", "soundbar", "sound bar")

    // Named by number where the constant is newer than the oldest Android this runs on.
    private const val TYPE_HEARING_AID = 23
    private const val TYPE_BLE_HEADSET = 26
    private const val TYPE_BLE_SPEAKER = 27
    private const val TYPE_HDMI_EARC = 29
    private const val TYPE_DOCK_ANALOG = 31

    private enum class Family { PHONE, WIRED, WIRELESS, HEARING, EXTERNAL }

    private fun family(type: Int): Family = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET -> Family.WIRED
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        TYPE_BLE_HEADSET,
        TYPE_BLE_SPEAKER -> Family.WIRELESS
        TYPE_HEARING_AID -> Family.HEARING
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        TYPE_HDMI_EARC,
        AudioDeviceInfo.TYPE_DOCK,
        TYPE_DOCK_ANALOG,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
        AudioDeviceInfo.TYPE_AUX_LINE -> Family.EXTERNAL
        // The phone's own speaker and earpiece, and anything this does not know.
        else -> Family.PHONE
    }

    /**
     * What an output of [type] is called.
     *
     * @param productName what the device reports as its name
     * @param model the phone's own model. A plain headphone jack has no name of its own and
     * reports this instead, so a name equal to it counts as no name.
     */
    fun describeOutput(type: Int, productName: String?, model: String): OutputRoute {
        val family = family(type)
        if (family == Family.PHONE) return OutputRoute.Phone
        val product = productName?.trim().orEmpty()
        val unnamed = product.isEmpty() || product.equals(model, ignoreCase = true)
        val name = when {
            !unnamed -> product
            family == Family.WIRED -> HEADPHONES
            family == Family.WIRELESS -> BLUETOOTH
            family == Family.HEARING -> HEARING_AID
            else -> null
        }
        if (family == Family.EXTERNAL) return OutputRoute(OutputKind.EXTERNAL, name)
        val speaker = type == TYPE_BLE_SPEAKER || (name != null && SPEAKER_WORDS.any { name.contains(it, ignoreCase = true) })
        return OutputRoute(if (speaker) OutputKind.SPEAKER else OutputKind.HEADPHONES, name)
    }

    /**
     * The output to show on Android 12 and older, which cannot be asked where sound really goes,
     * from everything that is connected. With exactly one thing outside the phone it is that
     * thing. With two or more, nothing says which one plays, so the kind is a guess by priority
     * and the name is left out: the name of headphones that lie silent in a pocket would be a
     * false statement on screen.
     */
    fun pickLegacy(devices: List<OutputRoute>): OutputRoute {
        val outside = devices.filter { it.kind != OutputKind.PHONE }.distinct()
        return when (outside.size) {
            0 -> OutputRoute.Phone
            1 -> outside[0]
            else -> OutputRoute(
                listOf(OutputKind.HEADPHONES, OutputKind.SPEAKER, OutputKind.EXTERNAL).first { kind -> outside.any { it.kind == kind } },
                null,
            )
        }
    }

    /** The drawing on the sound output button. */
    fun glyph(kind: OutputKind): IslandGlyph = when (kind) {
        OutputKind.PHONE -> IslandGlyph.PHONE_SPEAKER
        OutputKind.HEADPHONES -> IslandGlyph.HEADPHONES
        OutputKind.SPEAKER, OutputKind.EXTERNAL -> IslandGlyph.SPEAKER
        OutputKind.CAST -> IslandGlyph.CAST
    }
}
