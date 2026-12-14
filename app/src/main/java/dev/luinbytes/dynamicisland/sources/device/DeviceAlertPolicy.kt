package dev.luinbytes.dynamicisland.sources.device

import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandPalette

internal enum class RingerMode { SILENT, VIBRATE, RING }

internal enum class AudioOutputKind { HEADPHONES, SPEAKER }

/** One read of the device. A null field means the system did not say; it is then left alone. */
internal data class DeviceReading(
    val batteryPercent: Int? = null,
    /** External power is connected, whether or not the battery is taking charge. */
    val powered: Boolean? = null,
    val batteryFull: Boolean? = null,
    val ringer: RingerMode? = null,
    val doNotDisturb: Boolean? = null,
)

/** Which kinds of pop up the user has left on. State is tracked either way. */
internal data class DeviceAlertToggles(
    val charging: Boolean = true,
    val battery: Boolean = true,
    val ringer: Boolean = true,
    val focus: Boolean = true,
    val audio: Boolean = true,
)

/** A banner to show, in plain values so it can be checked without a device. */
internal data class DeviceAlertSpec(
    /** Stable per kind, so a newer banner of the same kind replaces the older one. */
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val label: String? = null,
    val glyph: IslandGlyph,
    val accent: Int,
    val haptic: IslandHaptic = IslandHaptic.LIGHT,
    val durationMillis: Long = 3_000L,
)

/**
 * Decides which device changes deserve a banner. It only ever reacts to a change from one known
 * value to another, so the state found at start-up, or a value the system briefly withholds,
 * never produces one. No Android types: the caller feeds readings and a monotonic clock.
 */
internal class DeviceAlertPolicy {
    private var percent: Int? = null
    private var powered: Boolean? = null
    private var ringer: RingerMode? = null
    private var doNotDisturb: Boolean? = null
    private var doNotDisturbChangedAt: Long? = null

    /** Whether "Fully charged" was already said, or was already true, since power was connected. */
    private var fullAnnounced = false
    private val lowArmed = HashMap<Int, Boolean>()
    private var lastAudio: AudioEvent? = null

    private data class AudioEvent(val name: String, val connected: Boolean, val atMs: Long)

    fun onReading(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): List<DeviceAlertSpec> {
        val alerts = ArrayList<DeviceAlertSpec>(2)
        power(reading, toggles)?.let(alerts::add)
        lowBattery(reading, toggles)?.let(alerts::add)
        // Read before the ringer: Do Not Disturb drags the ringer mode along with it.
        focus(reading, toggles, nowMs)?.let(alerts::add)
        ringer(reading, toggles, nowMs)?.let(alerts::add)
        return alerts
    }

    /**
     * One physical headset shows up as several system devices (media, calls, low energy), so a
     * repeat of the same name and direction within [AUDIO_DEBOUNCE_MS] is the same event.
     */
    fun onAudioOutput(
        name: String,
        kind: AudioOutputKind,
        connected: Boolean,
        toggles: DeviceAlertToggles,
        nowMs: Long,
    ): DeviceAlertSpec? {
        val previous = lastAudio
        val repeat = previous != null &&
            previous.name == name &&
            previous.connected == connected &&
            nowMs - previous.atMs in 0L..AUDIO_DEBOUNCE_MS
        lastAudio = AudioEvent(name, connected, nowMs)
        if (repeat || !toggles.audio) {
            return suppressed(ID_AUDIO, if (repeat) "same device reported again" else "audio alerts are off")
        }
        return DeviceAlertSpec(
            id = ID_AUDIO,
            title = name,
            subtitle = if (connected) "Connected" else "Disconnected",
            glyph = if (kind == AudioOutputKind.SPEAKER) IslandGlyph.SPEAKER else IslandGlyph.HEADPHONES,
            accent = IslandPalette.INFO,
        )
    }

    private fun power(reading: DeviceReading, toggles: DeviceAlertToggles): DeviceAlertSpec? {
        val now = reading.powered ?: return null
        val before = powered
        powered = now
        val level = reading.batteryPercent ?: percent
        val full = now && (reading.batteryFull == true || (level != null && level >= 100))

        if (before == null) {
            fullAnnounced = full
            return null
        }
        if (!now) {
            fullAnnounced = false
            return null
        }
        val justConnected = !before
        return when {
            full && !fullAnnounced -> {
                fullAnnounced = true
                if (!toggles.charging) return suppressed(ID_POWER, "charging alerts are off")
                DeviceAlertSpec(
                    id = ID_POWER,
                    title = "Fully charged",
                    label = level?.let { "$it%" },
                    glyph = IslandGlyph.BATTERY_FULL,
                    accent = IslandPalette.CHARGE,
                )
            }
            justConnected && toggles.charging -> DeviceAlertSpec(
                id = ID_POWER,
                title = "Charging",
                label = level?.let { "$it%" },
                glyph = IslandGlyph.BOLT,
                accent = IslandPalette.CHARGE,
            )
            justConnected -> suppressed(ID_POWER, "charging alerts are off")
            else -> null
        }
    }

    private fun lowBattery(reading: DeviceReading, toggles: DeviceAlertToggles): DeviceAlertSpec? {
        val now = reading.batteryPercent ?: return null
        val first = percent == null
        percent = now
        var crossed: Int? = null
        for (threshold in LOW_THRESHOLDS) {
            when {
                now > threshold -> lowArmed[threshold] = true
                first -> lowArmed[threshold] = false
                // On power the level is the charger's business; stay armed for when it is pulled.
                lowArmed[threshold] == true && powered == false -> {
                    lowArmed[threshold] = false
                    // The lowest threshold crossed in one step is the one worth saying.
                    crossed = threshold
                }
            }
        }
        val threshold = crossed ?: return null
        if (!toggles.battery) return suppressed(ID_BATTERY, "battery alerts are off, crossed $threshold")
        return DeviceAlertSpec(
            id = ID_BATTERY,
            title = "Low battery",
            subtitle = "$now% remaining",
            glyph = IslandGlyph.BATTERY_LOW,
            accent = if (threshold <= CRITICAL_THRESHOLD) IslandPalette.DANGER else IslandPalette.WARNING,
            haptic = IslandHaptic.ALERT,
            durationMillis = 4_000L,
        )
    }

    private fun focus(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): DeviceAlertSpec? {
        val now = reading.doNotDisturb ?: return null
        val before = doNotDisturb
        doNotDisturb = now
        if (before == null || before == now) return null
        doNotDisturbChangedAt = nowMs
        if (!toggles.focus) return suppressed(ID_FOCUS, "focus alerts are off")
        return DeviceAlertSpec(
            id = ID_FOCUS,
            title = "Do Not Disturb",
            subtitle = if (now) "On" else "Off",
            glyph = IslandGlyph.MOON,
            accent = IslandPalette.FOCUS,
        )
    }

    private fun ringer(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): DeviceAlertSpec? {
        val now = reading.ringer ?: return null
        val before = ringer
        ringer = now
        if (before == null || before == now) return null
        if (!toggles.ringer) return suppressed(ID_RINGER, "ringer alerts are off")
        // Android reports the ringer as silent for as long as Do Not Disturb is on, and flips it
        // back when it ends. That is the same event as the Do Not Disturb banner, not a second one.
        val focusChangedAt = doNotDisturbChangedAt
        if (focusChangedAt != null && nowMs - focusChangedAt in 0L..FOCUS_ECHO_MS) {
            return suppressed(ID_RINGER, "echo of Do Not Disturb changing")
        }
        return when (now) {
            RingerMode.SILENT -> DeviceAlertSpec(ID_RINGER, "Silent", glyph = IslandGlyph.BELL_OFF, accent = IslandPalette.DANGER)
            RingerMode.VIBRATE -> DeviceAlertSpec(ID_RINGER, "Vibrate", glyph = IslandGlyph.VIBRATE, accent = IslandPalette.WARNING)
            RingerMode.RING -> DeviceAlertSpec(ID_RINGER, "Ring", glyph = IslandGlyph.BELL, accent = IslandPalette.WHITE)
        }
    }

    private fun suppressed(id: String, why: String): DeviceAlertSpec? {
        IslandLog.log("device", "alert suppressed $id: $why")
        return null
    }

    companion object {
        const val ID_POWER = "system-alert:power"
        const val ID_BATTERY = "system-alert:battery"
        const val ID_RINGER = "system-alert:ringer"
        const val ID_FOCUS = "system-alert:focus"
        const val ID_AUDIO = "system-alert:audio"
        const val AUDIO_DEBOUNCE_MS = 1_000L

        private const val FOCUS_ECHO_MS = 1_000L
        private const val CRITICAL_THRESHOLD = 10

        /** Highest first, so the last one matched in a single drop is the most severe. */
        private val LOW_THRESHOLDS = intArrayOf(20, CRITICAL_THRESHOLD)
    }
}
