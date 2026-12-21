package dev.luinbytes.dynamicisland.sources.device

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandTemplate

internal enum class RingerMode { SILENT, VIBRATE, RING }

/**
 * How much Android lets through. It is all the system tells another app: the same four values
 * whether Do Not Disturb, Bedtime, Driving or any other mode set them, and never which one.
 */
internal enum class FocusLevel { OFF, PRIORITY, ALARMS, NONE }

internal enum class AudioOutputKind { HEADPHONES, SPEAKER }

/** One read of the device. A null field means the system did not say; it is then left alone. */
internal data class DeviceReading(
    val batteryPercent: Int? = null,
    /** External power is connected, whether or not the battery is taking charge. */
    val powered: Boolean? = null,
    val batteryFull: Boolean? = null,
    val ringer: RingerMode? = null,
    val focus: FocusLevel? = null,
    /** The battery reports that it is taking charge, or is full. False while it only holds. */
    val charging: Boolean? = null,
    val airplaneMode: Boolean? = null,
    val powerSave: Boolean? = null,
    /** The switch only: fully on or fully off. Null while it is turning, or when not watched. */
    val wifiOn: Boolean? = null,
    val bluetoothOn: Boolean? = null,
)

/** Which kinds of pop up the user has left on. State is tracked either way. */
internal data class DeviceAlertToggles(
    val charging: Boolean = true,
    val battery: Boolean = true,
    val ringer: Boolean = true,
    val focus: Boolean = true,
    val audio: Boolean = true,
    val airplane: Boolean = true,
    val batterySaver: Boolean = true,
    /** Wi-Fi and Bluetooth switches. The weakest of the lot, so it is off unless asked for. */
    val connectivity: Boolean = false,
)

/** A banner to show, in plain values so it can be checked without a device. */
internal data class DeviceAlertSpec(
    /** Stable per kind, so a newer banner of the same kind replaces the older one. */
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val label: String? = null,
    /** A headset's battery, from 0 to 100, drawn as a ring with its number where [label] would be. */
    val battery: Int? = null,
    val glyph: IslandGlyph,
    val accent: Int,
    val haptic: IslandHaptic = IslandHaptic.LIGHT,
    val durationMillis: Long = 3_000L,
)

/**
 * The pop up for this banner, exactly as the Island shows it. One with a [DeviceAlertSpec.battery]
 * can be pulled open: the ring then takes the row under the camera, and the camera row says the
 * headset is connected.
 */
internal fun DeviceAlertSpec.toAlert(): IslandAlert {
    val content = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(glyph),
        accent = accent,
        title = title,
        subtitle = subtitle,
        accessory = battery?.let { IslandAccessory.Battery(it) }
            ?: label?.let { IslandAccessory.Label(it) }
            ?: IslandAccessory.None,
    )
    return IslandAlert(
        id = id,
        content = content,
        durationMillis = durationMillis,
        haptic = haptic,
        detail = if (battery != null) content.copy(subtitle = DeviceAlertPolicy.CONNECTED) else null,
    )
}

/**
 * "Full in 43 min" or "Full in 1 hr 12 min" from Android's own estimate, minutes rounded up.
 * Null when there is no estimate or it is under a minute: then the line is simply not there.
 */
internal fun fullIn(remainingMs: Long?): String? {
    if (remainingMs == null || remainingMs < 60_000L) return null
    val minutes = (remainingMs + 59_999L) / 60_000L
    val hours = minutes / 60L
    val rest = minutes % 60L
    return when {
        hours == 0L -> "Full in $rest min"
        rest == 0L -> "Full in $hours hr"
        else -> "Full in $hours hr $rest min"
    }
}

/**
 * The card for "Keep charging visible". The percentage is said once, beside the camera; the line
 * under the name is the time left, when Android can estimate it and the battery is taking charge.
 *
 * @param charging false when power is connected but the battery only holds (a charge limit,
 * adaptive charging, too hot). Unknown counts as charging: the plug is the better witness.
 * @param wireless true on a charging pad, which the header says after the name
 */
internal fun chargingContent(
    percent: Int?,
    full: Boolean,
    charging: Boolean?,
    wireless: Boolean,
    remainingMs: Long?,
): IslandContent {
    val done = full || percent == 100
    val holding = !done && charging == false
    val label = percent?.let { "$it%" }
    return IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.BOLT),
        accent = if (holding) IslandPalette.WHITE else IslandPalette.CHARGE,
        title = when {
            done -> "Fully charged"
            holding -> "Not charging"
            else -> "Charging"
        },
        subtitle = if (done || holding) null else fullIn(remainingMs),
        accessory = label?.let { IslandAccessory.Label(it) } ?: IslandAccessory.Glyph(IslandGlyph.BOLT),
        progress = percent?.let { IslandProgress.Fraction(it / 100f) },
        details = if (wireless) IslandDetails(headerText = "Wireless") else null,
    )
}

/**
 * Decides which device changes deserve a banner. It only ever reacts to a change from one known
 * value to another, so the state found at start-up, or a value the system briefly withholds,
 * never produces one. No Android types: the caller feeds readings and a monotonic clock.
 *
 * @param modesEra true on Android 15 and newer, where Bedtime, Driving and other modes share
 * the switch that used to be Do Not Disturb alone. The pop up then says "Modes" for the plain
 * on and off, as the phone's own settings do, because which mode it was is not something
 * Android tells another app. "Alarms only" and "Total silence" are Do Not Disturb's own two
 * levels on every version, and are named so.
 */
internal class DeviceAlertPolicy(private val modesEra: Boolean = false) {
    private var percent: Int? = null
    private var powered: Boolean? = null
    private var charging: Boolean? = null
    private var ringer: RingerMode? = null
    private var focus: FocusLevel? = null
    private var focusChangedAt: Long? = null

    /** When Island itself last asked Android to switch Do Not Disturb. See [islandSwitchesFocus]. */
    private var ownFocusAt: Long? = null
    private var airplane: Boolean? = null
    private var airplaneChangedAt: Long? = null
    private var saver: Boolean? = null
    private var wifi: Boolean? = null
    private var bluetooth: Boolean? = null

    /** When external power was last connected or pulled. Battery Saver follows it by itself. */
    private var poweredChangedAt: Long? = null
    private var lowBatteryAt: Long? = null

    /** Whether a pop up about the cable, or about a low battery, was raised and not yet taken back. */
    private var powerSaid = false
    private var lowSaid = false

    /** When a Battery Saver banner was last raised, and when one that said "On" was. */
    private var saverAlertAt: Long? = null
    private var saverOnAlertAt: Long? = null

    /** Set while power is connected and the battery has not yet said whether it takes charge. */
    private var connectPendingAt: Long? = null

    /** Whether "Fully charged" was already said, or was already true, since power was connected. */
    private var fullAnnounced = false
    private val lowArmed = HashMap<Int, Boolean>()
    private var lastAudio: AudioEvent? = null

    /** The headset that last connected under a name of its own, and when. Gone when it leaves. */
    private var lastConnect: Connect? = null

    /**
     * A battery level that arrived before the headset it belongs to was announced. Memory only,
     * and only for [BATTERY_WINDOW_MS]: see [expireAccessory].
     */
    private var earlyBattery: BatteryReport? = null
    private val withdrawnNow = ArrayList<String>(1)

    private data class AudioEvent(val name: String, val connected: Boolean, val atMs: Long)

    private data class Connect(val name: String, val glyph: IslandGlyph, val atMs: Long)

    private data class BatteryReport(val name: String, val percent: Int, val atMs: Long)

    /**
     * Banners the last [onReading] takes back, by ID: one that was right when raised and that a
     * later reading showed to be the echo of something else. The caller ends them, showing or queued.
     */
    val withdrawn: List<String> get() = withdrawnNow

    /**
     * True from the moment power is connected until the battery says it is charging, or
     * [onSettle] gives up waiting. The caller calls [onSettle] [SETTLE_MS] after it turned true.
     */
    val awaitingSettle: Boolean get() = connectPendingAt != null

    fun onReading(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): List<DeviceAlertSpec> {
        withdrawnNow.clear()
        val alerts = ArrayList<DeviceAlertSpec>(2)
        power(reading, toggles, nowMs)?.let(alerts::add)
        lowBattery(reading, toggles, nowMs)?.let(alerts::add)
        // Read before the ringer: Do Not Disturb drags the ringer mode along with it.
        focus(reading, toggles, nowMs)?.let(alerts::add)
        ringer(reading, toggles, nowMs)?.let(alerts::add)
        // Read before the radios: airplane mode drags them along with it.
        airplane(reading, toggles, nowMs)?.let(alerts::add)
        saver(reading, toggles, nowMs)?.let(alerts::add)
        connectivity(reading, toggles, nowMs)?.let(alerts::add)
        return alerts
    }

    /**
     * Power was connected [SETTLE_MS] ago and the battery never said it was charging: the phone
     * is holding its charge, so the banner says that instead of claiming to charge. Says nothing
     * when the wait is already over, so it is safe to call late or twice.
     */
    fun onSettle(toggles: DeviceAlertToggles, nowMs: Long): DeviceAlertSpec? {
        val since = connectPendingAt ?: return null
        connectPendingAt = null
        if (powered != true) return null
        if (!toggles.charging) return suppressed(ID_POWER, "charging alerts are off")
        IslandLog.log("device", "power settled after ${nowMs - since} ms charging=$charging")
        // No status at all is not a reason to say "Not charging": the plug is in.
        powerSaid = true
        return if (charging == false) notCharging(percent) else chargingSpec(percent)
    }

    /**
     * Island is about to turn on or off a Do Not Disturb of its own (see [FocusSession]). The
     * change Android reports next is that request coming true, not news: turning on says
     * nothing, because the countdown in the pill says it, and turning off is named "Do Not
     * Disturb", also on Android 15 and newer, where Island cannot tell a mode from it otherwise.
     */
    fun islandSwitchesFocus(nowMs: Long) {
        ownFocusAt = nowMs
    }

    /**
     * The Wi-Fi and Bluetooth switches are no longer watched. What they last said is dropped, so
     * the state found when the watch comes back is a starting point and not a change.
     */
    fun forgetConnectivity() {
        wifi = null
        bluetooth = null
    }

    /**
     * True while the name of a paired device is held, for telling an echo from an event and for
     * matching a battery level to its headset. The caller then calls [expireAccessory] once
     * [BATTERY_WINDOW_MS] has passed, so no name outlives the moment it was needed for.
     */
    val holdsAccessory: Boolean get() = lastAudio != null || lastConnect != null || earlyBattery != null

    /**
     * Drops every device name that is older than the window it was kept for. Safe to call at
     * any time and as often as wanted.
     *
     * @param popUpShowing true while the headphone pop up ([ID_AUDIO]) is on the Island or
     * waiting its turn. The headset it names is then kept past the window, so a new level can
     * still update it, and goes as soon as the pop up does. The name is on screen anyway.
     */
    fun expireAccessory(nowMs: Long, popUpShowing: Boolean = false) {
        if (earlyBattery?.atMs.within(nowMs, BATTERY_WINDOW_MS) == false) earlyBattery = null
        if (!popUpShowing && lastConnect?.atMs.within(nowMs, BATTERY_WINDOW_MS) == false) lastConnect = null
        if (lastAudio?.atMs.within(nowMs, BATTERY_WINDOW_MS) == false) lastAudio = null
    }

    /**
     * Headphone pop ups or the battery level beside them were switched off: every device name
     * held for them is dropped at once.
     */
    fun forgetAccessory() {
        if (holdsAccessory) IslandLog.log("device", "accessory names forgotten: switched off")
        earlyBattery = null
        lastConnect = null
        lastAudio = null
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
        named: Boolean = true,
    ): DeviceAlertSpec? {
        expireAccessory(nowMs)
        val previous = lastAudio
        val repeat = previous != null &&
            previous.name == name &&
            previous.connected == connected &&
            nowMs - previous.atMs in 0L..AUDIO_DEBOUNCE_MS
        lastAudio = AudioEvent(name, connected, nowMs)
        // A level heard just before the headset was announced belongs to this pop up.
        val early = earlyBattery?.takeIf { connected && named && sameDevice(it.name, name) && it.atMs.within(nowMs, BATTERY_WINDOW_MS) }
        val glyph = if (kind == AudioOutputKind.SPEAKER) IslandGlyph.SPEAKER else IslandGlyph.HEADPHONES
        if (!repeat) {
            // The window runs from the first report of a headset, not from its echoes.
            lastConnect = if (connected && named) Connect(name, glyph, nowMs) else null
            earlyBattery = null
        }
        if (repeat || !toggles.audio) {
            return suppressed(ID_AUDIO, if (repeat) "same device reported again" else "audio alerts are off")
        }
        if (early != null) {
            IslandLog.log("device", "accessory battery ${early.percent}% joins the connect pop up, heard ${nowMs - early.atMs} ms before it")
            return batterySpec(name, early.percent, glyph, IslandHaptic.LIGHT)
        }
        return DeviceAlertSpec(
            id = ID_AUDIO,
            title = name,
            subtitle = if (connected) CONNECTED else "Disconnected",
            glyph = glyph,
            accent = IslandPalette.INFO,
        )
    }

    /**
     * A paired headset reported its battery. Answers with a pop up only for the headset that has
     * just connected: the same name, no more than [BATTERY_WINDOW_MS] after its "Connected", or
     * later while its pop up is still up ([popUpShowing]). It takes the place of that pop up,
     * with the level where "Connected" was, and does not buzz again. A newer level replaces it
     * the same way, also once it has been pulled open.
     *
     * Anything else gets nothing. A watch, a stylus or a second headset reporting at that moment
     * would otherwise put its number beside the wrong name, and a missing level is better than a
     * wrong one. For the same reason a headset that gave no name of its own never gets a level.
     * A level that comes before its headset is announced is held in memory for
     * [BATTERY_WINDOW_MS] and joins the "Connected" pop up if the same name follows.
     *
     * [name] is used to compare and is never logged.
     *
     * @param popUpShowing true while the headphone pop up ([ID_AUDIO]) is on the Island or
     * waiting its turn. Every later headphone event replaces that pop up and this policy's
     * headset alike, so it is the pop up of the headset this policy holds.
     */
    fun onAccessoryBattery(
        name: String,
        percent: Int,
        toggles: DeviceAlertToggles,
        nowMs: Long,
        popUpShowing: Boolean = false,
    ): DeviceAlertSpec? {
        if (percent !in 0..100) return suppressed(ID_AUDIO, "accessory battery level out of range")
        if (!toggles.audio) return suppressed(ID_AUDIO, "accessory battery: audio alerts are off")
        val connect = lastConnect
        if (connect == null || !sameDevice(connect.name, name)) {
            earlyBattery = BatteryReport(name, percent, nowMs)
            return suppressed(ID_AUDIO, "accessory battery: not from a headset that has just connected, held for a moment")
        }
        val late = !connect.atMs.within(nowMs, BATTERY_WINDOW_MS)
        if (late && !popUpShowing) {
            return suppressed(ID_AUDIO, "accessory battery: ${nowMs - connect.atMs} ms after the connect, too late")
        }
        IslandLog.log(
            "device",
            "accessory battery $percent% replaces the connect pop up after ${nowMs - connect.atMs} ms" +
                if (late) ", still up" else "",
        )
        return batterySpec(connect.name, percent, connect.glyph, IslandHaptic.NONE)
    }

    private fun sameDevice(a: String, b: String): Boolean = a.trim().equals(b.trim(), ignoreCase = true)

    /** "Pixel Buds" and a ring at 82%: the name where it was, the level where "Connected" was. */
    private fun batterySpec(name: String, percent: Int, glyph: IslandGlyph, haptic: IslandHaptic) = DeviceAlertSpec(
        id = ID_AUDIO,
        title = name,
        battery = percent,
        glyph = glyph,
        accent = IslandPalette.INFO,
        haptic = haptic,
    )

    private fun power(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): DeviceAlertSpec? {
        val now = reading.powered ?: return null
        val before = powered
        powered = now
        reading.charging?.let { charging = it }
        if (before != null && before != now) {
            poweredChangedAt = nowMs
            // Battery Saver switches itself off on power and may come back when it is pulled.
            if (saverAlertAt.within(nowMs, SAVER_ECHO_MS)) withdraw(ID_SAVER, "power changed just after")
            // What was said about the cable is over with the cable. A pop up that still waits
            // its turn must not say "Charging" after it was pulled, or "Low battery" on power.
            // Only one that was said: there is nothing to take back otherwise.
            if (now && lowSaid) withdraw(ID_BATTERY, "power connected")
            if (!now && powerSaid) withdraw(ID_POWER, "power pulled")
        }
        val level = reading.batteryPercent ?: percent
        val full = now && (reading.batteryFull == true || (level != null && level >= 100))

        if (before == null) {
            fullAnnounced = full
            return null
        }
        if (!now) {
            fullAnnounced = false
            connectPendingAt = null
            charging = reading.charging
            return null
        }
        val justConnected = !before
        // The plug shows up a moment before the battery says it takes charge. What the reading
        // before the plug said about charging is stale, so only this reading counts.
        if (justConnected) {
            charging = reading.charging
            connectPendingAt = nowMs
        }
        return when {
            full && !fullAnnounced -> {
                fullAnnounced = true
                connectPendingAt = null
                if (!toggles.charging) return suppressed(ID_POWER, "charging alerts are off")
                powerSaid = true
                DeviceAlertSpec(
                    id = ID_POWER,
                    title = "Fully charged",
                    label = level?.let { "$it%" },
                    glyph = IslandGlyph.BATTERY_FULL,
                    accent = IslandPalette.CHARGE,
                )
            }
            connectPendingAt != null && (full || reading.charging == true) -> {
                connectPendingAt = null
                // Full and already said so in this connection: nothing new to say.
                if (full) return null
                if (!toggles.charging) return suppressed(ID_POWER, "charging alerts are off")
                powerSaid = true
                chargingSpec(level)
            }
            justConnected -> {
                IslandLog.log("device", "power connected, waiting for the battery to say it is charging")
                null
            }
            else -> null
        }
    }

    private fun chargingSpec(level: Int?) = DeviceAlertSpec(
        id = ID_POWER,
        title = "Charging",
        label = level?.let { "$it%" },
        glyph = IslandGlyph.BOLT,
        accent = IslandPalette.CHARGE,
    )

    private fun notCharging(level: Int?) = DeviceAlertSpec(
        id = ID_POWER,
        title = "Not charging",
        label = level?.let { "$it%" },
        glyph = IslandGlyph.BOLT,
        accent = IslandPalette.WHITE,
    )

    private fun lowBattery(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): DeviceAlertSpec? {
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
        lowBatteryAt = nowMs
        // Android turns Battery Saver on at the same levels. Said a moment ago, it now steps aside.
        if (saverOnAlertAt.within(nowMs, SAVER_ECHO_MS)) withdraw(ID_SAVER, "low battery crossed just after")
        if (!toggles.battery) return suppressed(ID_BATTERY, "battery alerts are off, crossed $threshold")
        lowSaid = true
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
        val now = reading.focus ?: return null
        val before = focus
        focus = now
        if (before == null || before == now) return null
        focusChangedAt = nowMs
        val island = ownFocusAt.within(nowMs, OWN_FOCUS_MS)
        ownFocusAt = null
        if (!toggles.focus) return suppressed(ID_FOCUS, "focus alerts are off")
        if (island && now != FocusLevel.OFF) return suppressed(ID_FOCUS, "Island turned it on, its countdown says so")
        // Android 15 put other modes on this switch and does not say which one it was. Alarms
        // only and Total silence are Do Not Disturb's own, and so is the Off that ends them.
        val ownLevel = island || now == FocusLevel.ALARMS || now == FocusLevel.NONE ||
            (now == FocusLevel.OFF && (before == FocusLevel.ALARMS || before == FocusLevel.NONE))
        return DeviceAlertSpec(
            id = ID_FOCUS,
            title = if (modesEra && !ownLevel) "Modes" else "Do Not Disturb",
            // As the second line, which a one line status lifts beside the camera.
            subtitle = when (now) {
                FocusLevel.OFF -> "Off"
                FocusLevel.PRIORITY -> "On"
                FocusLevel.ALARMS -> "Alarms only"
                FocusLevel.NONE -> "Total silence"
            },
            glyph = IslandGlyph.MOON,
            accent = if (now == FocusLevel.OFF) IslandPalette.WHITE else IslandPalette.FOCUS,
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
        if (focusChangedAt.within(nowMs, FOCUS_ECHO_MS)) {
            return suppressed(ID_RINGER, "echo of Do Not Disturb changing")
        }
        // What it is on one side of the camera and how it is set on the other, like every
        // other switch here, so neither half of the pill is left empty.
        return when (now) {
            RingerMode.SILENT -> DeviceAlertSpec(ID_RINGER, RINGER_TITLE, label = "Silent", glyph = IslandGlyph.BELL_OFF, accent = IslandPalette.DANGER)
            RingerMode.VIBRATE -> DeviceAlertSpec(ID_RINGER, RINGER_TITLE, label = "Vibrate", glyph = IslandGlyph.VIBRATE, accent = IslandPalette.WARNING)
            RingerMode.RING -> DeviceAlertSpec(ID_RINGER, RINGER_TITLE, label = "On", glyph = IslandGlyph.BELL, accent = IslandPalette.WHITE)
        }
    }

    private fun airplane(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): DeviceAlertSpec? {
        val now = reading.airplaneMode ?: return null
        val before = airplane
        airplane = now
        if (before == null || before == now) return null
        // Kept whether or not the banner is wanted: the radios that follow are echoes either way.
        airplaneChangedAt = nowMs
        if (!toggles.airplane) return suppressed(ID_CONNECTION, "airplane alerts are off")
        return DeviceAlertSpec(
            id = ID_CONNECTION,
            title = "Airplane mode",
            label = onOff(now),
            glyph = IslandGlyph.AIRPLANE,
            accent = if (now) IslandPalette.AIRPLANE else IslandPalette.WHITE,
        )
    }

    private fun saver(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): DeviceAlertSpec? {
        val now = reading.powerSave ?: return null
        val before = saver
        saver = now
        if (before == null || before == now) return null
        if (!toggles.batterySaver) return suppressed(ID_SAVER, "battery saver alerts are off")
        // Plugging in ends Battery Saver and pulling the plug may bring it back. Nobody pressed anything.
        if (poweredChangedAt.within(nowMs, SAVER_ECHO_MS)) return suppressed(ID_SAVER, "follows the charger")
        // Android turns it on at a low level by itself, and the low battery banner just said so.
        if (now && lowBatteryAt.within(nowMs, SAVER_ECHO_MS)) return suppressed(ID_SAVER, "follows the low battery warning")
        saverAlertAt = nowMs
        saverOnAlertAt = if (now) nowMs else null
        return DeviceAlertSpec(
            id = ID_SAVER,
            title = "Battery Saver",
            label = onOff(now),
            glyph = IslandGlyph.BATTERY_SAVER,
            accent = if (now) IslandPalette.WARNING else IslandPalette.WHITE,
        )
    }

    /** The Wi-Fi and Bluetooth switches. One banner a reading at most, Wi-Fi first. */
    private fun connectivity(reading: DeviceReading, toggles: DeviceAlertToggles, nowMs: Long): DeviceAlertSpec? {
        val wifiBefore = wifi
        val bluetoothBefore = bluetooth
        reading.wifiOn?.let { wifi = it }
        reading.bluetoothOn?.let { bluetooth = it }
        val wifiNow = wifi.takeIf { reading.wifiOn != null && wifiBefore != null && wifiBefore != it }
        val bluetoothNow = bluetooth.takeIf { reading.bluetoothOn != null && bluetoothBefore != null && bluetoothBefore != it }
        if (wifiNow == null && bluetoothNow == null) return null
        if (!toggles.connectivity) return suppressed(ID_CONNECTION, "wifi and bluetooth alerts are off")
        // Airplane mode switches the radios with it and has its own banner.
        if (airplaneChangedAt.within(nowMs, AIRPLANE_ECHO_MS)) return suppressed(ID_CONNECTION, "echo of airplane mode changing")
        val isWifi = wifiNow != null
        val on = wifiNow ?: bluetoothNow ?: return null
        return DeviceAlertSpec(
            // Shared with airplane mode, so whichever comes last replaces the other in place.
            id = ID_CONNECTION,
            title = if (isWifi) "Wi-Fi" else "Bluetooth",
            label = onOff(on),
            glyph = if (isWifi) IslandGlyph.WIFI else IslandGlyph.BLUETOOTH,
            accent = if (on) IslandPalette.INFO else IslandPalette.WHITE,
        )
    }

    private fun onOff(on: Boolean) = if (on) "On" else "Off"

    /** True when [nowMs] is no more than [windowMs] after this moment. Never for an unset one. */
    private fun Long?.within(nowMs: Long, windowMs: Long): Boolean = this != null && nowMs - this in 0L..windowMs

    private fun withdraw(id: String, why: String) {
        IslandLog.log("device", "alert withdrawn $id: $why")
        withdrawnNow += id
        when (id) {
            ID_SAVER -> {
                saverAlertAt = null
                saverOnAlertAt = null
            }
            ID_POWER -> powerSaid = false
            ID_BATTERY -> lowSaid = false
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

        /** Airplane mode, Wi-Fi and Bluetooth: one place, the newest wins. */
        const val ID_CONNECTION = "system-alert:connection"
        const val ID_SAVER = "system-alert:saver"
        const val AUDIO_DEBOUNCE_MS = 1_000L

        /** What the ringer pop up names, with "Silent", "Vibrate" or "On" as its value. */
        const val RINGER_TITLE = "Ringer"

        /** What a headset that connected says beside its name, and the open battery pop up in its camera row. */
        const val CONNECTED = "Connected"

        /**
         * How long before or after a headset's "Connected" its battery level still belongs to
         * that pop up. A first value: no phone has yet shown how late the level really comes.
         */
        const val BATTERY_WINDOW_MS = 8_000L

        /** How long after the plug the battery gets to say that it is charging. */
        const val SETTLE_MS = 1_500L

        /** Battery Saver flipping this soon around a charger or low battery event is that event. */
        const val SAVER_ECHO_MS = 2_000L

        /** Wi-Fi or Bluetooth flipping this soon after airplane mode is airplane mode. */
        const val AIRPLANE_ECHO_MS = 3_000L

        private const val FOCUS_ECHO_MS = 1_000L

        /** How soon after Island asked for it a change of Do Not Disturb is Island's own. */
        private const val OWN_FOCUS_MS = 2_000L
        private const val CRITICAL_THRESHOLD = 10

        /** Highest first, so the last one matched in a single drop is the most severe. */
        private val LOW_THRESHOLDS = intArrayOf(20, CRITICAL_THRESHOLD)
    }
}
