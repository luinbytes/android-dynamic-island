package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandGlance.Line
import dev.luinbytes.dynamicisland.core.IslandGlance.LineKind
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandToggle
import dev.luinbytes.dynamicisland.sources.device.fullIn
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.BarRinger

/**
 * What the status card says and which switches it has, from what the phone last reported. A
 * switch never shows what was asked for, only what is.
 */
internal object StatusCard {
    const val WIFI = "wifi"
    const val BLUETOOTH = "bluetooth"
    const val DO_NOT_DISTURB = "dnd"
    const val SOUND = "sound"
    const val TORCH = "torch"
    const val AIRPLANE = "airplane"

    /**
     * @param alarm when the next alarm rings, as the phone writes it
     * @param waiting the switches that were pressed and that Android has not answered yet
     * @param panel the open controls of one of the switches, see [StatusPanels]
     */
    fun of(
        bar: BarFacts,
        device: DeviceSignalSnapshot,
        headphones: Int?,
        alarm: String?,
        waiting: Set<String> = emptySet(),
        panel: IslandGlance.Panel? = null,
    ) = IslandGlance.Status(
        alarm = alarm,
        lines = listOfNotNull(battery(bar, device), connection(bar), headphones?.let { Line(LineKind.HEADPHONES, "Headphones", "$it%") }),
        switches = switches(bar, device, waiting),
        bar = bar,
        panel = panel,
    )

    private fun battery(bar: BarFacts, device: DeviceSignalSnapshot): Line? = bar.battery?.let { battery ->
        Line(
            LineKind.BATTERY,
            "Battery ${battery.percent}%",
            when {
                battery.charging && (device.batteryFull == true || battery.percent >= 100) -> "Fully charged"
                battery.charging -> fullIn(device.chargeTimeRemainingMs) ?: "Charging"
                (device.plugType ?: 0) != 0 -> "Not charging"
                battery.saver -> "Battery Saver"
                else -> null
            },
        )
    }

    private fun connection(bar: BarFacts): Line {
        val noWifi = when (bar.wifiOn) {
            true -> "Wi-Fi not connected"
            false -> "Wi-Fi off"
            null -> null
        }
        return when {
            bar.wifi != null -> Line(
                LineKind.WIFI,
                "Wi-Fi",
                when {
                    !bar.wifiOnline -> "No internet"
                    bar.airplane -> "Airplane mode"
                    else -> "Connected"
                },
            )
            bar.airplane -> Line(LineKind.AIRPLANE, "Airplane mode", noWifi)
            bar.noService -> Line(LineKind.MOBILE, "No service", noWifi)
            bar.signal != null || bar.network.isNotEmpty() -> Line(
                LineKind.MOBILE,
                "${bar.network} ${bar.carrier.ifEmpty { "mobile data" }}".trim().replaceFirstChar(Char::uppercase),
                if (bar.roaming) "Roaming" else noWifi,
            )
            else -> Line(LineKind.WIFI, "No connection", noWifi)
        }
    }

    private fun switches(bar: BarFacts, device: DeviceSignalSnapshot, waiting: Set<String>): List<IslandAction> {
        fun switch(id: String, label: String, glyph: IslandGlyph, toggle: IslandToggle, enabled: Boolean = true, needsUnlock: Boolean = false) =
            IslandAction(id, label, glyph, enabled = enabled && id !in waiting, needsUnlock = needsUnlock, toggle = toggle)
        // Do Not Disturb holds the ringer silent, and an app that then sets it ends Do Not Disturb.
        val sound = when {
            bar.doNotDisturb -> IslandToggle(false, "Held by Do Not Disturb")
            bar.ringer == BarRinger.NORMAL -> IslandToggle(false, "Ring")
            bar.ringer == BarRinger.VIBRATE -> IslandToggle(true, "Vibrate")
            else -> IslandToggle(true, "Silent")
        }
        return listOf(
            switch(WIFI, "Wi-Fi", IslandGlyph.WIFI, IslandToggle(bar.wifiOn == true), enabled = bar.wifiOn != null, needsUnlock = true),
            switch(BLUETOOTH, "Bluetooth", IslandGlyph.BLUETOOTH, IslandToggle(bar.bluetoothOn == true), enabled = bar.bluetoothOn != null, needsUnlock = true),
            switch(DO_NOT_DISTURB, "Do Not Disturb", IslandGlyph.DO_NOT_DISTURB, IslandToggle(bar.doNotDisturb)),
            switch(
                SOUND,
                "Sound",
                when (bar.ringer) {
                    BarRinger.NORMAL -> IslandGlyph.BELL
                    BarRinger.VIBRATE -> IslandGlyph.VIBRATE
                    BarRinger.SILENT -> IslandGlyph.BELL_OFF
                },
                sound,
                enabled = !bar.doNotDisturb,
            ),
            // Unavailable without a flash, and while a camera has it.
            switch(TORCH, "Flashlight", IslandGlyph.FLASHLIGHT, IslandToggle(device.torchEnabled == true), enabled = device.torchEnabled != null),
            switch(AIRPLANE, "Airplane mode", IslandGlyph.AIRPLANE, IslandToggle(bar.airplane), needsUnlock = true),
        )
    }
}
