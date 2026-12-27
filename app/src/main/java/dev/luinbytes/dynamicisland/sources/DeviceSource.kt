package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandLog
import android.content.Context
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.DisplayProbe
import dev.luinbytes.dynamicisland.geometry.MinuteClock
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertPolicy
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertSpec
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertToggles
import dev.luinbytes.dynamicisland.sources.device.DeviceReading
import dev.luinbytes.dynamicisland.sources.device.FocusKeeper
import dev.luinbytes.dynamicisland.sources.device.FocusLevel
import dev.luinbytes.dynamicisland.sources.device.FocusSession
import dev.luinbytes.dynamicisland.sources.device.HeadsetLevels
import dev.luinbytes.dynamicisland.sources.device.focusContent
import dev.luinbytes.dynamicisland.sources.device.RingerMode
import dev.luinbytes.dynamicisland.sources.device.chargingContent
import dev.luinbytes.dynamicisland.sources.device.toAlert
import java.util.Date
import kotlin.math.abs

/**
 * The phone itself: brief banners for power, battery, Battery Saver, ringer, Do Not Disturb,
 * airplane mode, audio outputs and, when asked for, the Wi-Fi and Bluetooth switches, and
 * activities for the flashlight, for charging and for a Do Not Disturb Island turned on for a
 * set time (see [FocusSession]).
 */
object DeviceSource : IslandAdapter {
    override val idPrefix = "system"

    /** A press changes the phone here and now; there is no other app to wait for. */
    override val actionsSettleInstantly = true
    const val ACTION_TORCH_OFF = "off"
    private const val TORCH_ID = "system:torch"
    private const val CHARGING_ID = "system:charging"
    internal const val FOCUS_ID = "system:focus"
    private const val PUBLISHER = "dev.luinbytes.dynamicisland"

    /** BatteryManager.BATTERY_PLUGGED_DOCK, which only has a name from API 33. */
    private const val PLUGGED_DOCK = 8

    private var signals: DeviceSignals? = null
    private var appContext: Context? = null

    /** Android's camera and microphone indicator exists from Android 12 on. */
    internal val privacyIndicator = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** Android 15 is where Bedtime, Driving and other modes moved onto the Do Not Disturb switch. */
    internal val modesEra = Build.VERSION.SDK_INT >= 35

    /** Bluetooth can be read without a permission from Android 12 on. */
    internal val bluetoothSwitch = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    private val policy = DeviceAlertPolicy(modesEra = modesEra)
    private val handler = Handler(Looper.getMainLooper())
    private var settleScheduled = false
    private val settle = Runnable {
        settleScheduled = false
        policy.onSettle(toggles(), SystemClock.elapsedRealtime())?.let(::post)
    }
    private var state = DeviceSignalSnapshot()

    /** The levels the connected headsets reported, for the pull down glance. */
    private val headsets = HeadsetLevels()
    private val activities = HashMap<String, Published>()
    private val keeper: FocusKeeper? get() = appContext?.let(::FocusKeeper)

    /** The Do Not Disturb Island turned on, until it is over. Only [keepFocus] changes it. */
    private var focusSession: FocusSession? = null

    /**
     * The wall clock less the clock the ring runs on, as last seen. Kept, so the ring of the
     * same session is the same value each time it is built; taken again when the clock is set.
     */
    private var focusClockOffset = 0L
    private val focusTick = Runnable {
        reconcileFocus()
        syncActivities()
    }

    /** The wall clock a session is timed on. Tests stand a clock of their own in for it. */
    internal var wallClock: () -> Long = System::currentTimeMillis

    /** The session the Island shows, for the Home tab. Null while there is none, it is not on yet or its time is up. */
    internal var focusShown by mutableStateOf<FocusSession?>(null)
        private set

    /** How much Android lets through right now, for the Home tab. Null until it has said. */
    internal var focusLevel by mutableStateOf<FocusLevel?>(null)
        private set

    private var torchLevelLoggedAt = -LEVEL_LOG_GAP_MS
    private var torchLevelLoggedSet = true
    private const val LEVEL_LOG_GAP_MS = 1_000L

    /** A jump of the wall clock larger than this is the clock being set, not two readings a moment apart. */
    private const val CLOCK_SET_MS = 1_000L

    /** How soon a Do Not Disturb that would not turn off is tried again. */
    private const val FOCUS_RETRY_MS = 60_000L

    private class Published(val startedAt: Long, var revision: Long, var content: IslandContent)

    override fun start(context: Context) {
        if (signals != null) return
        appContext = context.applicationContext
        val settings = IslandSettingsStore.settings
        // Before the first reading, which decides whether a stored session is still on. Kept
        // again at once: a restart of the phone took its alarm away.
        keeper?.let { stored -> focusSession = stored.load()?.also(stored::keep) }
        // Assigned before start(): its first reading can end an expired session, which needs
        // signals to turn Do Not Disturb off.
        val created = DeviceSignals(context, ::onAudioOutput, ::onSignals, ::onTorchLevel, ::onSensorsInUse, ::onAccessoryBattery)
        signals = created
        created.watchConnectivity(settings.connectivityAlerts)
        created.watchSensors(sensorsWanted(settings))
        created.watchAccessoryBattery(accessoryBatteryWanted(settings))
        created.start()
        IslandStateEngine.addListener { onIslandChanged() }
    }

    /** The user may have allowed or taken back Nearby devices while the app was out of sight. */
    override fun onForeground() {
        val wanted = accessoryBatteryWanted(IslandSettingsStore.settings)
        signals?.watchAccessoryBattery(wanted)
        if (!wanted) forgetHeadsets()
    }

    /**
     * The batteries the pull down glance shows: the phone's, then the first connected headset
     * that reported a level. A headset is only heard with Headphone battery on and Nearby
     * devices allowed. Nothing else is listed: Android has no public way to read the battery
     * of a watch or any other Bluetooth device.
     */
    internal fun glanceBatteries(s: DeviceSignalSnapshot = state): List<IslandGlance.Battery> = buildList {
        s.batteryPercent?.takeIf { it in 0..100 }?.let { add(IslandGlance.Battery(IslandGlance.Device.PHONE, it, charging = powered(s) == true)) }
        headsets.level(s.audioOutputs)?.let { add(IslandGlance.Battery(IslandGlance.Device.HEADPHONES, it)) }
    }

    /** The last reading, for the status card. */
    internal val reading: DeviceSignalSnapshot get() = state

    internal fun switchTorch(on: Boolean): Boolean = signals?.setTorch(on) == true

    internal fun setRinger(mode: Int): Boolean = signals?.setRinger(mode) == true

    /** Sets the flashlight's brightness from the status card, which also switches it on. */
    internal fun dimTorch(level: Int): Boolean = signals?.setTorchLevel(level, turnOn = true) == true

    /** The battery of the connected headset called [name], when it has told one. */
    internal fun headsetLevel(name: String): Int? = headsets.level(listOf(name))

    /** True while the card that shows all of this and switches some of it is open. */
    private fun statusCardOpen(): Boolean =
        IslandStateEngine.snapshot.let { it.glanceOpen && it.glance?.content?.glance?.status != null }

    /** An activity that started under the open status card, which it would have closed. */
    private var heldBack = false

    private val showHeldBack = Runnable { syncActivities() }

    private fun forgetHeadsets() {
        headsets.clear()
        GlanceSource.refresh()
    }

    /**
     * Camera and microphone use matters only where the Island draws over the status bar, which
     * is where Android's dot could land on a card's text. On the standard layer the status bar
     * is drawn over the Island anyway.
     */
    private fun sensorsWanted(settings: IslandSettings): Boolean =
        privacyIndicator && settings.enabled && settings.layer == IslandLayer.ACCESSIBILITY

    private fun accessoryBatteryWanted(settings: IslandSettings): Boolean {
        val context = appContext ?: return false
        return AccessoryBattery.wanted(
            sdk = Build.VERSION.SDK_INT,
            setting = settings.accessoryBattery,
            audioAlerts = settings.audioDeviceAlerts,
            permitted = AccessoryBattery.permitted(context),
        )
    }

    /** Only the layout hears this: the value in a card's top row ends before Android's dot. */
    private fun onSensorsInUse(inUse: Boolean) {
        DisplayProbe.sensorsInUse = inUse
        IslandOverlay.sync()
    }

    private fun onAccessoryBattery(name: String, percent: Int) {
        val now = SystemClock.elapsedRealtime()
        headsets.onLevel(name, percent, state.audioOutputs, now)
        policy.onAccessoryBattery(name, percent, toggles(), now, headsetPopUpUp())?.let(::post)
        scheduleAccessoryExpiry()
        GlanceSource.refresh()
    }

    /** True while the headphone pop up is on the Island or waiting its turn. */
    private fun headsetPopUpUp(): Boolean = IslandStateEngine.alerts.any { it.id == DeviceAlertPolicy.ID_AUDIO }

    /** Drops the device names the policy holds once the moment they were kept for has passed. */
    private val expireAccessory = Runnable {
        policy.expireAccessory(SystemClock.elapsedRealtime(), headsetPopUpUp())
        scheduleAccessoryExpiry()
    }

    /**
     * A headset kept past its window because its pop up was still up is forgotten the moment
     * the pop up has gone, not at the next scheduled look. An activity the status card held
     * back starts once the card is closed.
     */
    private fun onIslandChanged() {
        if (heldBack && !statusCardOpen()) {
            heldBack = false
            handler.post(showHeldBack)
        }
        if (!policy.holdsAccessory || headsetPopUpUp()) return
        policy.expireAccessory(SystemClock.elapsedRealtime())
        if (!policy.holdsAccessory) handler.removeCallbacks(expireAccessory)
    }

    private fun scheduleAccessoryExpiry() {
        handler.removeCallbacks(expireAccessory)
        if (policy.holdsAccessory) handler.postDelayed(expireAccessory, DeviceAlertPolicy.BATTERY_WINDOW_MS + 1L)
    }

    /**
     * The pop up of a kind that was just switched off goes, showing or still waiting its turn,
     * so nothing is said by a switch that is off.
     */
    private fun dismissSwitchedOff(previous: IslandSettings, current: IslandSettings) {
        fun off(was: Boolean, now: Boolean, name: String, id: String, glyphs: Set<IslandGlyph>? = null) {
            if (!was || now) return
            val ended = IslandStateEngine.dismissAlerts { alert ->
                alert.id == id && (glyphs == null || (alert.content.icon as? IslandIcon.Glyph)?.glyph in glyphs)
            }
            if (ended) IslandLog.log("device", "alert withdrawn $id: $name alerts switched off")
        }
        off(previous.chargingAlerts, current.chargingAlerts, "charging", DeviceAlertPolicy.ID_POWER)
        off(previous.batteryAlerts, current.batteryAlerts, "battery", DeviceAlertPolicy.ID_BATTERY)
        off(previous.ringerAlerts, current.ringerAlerts, "ringer", DeviceAlertPolicy.ID_RINGER)
        off(previous.focusAlerts, current.focusAlerts, "focus", DeviceAlertPolicy.ID_FOCUS)
        off(previous.audioDeviceAlerts, current.audioDeviceAlerts, "audio", DeviceAlertPolicy.ID_AUDIO)
        off(previous.batterySaverAlerts, current.batterySaverAlerts, "battery saver", DeviceAlertPolicy.ID_SAVER)
        // Airplane mode shares its place with the two radios: only the one switched off goes.
        off(previous.airplaneAlerts, current.airplaneAlerts, "airplane", DeviceAlertPolicy.ID_CONNECTION, setOf(IslandGlyph.AIRPLANE))
        off(
            previous.connectivityAlerts, current.connectivityAlerts, "wifi and bluetooth", DeviceAlertPolicy.ID_CONNECTION,
            setOf(IslandGlyph.WIFI, IslandGlyph.BLUETOOTH),
        )
    }

    override fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        dismissSwitchedOff(previous, current)
        if (previous.torchActivity != current.torchActivity ||
            previous.chargingActivity != current.chargingActivity
        ) {
            syncActivities()
        }
        if (previous.connectivityAlerts != current.connectivityAlerts) {
            // Off means nothing listens for the two switches at all, not only that nothing shows.
            if (!current.connectivityAlerts) policy.forgetConnectivity()
            signals?.watchConnectivity(current.connectivityAlerts)
        }
        if (previous.layer != current.layer || previous.enabled != current.enabled) {
            signals?.watchSensors(sensorsWanted(current))
        }
        if (previous.accessoryBattery != current.accessoryBattery || previous.audioDeviceAlerts != current.audioDeviceAlerts) {
            val wanted = accessoryBatteryWanted(current)
            IslandLog.log(
                "device",
                "accessory battery setting=${current.accessoryBattery} audioAlerts=${current.audioDeviceAlerts} " +
                    "permitted=${appContext?.let(AccessoryBattery::permitted)} listening=$wanted sdk=${Build.VERSION.SDK_INT}",
            )
            signals?.watchAccessoryBattery(wanted)
            // Off stops it at once, and with it goes every device name held for it.
            if (!wanted) {
                policy.forgetAccessory()
                handler.removeCallbacks(expireAccessory)
                forgetHeadsets()
            }
        }
    }

    override fun performAction(sourceId: String, actionId: String): Boolean = when {
        sourceId !in activities -> false
        sourceId == TORCH_ID -> actionId == ACTION_TORCH_OFF && switchTorch(false)
        sourceId == FOCUS_ID -> when (actionId) {
            FocusSession.ACTION_EXTEND -> extendFocus()
            FocusSession.ACTION_END -> endFocusNow()
            else -> false
        }
        else -> false
    }

    /** Whether the user lets Island turn Do Not Disturb on and off. */
    val focusAllowed: Boolean get() = signals?.doNotDisturbAccess == true

    /**
     * Turns Do Not Disturb on for [minutes] and counts it down in the Island, for the Home tab.
     * Only from off: a Do Not Disturb the user or another app turned on is theirs, and Android
     * would not say when it ends. False when it is on already or Island may not turn it on.
     */
    fun startFocus(minutes: Long): Boolean {
        if (focusSession != null) return false
        return focusUntil(wallClock() + minutes * MinuteClock.MINUTE_MS)
    }

    /** The same until [endsAtMillis], for the status card. A countdown that is already running gets the new end. */
    internal fun focusUntil(endsAtMillis: Long): Boolean {
        val signals = signals ?: return false
        val now = wallClock()
        if (endsAtMillis <= now) return false
        if (focusSession?.showsWith(state.focus, now) == true) {
            keepFocus(FocusSession(now, endsAtMillis, seenOn = true))
            return true
        }
        if (focusSession != null || state.focus != FocusLevel.OFF) return false
        if (!signals.setDoNotDisturb(true)) {
            IslandLog.log("device", "do not disturb for a while: Android did not let Island turn it on")
            return false
        }
        policy.islandSwitchesFocus(SystemClock.elapsedRealtime())
        IslandLog.log("device", "do not disturb for a while: on for ${(endsAtMillis - now) / MinuteClock.MINUTE_MS} min")
        keepFocus(FocusSession(now, endsAtMillis))
        return true
    }

    /** "+30 min". */
    fun extendFocus(): Boolean {
        val now = wallClock()
        val session = focusSession?.takeIf { it.showsWith(state.focus, now) } ?: return false
        IslandLog.log("device", "do not disturb for a while: ${FocusSession.EXTEND_MS / MinuteClock.MINUTE_MS} min more")
        keepFocus(session.extended(now))
        return true
    }

    /** "End now". False when Android would not turn it off: the countdown goes on as it was. */
    fun endFocusNow(): Boolean = focusSession != null && endFocus("End now was pressed")

    /** The alarm at the end of a session went off, maybe in a process that has only just started. */
    internal fun onFocusDue() {
        reconcileFocus()
        syncActivities()
    }

    /** A handler does not count while the phone sleeps, so the session is checked against the clock again. */
    override fun onScreenOn() = onFocusDue()

    /** Takes one reading of the phone, or the clock, to the session: see [FocusSession.after]. */
    private fun reconcileFocus() {
        val before = focusSession ?: return
        val now = wallClock()
        when (val after = before.after(state.focus, now)) {
            before -> Unit
            null -> if (!endFocus(if (now >= before.endsAtMillis) "its time is up" else "Do Not Disturb went off")) {
                // Its time is up and Do Not Disturb would not turn off. Kept, so the screen coming
                // on, a restart or this wake up tries again.
                keeper?.keep(before, wakeAtMillis = now + FOCUS_RETRY_MS)
            }
            else -> keepFocus(after)
        }
    }

    /**
     * Ends the session and turns off what Island turned on, while it is still on: from Android 15
     * that is Island's own mode only, and before it nothing else could have been on with it.
     * False, with the session left as it was, when Android would not turn it off.
     */
    private fun endFocus(why: String): Boolean {
        if (state.focus != FocusLevel.OFF) {
            if (signals?.setDoNotDisturb(false) != true) {
                IslandLog.log("device", "do not disturb for a while: Android did not let Island turn it off ($why)")
                return false
            }
            policy.islandSwitchesFocus(SystemClock.elapsedRealtime())
        }
        IslandLog.log("device", "do not disturb for a while ended: $why")
        keepFocus(null)
        return true
    }

    private fun keepFocus(session: FocusSession?) {
        focusSession = session
        keeper?.keep(session)
        syncActivities()
    }

    /** The card for [session] as of now, in the phone's own way of writing a time. */
    private fun focusCard(session: FocusSession): IslandContent {
        val now = wallClock()
        val offset = now - SystemClock.elapsedRealtime()
        if (abs(offset - focusClockOffset) > CLOCK_SET_MS) focusClockOffset = offset
        val endsAt = appContext?.let { DateFormat.getTimeFormat(it).format(Date(session.endsAtMillis)) }.orEmpty()
        return focusContent(session, endsAt, now, now - focusClockOffset)
    }

    /** Publishes the card again when its minutes change, and checks the end when it comes. */
    private fun scheduleFocusTick(shown: FocusSession?, nowMillis: Long) {
        handler.removeCallbacks(focusTick)
        if (shown == null) return
        // Shown only while some of its time is left, so this is never sooner than a millisecond.
        handler.postDelayed(focusTick, MinuteClock.leftHoldsMs(shown.remainingMs(nowMillis)))
    }

    /**
     * The flashlight's brightness, from a finger on the slider. Once this has run Island is the
     * app that last turned the flashlight on, so the flashlight goes out if Island is stopped.
     */
    override fun setLevel(sourceId: String, value: Int): Boolean {
        if (sourceId != TORCH_ID || sourceId !in activities) return false
        val set = signals?.setTorchLevel(value) == true
        // Once for a drag, not once for each step of it.
        val now = SystemClock.elapsedRealtime()
        if (now - torchLevelLoggedAt >= LEVEL_LOG_GAP_MS || set != torchLevelLoggedSet) {
            torchLevelLoggedAt = now
            torchLevelLoggedSet = set
            IslandLog.log("device", "flashlight level asked=$value of ${state.torchMaxLevel} set=$set")
        }
        return set
    }

    override fun open(sourceId: String): Boolean = false

    override val opens: Boolean get() = false

    override fun diagnostics(): List<DiagnosticLine> {
        val s = state
        return listOf(
            DiagnosticLine("Battery", s.batteryPercent?.let { "$it%" } ?: "unknown", s.batteryPercent != null),
            DiagnosticLine(
                "Charging",
                when (powered(s)) {
                    null -> "unknown"
                    false -> "no"
                    true -> listOfNotNull(
                        when {
                            s.batteryFull == true -> "full"
                            s.charging == false -> "plugged in, not charging"
                            else -> "yes"
                        },
                        plugName(s.plugType),
                    ).joinToString(", ")
                },
            ),
            DiagnosticLine("Ringer", ringer(s.ringerMode)?.let(::ringerName) ?: "unknown"),
            DiagnosticLine(
                "Flashlight",
                when {
                    s.torchAvailable == false -> "not available"
                    s.torchEnabled == true -> "on"
                    s.torchEnabled == false -> "off"
                    else -> "unknown"
                },
            ),
            DiagnosticLine(
                "Do Not Disturb",
                when (s.focus) {
                    null -> "unknown"
                    FocusLevel.OFF -> "off"
                    FocusLevel.PRIORITY -> "priority only"
                    FocusLevel.ALARMS -> "alarms only"
                    FocusLevel.NONE -> "total silence"
                },
            ),
            DiagnosticLine(
                "Do Not Disturb for a while",
                focusSession?.let { session ->
                    val left = MinuteClock.left(session.remainingMs(wallClock()))
                    if (session.seenOn) "on, $left left" else "asked for, $left left, Android has not said it is on"
                } ?: if (focusAllowed) "off" else "off, no Do Not Disturb access",
            ),
            DiagnosticLine("Airplane mode", onOff(s.airplaneMode)),
            DiagnosticLine("Battery Saver", onOff(s.powerSave)),
            DiagnosticLine(
                "Wi-Fi and Bluetooth switches",
                if (!IslandSettingsStore.settings.connectivityAlerts) {
                    "not watched"
                } else {
                    "Wi-Fi ${onOff(s.wifiOn)}, Bluetooth ${if (bluetoothSwitch) onOff(s.bluetoothOn) else "needs Android 12"}"
                },
            ),
            DiagnosticLine(
                "Audio outputs",
                s.audioOutputs.joinToString(", ").ifEmpty { "phone speaker only" },
                reportValue = "${s.audioOutputs.size} connected",
            ),
            DiagnosticLine("Accessory battery", accessoryBatteryState()),
            DiagnosticLine(
                "Camera or microphone in use",
                when {
                    !privacyIndicator -> "not watched, needs Android 12"
                    signals?.sensorsWatched != true -> "not watched"
                    signals?.sensorsInUse == true -> "yes"
                    else -> "no"
                },
            ),
        )
    }

    private fun accessoryBatteryState(): String {
        val settings = IslandSettingsStore.settings
        val listening = signals?.accessoryBatteryListening == true
        return when {
            !AccessoryBattery.supported -> "needs Android 12"
            !settings.accessoryBattery -> "off"
            !settings.audioDeviceAlerts -> "off, headphone pop ups are off"
            appContext?.let(AccessoryBattery::permitted) != true -> "on, Nearby devices not allowed"
            !listening -> "on, not listening"
            else -> "listening, ${signals?.accessoryBatteryHeard ?: 0} levels heard"
        }
    }

    private fun onSignals(snapshot: DeviceSignalSnapshot) {
        state = snapshot
        headsets.onConnected(snapshot.audioOutputs, SystemClock.elapsedRealtime())
        IslandLog.log(
            "device",
            "reading battery=${snapshot.batteryPercent} powered=${powered(snapshot)} full=${snapshot.batteryFull} " +
                "charging=${snapshot.charging} plug=${snapshot.plugType} fullInMs=${snapshot.chargeTimeRemainingMs} " +
                "ringer=${ringer(snapshot.ringerMode)} focus=${snapshot.focus} torch=${snapshot.torchEnabled} " +
                "torchLevel=${snapshot.torchLevel}/${snapshot.torchMaxLevel} " +
                "airplane=${snapshot.airplaneMode} saver=${snapshot.powerSave} wifi=${snapshot.wifiOn} " +
                "bluetooth=${snapshot.bluetoothOn} audioOutputs=${snapshot.audioOutputs.size}",
        )
        val reading = DeviceReading(
            batteryPercent = snapshot.batteryPercent,
            powered = powered(snapshot),
            batteryFull = snapshot.batteryFull,
            ringer = ringer(snapshot.ringerMode),
            focus = snapshot.focus,
            charging = snapshot.charging,
            airplaneMode = snapshot.airplaneMode,
            powerSave = snapshot.powerSave,
            wifiOn = snapshot.wifiOn,
            bluetoothOn = snapshot.bluetoothOn,
        )
        val alerts = policy.onReading(reading, toggles(), SystemClock.elapsedRealtime())
        // First, so a banner raised by this same reading is never the one taken back.
        policy.withdrawn.forEach { id ->
            val ended = IslandStateEngine.dismissAlert(id)
            IslandLog.log("device", "alert withdrawn $id wasShowingOrQueued=$ended")
        }
        alerts.forEach(::post)
        scheduleSettle()
        reconcileFocus()
        syncActivities()
        GlanceSource.refresh()
    }

    /** Only the brightness moved: the cards that show it follow, and nothing else is looked at again. */
    private fun onTorchLevel() {
        state = signals?.snapshot ?: return
        syncActivities()
        if (statusCardOpen()) GlanceSource.refresh()
    }

    /**
     * The plug is seen a moment before the battery says it takes charge. The policy waits for
     * that, and this gives it a deadline: after it the banner says the phone is not charging.
     */
    private fun scheduleSettle() {
        val waiting = policy.awaitingSettle
        if (waiting == settleScheduled) return
        handler.removeCallbacks(settle)
        settleScheduled = waiting
        if (waiting) handler.postDelayed(settle, DeviceAlertPolicy.SETTLE_MS)
    }

    private fun onAudioOutput(change: AudioOutputChange) {
        // The kind and direction; the name is the owner's own and stays out.
        IslandLog.log("device", "audio output ${change.kind} connected=${change.connected}")
        policy.onAudioOutput(change.name, change.kind, change.connected, toggles(), SystemClock.elapsedRealtime(), change.named)
            ?.let(::post)
        scheduleAccessoryExpiry()
    }

    private fun toggles(): DeviceAlertToggles {
        val settings = IslandSettingsStore.settings
        return DeviceAlertToggles(
            charging = settings.chargingAlerts,
            battery = settings.batteryAlerts,
            ringer = settings.ringerAlerts,
            focus = settings.focusAlerts,
            audio = settings.audioDeviceAlerts,
            airplane = settings.airplaneAlerts,
            batterySaver = settings.batterySaverAlerts,
            connectivity = settings.connectivityAlerts,
        )
    }

    /** What the status card already says, and says without closing. */
    private val saidByStatusCard = setOf(
        DeviceAlertPolicy.ID_POWER,
        DeviceAlertPolicy.ID_RINGER,
        DeviceAlertPolicy.ID_FOCUS,
        DeviceAlertPolicy.ID_AUDIO,
        DeviceAlertPolicy.ID_CONNECTION,
    )

    private fun post(spec: DeviceAlertSpec) {
        if (spec.id in saidByStatusCard && statusCardOpen()) {
            IslandLog.log("device", "alert ${spec.id} left to the open status card")
            return
        }
        IslandLog.log("device", "alert raised ${spec.id} ms=${spec.durationMillis} haptic=${spec.haptic}")
        IslandStateEngine.postAlert(spokenAlert(spec))
    }

    /**
     * The pop up for [spec], marked to be read out by a screen reader as it appears. This is
     * the phone's own news: no notification stands behind it, so nothing else would say it.
     */
    internal fun spokenAlert(spec: DeviceAlertSpec): IslandAlert = spec.toAlert().copy(announce = true)

    private fun syncActivities() {
        val settings = IslandSettingsStore.settings
        val s = state
        show(TORCH_ID, torchContent(s.torchLevel, s.torchMaxLevel).takeIf { settings.torchActivity && s.torchEnabled == true })
        show(
            CHARGING_ID,
            chargingContent(
                percent = s.batteryPercent,
                full = s.batteryFull == true,
                charging = s.charging,
                wireless = s.plugType == BatteryManager.BATTERY_PLUGGED_WIRELESS,
                remainingMs = s.chargeTimeRemainingMs,
            ).takeIf { settings.chargingActivity && powered(s) == true },
        )
        val now = wallClock()
        val focus = focusSession?.takeIf { it.showsWith(s.focus, now) }
        show(FOCUS_ID, focus?.let(::focusCard))
        scheduleFocusTick(focus, now)
        focusShown = focus
        focusLevel = s.focus
    }

    /** Publishes [content] under [id], or ends the activity when it is null. */
    private fun show(id: String, content: IslandContent?) {
        val current = activities[id]
        if (content == null) {
            // The ID is reused next time, so the engine must forget it rather than tombstone it.
            if (activities.remove(id) != null) {
                IslandLog.log("device", "activity $id ended")
                IslandStateEngine.discard(id)
            }
            return
        }
        if (current?.content == content) return
        if (current == null && statusCardOpen()) {
            heldBack = true
            return
        }
        if (current == null) IslandLog.log("device", "activity $id started")
        val now = SystemClock.elapsedRealtime()
        val next = current?.also {
            it.revision += 1L
            it.content = content
        } ?: Published(now, 1L, content).also { activities[id] = it }
        IslandStateEngine.upsert(
            IslandSource(
                id = id,
                kind = IslandSourceKind.SYSTEM,
                lifecycle = IslandLifecycle.ACTIVE,
                revision = next.revision,
                publisherId = PUBLISHER,
                startedAtMillis = next.startedAt,
                content = content,
            ),
        )
    }

    /**
     * The flashlight. On a phone that lets the brightness be set, [level] of [maxLevel], the open
     * card carries a slider and the camera row says the brightness; see [IslandCards.plan]. The
     * resting pill says nothing after the icon: a number that only moves when the user drags it
     * is not live, and would make the pill wider for nothing. Everywhere else it is the one line
     * with its Turn off button that it always was.
     */
    internal fun torchContent(level: Int? = null, maxLevel: Int = 1): IslandContent {
        val off = IslandAction(ACTION_TORCH_OFF, "Turn off", IslandGlyph.FLASHLIGHT, IslandActionRole.PRIMARY)
        val base = IslandContent(
            template = IslandTemplate.STATUS,
            icon = IslandIcon.Glyph(IslandGlyph.FLASHLIGHT),
            accent = IslandPalette.WARNING,
            title = "Flashlight",
            subtitle = "On",
            accessory = IslandAccessory.Glyph(IslandGlyph.FLASHLIGHT),
            actions = listOf(off),
        )
        if (level == null || maxLevel <= 1) return base
        return base.copy(subtitle = null, accessory = IslandAccessory.None, level = IslandLevel(level.coerceIn(1, maxLevel), maxLevel))
    }

    /** External power is connected. The plug is the better witness; status is the fallback. */
    private fun powered(s: DeviceSignalSnapshot): Boolean? = s.plugType?.let { it != 0 } ?: s.charging

    private fun ringer(mode: Int?): RingerMode? = when (mode) {
        AudioManager.RINGER_MODE_SILENT -> RingerMode.SILENT
        AudioManager.RINGER_MODE_VIBRATE -> RingerMode.VIBRATE
        AudioManager.RINGER_MODE_NORMAL -> RingerMode.RING
        else -> null
    }

    private fun onOff(value: Boolean?): String = when (value) {
        null -> "unknown"
        true -> "on"
        false -> "off"
    }

    private fun ringerName(mode: RingerMode): String = when (mode) {
        RingerMode.SILENT -> "silent"
        RingerMode.VIBRATE -> "vibrate"
        RingerMode.RING -> "ring"
    }

    private fun plugName(plugType: Int?): String? = when (plugType) {
        BatteryManager.BATTERY_PLUGGED_AC -> "wall charger"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
        PLUGGED_DOCK -> "dock"
        else -> null
    }
}
