package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandGlance.Controls
import dev.luinbytes.dynamicisland.core.IslandGlance.Panel
import dev.luinbytes.dynamicisland.core.IslandGlance.Row
import dev.luinbytes.dynamicisland.core.IslandGlance.Slider
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandToggle
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.sources.device.FocusSession
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import kotlin.math.abs

/** What Android says of the Wi-Fi around. Who may read a network's name is Android's rule for location. */
internal sealed interface WifiNames {
    /** Island may not use the location, so no network has a name. */
    data object NotAllowed : WifiNames

    /** Island may, but the phone's location is switched off. */
    data object LocationOff : WifiNames

    /**
     * @param connected the network the phone is on, or null when it is on none or did not say
     * @param saved the names the phone has a password for, in reach or not
     */
    data class Known(val connected: String?, val nearby: List<NearbyNetwork>, val saved: Set<String>) : WifiNames
}

/** [strength] as Android gives it, in dBm. */
internal data class NearbyNetwork(val name: String, val strength: Int, val open: Boolean)

internal data class PairedDevice(val name: String, val connected: Boolean, val audio: Boolean, val percent: Int? = null)

/**
 * The controls behind a hold on each switch of the status card, from what the phone last
 * reported. Airplane mode has none: a hold on it goes straight to Settings.
 */
internal object StatusPanels {
    const val MEDIA = "media"
    const val RING = "ring"
    const val ALARM = "alarm"

    const val FOR_AN_HOUR = "dnd:hour"
    const val UNTIL_OFF = "dnd:off"
    const val UNTIL_ALARM = "dnd:alarm"

    const val HOUR_MS = 60L * 60L * 1_000L
    private const val MINUTE_MS = 60L * 1_000L

    /** With these and its title a panel is no taller than the three volumes are. */
    const val MAX_ROWS = 4

    private fun settings(id: String) = IslandAction("$id:settings", "Settings", needsUnlock = true)

    fun torch(device: DeviceSignalSnapshot): Panel {
        val max = device.torchMaxLevel
        val on = device.torchEnabled == true
        val level = IslandLevel(device.torchLevel ?: if (on) max else 0, max)
        return Panel(
            StatusCard.TORCH,
            "Torch",
            when {
                device.torchEnabled == null -> Controls.Rows(hint = "The torch can't be used right now")
                max <= 1 -> Controls.Rows(hint = "This phone can't dim its torch")
                else -> Controls.Sliders(listOf(Slider(StatusCard.TORCH, "Brightness", level, min = 1, glyph = IslandGlyph.FLASHLIGHT)))
            },
            value = if (device.torchEnabled == null || max <= 1) null else if (on) IslandCards.levelPercentLabel(level) else "Off",
        )
    }

    fun wifi(bar: BarFacts, names: WifiNames): Panel {
        val standing = Row(IslandGlyph.WIFI, "Wi-Fi", if (bar.wifi != null) "Connected" else "Not connected", current = bar.wifi != null)
        val networks = (names as? WifiNames.Known)?.let(::networks).orEmpty()
        val controls = when {
            bar.wifiOn == false -> Controls.Rows(hint = "Wi-Fi is off")
            networks.isNotEmpty() -> Controls.Rows(networks)
            else -> Controls.Rows(
                listOf(standing),
                when (names) {
                    WifiNames.NotAllowed -> "Allow Location to see network names"
                    WifiNames.LocationOff -> "Turn on Location to see network names"
                    is WifiNames.Known -> "Android names no networks right now"
                },
            )
        }
        return Panel(StatusCard.WIFI, "Wi-Fi", controls, settings = settings(StatusCard.WIFI), needsUnlock = true)
    }

    /** The network in use, then the saved ones and then the rest, the strongest first. A name with several access points is one row. */
    private fun networks(known: WifiNames.Known): List<Row> {
        val seen = known.nearby.filter { it.name.isNotBlank() }.sortedByDescending(NearbyNetwork::strength).distinctBy(NearbyNetwork::name)
        val others = seen.filter { it.name != known.connected }.sortedByDescending { it.name in known.saved }
        return listOfNotNull(known.connected?.let { Row(IslandGlyph.WIFI, it, "Connected", current = true) })
            .plus(others.map { Row(IslandGlyph.WIFI, it.name, if (it.name in known.saved) "Saved" else if (it.open) "Open" else "Secured") })
            .take(MAX_ROWS)
    }

    /** @param devices null while Island may not see them */
    fun bluetooth(bar: BarFacts, devices: List<PairedDevice>?): Panel {
        val ordered = devices.orEmpty().sortedWith(compareByDescending(PairedDevice::connected).thenBy(String.CASE_INSENSITIVE_ORDER, PairedDevice::name))
        val shown = if (ordered.size > MAX_ROWS) ordered.take(MAX_ROWS - 1) else ordered
        val controls = when {
            bar.bluetoothOn == false -> Controls.Rows(hint = "Bluetooth is off")
            devices == null -> Controls.Rows(hint = "Allow Nearby devices to see yours")
            devices.isEmpty() -> Controls.Rows(hint = "No paired devices")
            else -> Controls.Rows(shown.map(::row), hint = "${ordered.size - shown.size} more in Settings".takeIf { shown.size < ordered.size })
        }
        return Panel(StatusCard.BLUETOOTH, "Bluetooth", controls, settings = settings(StatusCard.BLUETOOTH), needsUnlock = true)
    }

    private fun row(device: PairedDevice) = Row(
        if (device.audio) IslandGlyph.HEADPHONES else IslandGlyph.BLUETOOTH,
        device.name,
        if (!device.connected) "Paired" else listOfNotNull("Connected", device.percent?.let { "$it%" }).joinToString(" \u00B7 "),
        current = device.connected,
    )

    /**
     * @param session the Do Not Disturb Island turned on and turns off again, while it runs
     * @param timed whether Island may do that. Android has no command for a timed one.
     * @param alarmAt when the next alarm rings, if that is soon enough to wait for
     */
    fun doNotDisturb(on: Boolean, session: FocusSession?, timed: Boolean, alarmAt: Long?): Panel {
        val forAlarm = session != null && session.endsAtMillis == alarmAt
        val forHour = session != null && !forAlarm && abs(session.endsAtMillis - session.startedAtMillis - HOUR_MS) < MINUTE_MS
        fun choice(id: String, label: String, chosen: Boolean) = IslandAction(id, label, toggle = IslandToggle(chosen))
        return Panel(
            StatusCard.DO_NOT_DISTURB,
            "Do Not Disturb",
            Controls.Choices(
                listOfNotNull(
                    choice(FOR_AN_HOUR, "1 hour", forHour).takeIf { timed },
                    choice(UNTIL_OFF, "Until I turn it off", on && session == null),
                    choice(UNTIL_ALARM, "Until alarm", forAlarm).takeIf { timed && alarmAt != null },
                ),
            ),
            settings = settings(StatusCard.DO_NOT_DISTURB),
        )
    }

    fun sound(volumes: List<Slider>) = Panel(StatusCard.SOUND, "Sound", Controls.Sliders(volumes))
}
