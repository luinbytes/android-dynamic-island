package dev.luinbytes.dynamicisland

import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.service.notification.NotificationListenerService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandAppRegistry
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.overlay.IslandKeepAliveService
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import dev.luinbytes.dynamicisland.sources.DeviceSource
import dev.luinbytes.dynamicisland.sources.MediaSource
import dev.luinbytes.dynamicisland.sources.NotificationSource
import dev.luinbytes.dynamicisland.sources.TimerSource
import java.util.IdentityHashMap

class IslandApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        IslandRuntime.initialize(this)
    }
}

/**
 * Process owner. Wires settings, the source adapters, the state engine and the overlay together
 * and owns the few things that belong to none of them: lock state, alert timing, auto-collapse,
 * haptics and routing a tap back to the adapter that published a source.
 */
object IslandRuntime {
    private const val POP_UP_BASELINE_MS = 4_500L
    private val handler = Handler(Looper.getMainLooper())
    private var initialized = false
    private var shownAlert: IslandAlert? = null

    /** When [shownAlert] is due to leave, on the clock that keeps counting while the phone sleeps. */
    private var alertDeadline = 0L

    /** When each pop up, showing or waiting, was posted, on the same clock. A replaced pop up is news again. */
    private val alertPostedAt = IdentityHashMap<IslandAlert, Long>()

    /** The card that is open and on screen. Null while a pop up covers it. */
    private var expandedId: String? = null

    /** Whether [shownAlert] has been pulled open, which is when it stays as long as a card does. */
    private var shownAlertOpened = false

    /** True while a finger is down on the Island; nothing closes or times out under it. */
    var touching = false
        private set
    private val expireAlert = Runnable {
        shownAlert?.let {
            IslandLog.log("alert", "expired ${IslandLog.ref(it.id)} opened=$shownAlertOpened")
            IslandStateEngine.dismissAlert(it.id)
        }
    }
    private val autoCollapse = Runnable {
        IslandLog.log("timing", "auto collapse fired for ${IslandLog.ref(expandedId)}")
        IslandStateEngine.collapse()
    }

    lateinit var appContext: Context
        private set

    /** In start order. Timers first, so the app's own source is ready before anything observed. */
    val adapters: List<IslandAdapter> = listOf(TimerSource, MediaSource, DeviceSource, NotificationSource)

    var listenerConnected by mutableStateOf(false)
        private set
    var screenOn by mutableStateOf(true)
        private set
    var deviceLocked by mutableStateOf(false)
        private set

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshLockState(screenOff = intent.action == Intent.ACTION_SCREEN_OFF)
        }
    }

    fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        IslandSettingsStore.initialize(appContext)
        IslandLog.log("settings", "loaded ${IslandLog.describe(IslandSettingsStore.settings)}")
        IslandAppRegistry.initialize(appContext)

        appContext.registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
        )
        refreshLockState(screenOff = false)

        IslandStateEngine.addListener(::onSnapshot)
        IslandSettingsStore.addListener(::onSettingsChanged)
        IslandOverlay.initialize(appContext)
        adapters.forEach { adapter -> guarded { adapter.start(appContext) } }
        IslandKeepAliveService.sync(appContext)
        IslandOverlay.sync()
        IslandLog.start()
    }

    // region Routing

    private fun ownerOf(sourceId: String): IslandAdapter? {
        val prefix = sourceId.substringBefore(':')
        return adapters.firstOrNull { it.idPrefix == prefix }
    }

    fun performAction(sourceId: String, actionId: String): Boolean {
        val snapshot = IslandStateEngine.snapshot
        // A pop up that was pulled open has buttons too, and nothing but its owner knows it.
        if (sourceId !in snapshot.sourcesById && snapshot.alert?.sourceId != sourceId) {
            IslandLog.log("route", "action $actionId refused: ${IslandLog.ref(sourceId)} is not showing")
            return false
        }
        return guarded { ownerOf(sourceId)?.performAction(sourceId, actionId) } == true
    }

    /**
     * Opens a source's destination. The owner validates the ID itself, because an alert can point
     * at something that is not an activity, such as the notification behind a pop up.
     */
    fun open(sourceId: String): Boolean {
        val owner = ownerOf(sourceId)
        val opened = guarded { owner?.open(sourceId) } == true
        IslandLog.log("route", "open ${IslandLog.ref(sourceId)} owner=${owner?.idPrefix} opened=$opened")
        return opened
    }

    fun seek(sourceId: String, positionMs: Long): Boolean {
        if (sourceId !in IslandStateEngine.snapshot.sourcesById) return false
        return guarded { ownerOf(sourceId)?.seek(sourceId, positionMs) } == true
    }

    // endregion

    // region Listener and lifecycle

    fun onListenerConnection(connected: Boolean, service: NotificationListenerService?) {
        IslandLog.log("listener", "notification listener connected=$connected service=${service != null}")
        listenerConnected = connected
        adapters.forEach { adapter ->
            guarded {
                if (connected && service != null) adapter.onListenerConnected(service) else adapter.onListenerDisconnected()
            }
        }
    }

    /** Called when the app's own screen is resumed. */
    fun onForeground() {
        IslandLog.log("app", "app screen resumed")
        refreshLockState(screenOff = false)
        adapters.forEach { adapter -> guarded { adapter.onForeground() } }
        IslandKeepAliveService.sync(appContext)
        IslandOverlay.sync()
    }

    fun diagnostics(): List<DiagnosticLine> = adapters.flatMap { adapter ->
        guarded { adapter.diagnostics() }.orEmpty()
    }

    private fun refreshLockState(screenOff: Boolean) {
        val power = appContext.getSystemService(PowerManager::class.java)
        val keyguard = appContext.getSystemService(KeyguardManager::class.java)
        val wasOn = screenOn
        val wasLocked = deviceLocked
        screenOn = !screenOff && power?.isInteractive != false
        deviceLocked = keyguard?.isKeyguardLocked == true
        if (screenOn != wasOn || deviceLocked != wasLocked) {
            IslandLog.log("screen", "screenOn $wasOn to $screenOn, locked $wasLocked to $deviceLocked")
        }
        // A screen that went dark took the finger with it, whether or not its lift was seen.
        if (!screenOn) noteTouch(false)
        if (!screenOn || deviceLocked) IslandStateEngine.collapse()
        if (screenOn) {
            dropStaleAlerts()
            if (!wasOn) {
                // A swipe away lasts until the phone is next put down and picked up again.
                IslandStateEngine.restoreHidden()
                adapters.forEach { adapter -> guarded { adapter.onScreenOn() } }
            }
        }
        if (initialized) IslandOverlay.sync()
    }

    /**
     * Handler delays stop counting while the phone is in deep sleep, so a pop up posted with the
     * screen off would otherwise still be waiting to play when the phone is next woken, however
     * long ago that was. The deadline is on the sleep-proof clock; a pop up past it goes now,
     * and so does anything behind it that has waited too long to still be news. A pop up that
     * only just arrived stays: an incoming call is posted moments before it wakes the screen.
     */
    private fun dropStaleAlerts() {
        val overdue = shownAlert ?: return
        val now = SystemClock.elapsedRealtime()
        if (now < alertDeadline) return
        IslandLog.log("alert", "dropping stale pop ups: ${IslandLog.ref(overdue.id)} is ${now - alertDeadline}ms past its time")
        IslandStateEngine.dismissAlerts { alert ->
            alert === overdue || now - (alertPostedAt[alert] ?: now) >= STALE_ALERT_MS
        }
    }

    // endregion

    // region Timer entry points used by the broadcast receivers

    fun reconcileTimerAlarms() = TimerSource.reconcileAlarms()

    fun onTimerAlarm(context: Context, timerId: String) {
        IslandLog.log("timer", "alarm fired for timer:$timerId")
        TimerSource.onAlarm(context, timerId)
        // An exact alarm is one of the few moments Android lets a background app start a
        // foreground service, so use it to bring the keep-alive service back if it was lost.
        IslandKeepAliveService.sync(appContext)
    }

    internal fun onTimerNotificationAction(
        @Suppress("UNUSED_PARAMETER") context: Context,
        timerId: String,
        action: TimerNotificationAction,
        expectedState: TimerState,
        expectedGeneration: Long,
    ): Boolean = TimerSource.onNotificationAction(timerId, action, expectedState, expectedGeneration)

    // endregion

    // region Alerts, auto-collapse and haptics

    /** Any gesture on the Island restarts the auto-collapse countdown. */
    fun noteInteraction() {
        if (expandedId != null) scheduleAutoCollapse()
    }

    /**
     * A finger went down on the Island ([down] true) or the last one lifted. Every countdown is
     * held while a finger is down, so a card never closes and a pop up never leaves in the middle
     * of a drag or a long press, and the engine swaps nothing under it. On release the card's
     * countdown starts again from the top and the pop up gets at least [ALERT_GRACE_MS] more.
     */
    fun noteTouch(down: Boolean) {
        if (touching == down) return
        touching = down
        IslandLog.log("gesture", if (down) "finger down, timers held" else "finger up")
        if (down) {
            handler.removeCallbacks(autoCollapse)
            handler.removeCallbacks(expireAlert)
        }
        // Lifting publishes whatever waited, and with it the timers for what shows now.
        IslandStateEngine.setHeld(down)
        if (!down) {
            noteInteraction()
            if (shownAlert != null) scheduleAlertExpiry(ALERT_GRACE_MS)
        }
    }

    private fun onSnapshot(snapshot: IslandSnapshot) {
        val alert = snapshot.alert
        val pending = IslandStateEngine.alerts
        val now = SystemClock.elapsedRealtime()
        alertPostedAt.keys.retainAll { known -> pending.any { it === known } }
        pending.forEach { if (it !in alertPostedAt) alertPostedAt[it] = now }
        val opened = snapshot.alertOpened
        if (alert !== shownAlert || opened != shownAlertOpened) {
            val arrived = alert !== shownAlert
            shownAlert = alert
            shownAlertOpened = opened
            handler.removeCallbacks(expireAlert)
            if (alert != null) {
                // Pulled open, a pop up is something being read: it stays as long as a card would.
                val settings = IslandSettingsStore.settings
                val stay = if (opened) {
                    settings.autoCollapseSeconds * 1_000L
                } else {
                    // Sources time their pop ups against a 4.5 second message; the setting moves
                    // that baseline, so quick status blips stay shorter and calls stay longer.
                    (alert.durationMillis * settings.popUpSeconds * 1_000L / POP_UP_BASELINE_MS).coerceAtLeast(1_500L)
                }
                alertDeadline = if (stay > 0L) now + stay else Long.MAX_VALUE
                IslandLog.log(
                    "alert",
                    "showing ${IslandLog.ref(alert.id)} arrived=$arrived opened=$opened " +
                        "stays=${if (stay > 0L) "${stay}ms" else "until closed"} touching=$touching",
                )
                scheduleAlertExpiry()
                if (arrived) announce(alert)
            }
        }
        // A pop up covers an open card without closing it. The countdown stops while the card
        // is covered and starts again when it is back, so it never closes the moment it returns.
        val expanded = snapshot.expandedSourceId.takeIf { alert == null }
        if (expanded != expandedId) {
            expandedId = expanded
            IslandLog.log(
                "timing",
                if (expanded != null) {
                    "auto collapse armed for ${IslandLog.ref(expanded)} in ${IslandSettingsStore.settings.autoCollapseSeconds}s" +
                        (if (touching) ", held by a finger" else "")
                } else {
                    "auto collapse cancelled: no card on screen"
                },
            )
            if (expanded != null) scheduleAutoCollapse() else handler.removeCallbacks(autoCollapse)
        }
    }

    /**
     * The haptic that goes with a pop up, only when the pop up can actually be seen. A finished
     * timer is the exception: when neither the Island nor its own notification can announce it,
     * the buzz is the only signal left.
     */
    private fun announce(alert: IslandAlert) {
        if (alert.haptic == IslandHaptic.NONE) return
        val visible = IslandOverlay.wouldShow()
        IslandLog.log("alert", "announce ${IslandLog.ref(alert.id)} haptic=${alert.haptic} wouldShow=$visible")
        if (visible) {
            haptic(alert.haptic)
        } else if (alert.id.startsWith(TIMER_FINISHED_PREFIX) &&
            guarded { TimerAlarmScheduler.completionNotificationSounds(appContext) } != true
        ) {
            haptic(alert.haptic, asAlarm = true)
        }
    }

    /** Lets the pop up leave at its deadline, or [atLeast] from now when that is later. Never under a finger. */
    private fun scheduleAlertExpiry(atLeast: Long = 0L) {
        handler.removeCallbacks(expireAlert)
        if (touching || alertDeadline == Long.MAX_VALUE) return
        val now = SystemClock.elapsedRealtime()
        alertDeadline = maxOf(alertDeadline, now + atLeast)
        if (atLeast > 0L) IslandLog.log("alert", "expiry in ${alertDeadline - now}ms after the finger lifted")
        handler.postDelayed(expireAlert, alertDeadline - now)
    }

    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapse)
        if (touching) return
        val seconds = IslandSettingsStore.settings.autoCollapseSeconds
        if (seconds > 0) handler.postDelayed(autoCollapse, seconds * 1_000L)
    }

    private fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        IslandLog.log("settings", "changed: ${IslandLog.describeChange(previous, current)}")
        adapters.forEach { adapter -> guarded { adapter.onSettingsChanged(previous, current) } }
        if (previous.persistentService != current.persistentService || previous.enabled != current.enabled) {
            IslandKeepAliveService.sync(appContext)
        }
        IslandOverlay.sync()
    }

    /**
     * [asAlarm] marks the vibration as an alarm, which Android still plays when the app is in
     * the background with the screen off. Everything else is ordinary touch feedback.
     */
    fun haptic(kind: IslandHaptic, asAlarm: Boolean = false) {
        if (kind == IslandHaptic.NONE || !IslandSettingsStore.settings.haptics) return
        try {
            val vibrator = appContext.getSystemService(Vibrator::class.java) ?: return
            if (!vibrator.hasVibrator()) return
            val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                VibrationEffect.createPredefined(
                    when (kind) {
                        IslandHaptic.LIGHT -> VibrationEffect.EFFECT_TICK
                        IslandHaptic.CONFIRM -> VibrationEffect.EFFECT_CLICK
                        else -> VibrationEffect.EFFECT_DOUBLE_CLICK
                    },
                )
            } else {
                when (kind) {
                    IslandHaptic.LIGHT -> VibrationEffect.createOneShot(12L, 80)
                    IslandHaptic.CONFIRM -> VibrationEffect.createOneShot(20L, 140)
                    else -> VibrationEffect.createWaveform(longArrayOf(0L, 24L, 90L, 24L), -1)
                }
            }
            if (asAlarm) {
                @Suppress("DEPRECATION")
                vibrator.vibrate(
                    effect,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            } else {
                vibrator.vibrate(effect)
            }
        } catch (_: RuntimeException) {
            // Haptics are best effort.
        }
    }

    // endregion

    /** Pop ups from [TimerSource] for a timer that has just finished start with this. */
    private const val TIMER_FINISHED_PREFIX = "timer-finished:"

    /** How long a pop up stays, at the least, after a finger has let go of it. */
    private const val ALERT_GRACE_MS = 1_500L

    /** Longer than a full queue of pop ups takes to play; one that has waited this long slept through its turn. */
    private const val STALE_ALERT_MS = 30_000L

    /** One misbehaving adapter must not take the others, or the process, down with it. */
    private inline fun <T> guarded(block: () -> T): T? = try {
        block()
    } catch (error: RuntimeException) {
        android.util.Log.w("Island", "Adapter call failed", error)
        IslandLog.log("route", "adapter call failed: ${error.javaClass.simpleName}")
        null
    }
}
