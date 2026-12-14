package dev.luinbytes.dynamicisland

import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.overlay.IslandKeepAliveService
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import dev.luinbytes.dynamicisland.sources.DeviceSource
import dev.luinbytes.dynamicisland.sources.MediaSource
import dev.luinbytes.dynamicisland.sources.NotificationSource
import dev.luinbytes.dynamicisland.sources.TimerSource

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
    private val handler = Handler(Looper.getMainLooper())
    private var initialized = false
    private var shownAlert: IslandAlert? = null
    private var expandedId: String? = null
    private val expireAlert = Runnable { shownAlert?.let { IslandStateEngine.dismissAlert(it.id) } }
    private val autoCollapse = Runnable { IslandStateEngine.collapse() }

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
    }

    // region Routing

    private fun ownerOf(sourceId: String): IslandAdapter? {
        val prefix = sourceId.substringBefore(':')
        return adapters.firstOrNull { it.idPrefix == prefix }
    }

    fun performAction(sourceId: String, actionId: String): Boolean {
        if (sourceId !in IslandStateEngine.snapshot.sourcesById) return false
        return guarded { ownerOf(sourceId)?.performAction(sourceId, actionId) } == true
    }

    /**
     * Opens a source's destination. The owner validates the ID itself, because an alert can point
     * at something that is not an activity, such as the notification behind a pop up.
     */
    fun open(sourceId: String): Boolean = guarded { ownerOf(sourceId)?.open(sourceId) } == true

    fun seek(sourceId: String, positionMs: Long): Boolean {
        if (sourceId !in IslandStateEngine.snapshot.sourcesById) return false
        return guarded { ownerOf(sourceId)?.seek(sourceId, positionMs) } == true
    }

    // endregion

    // region Listener and lifecycle

    fun onListenerConnection(connected: Boolean, service: NotificationListenerService?) {
        listenerConnected = connected
        adapters.forEach { adapter ->
            guarded {
                if (connected && service != null) adapter.onListenerConnected(service) else adapter.onListenerDisconnected()
            }
        }
    }

    /** Called when the app's own screen is resumed. */
    fun onForeground() {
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
        screenOn = !screenOff && power?.isInteractive != false
        deviceLocked = keyguard?.isKeyguardLocked == true
        if (!screenOn || deviceLocked) IslandStateEngine.collapse()
        if (initialized) IslandOverlay.sync()
    }

    // endregion

    // region Timer entry points used by the broadcast receivers

    fun reconcileTimerAlarms() = TimerSource.reconcileAlarms()

    fun onTimerAlarm(context: Context, timerId: String) = TimerSource.onAlarm(context, timerId)

    internal fun onTimerNotificationAction(
        @Suppress("UNUSED_PARAMETER") context: Context,
        timerId: String,
        action: TimerNotificationAction,
        expectedState: TimerState,
        expectedGeneration: Long,
    ): Boolean = TimerSource.onNotificationAction(timerId, action, expectedState, expectedGeneration)

    // endregion

    // region Alerts, auto-collapse and haptics

    /** Any touch on the Island restarts the auto-collapse countdown. */
    fun noteInteraction() {
        if (expandedId != null) scheduleAutoCollapse()
    }

    private fun onSnapshot(snapshot: IslandSnapshot) {
        val alert = snapshot.alert
        if (alert !== shownAlert) {
            handler.removeCallbacks(expireAlert)
            shownAlert = alert
            if (alert != null) {
                handler.postDelayed(expireAlert, alert.durationMillis)
                if (screenOn && IslandSettingsStore.settings.enabled) haptic(alert.haptic)
            }
        }
        if (snapshot.expandedSourceId != expandedId) {
            expandedId = snapshot.expandedSourceId
            if (expandedId != null) scheduleAutoCollapse() else handler.removeCallbacks(autoCollapse)
        }
    }

    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapse)
        val seconds = IslandSettingsStore.settings.autoCollapseSeconds
        if (seconds > 0) handler.postDelayed(autoCollapse, seconds * 1_000L)
    }

    private fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        adapters.forEach { adapter -> guarded { adapter.onSettingsChanged(previous, current) } }
        if (previous.persistentService != current.persistentService || previous.enabled != current.enabled) {
            IslandKeepAliveService.sync(appContext)
        }
        IslandOverlay.sync()
    }

    fun haptic(kind: IslandHaptic) {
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
            vibrator.vibrate(effect)
        } catch (_: RuntimeException) {
            // Haptics are best effort.
        }
    }

    // endregion

    /** One misbehaving adapter must not take the others, or the process, down with it. */
    private inline fun <T> guarded(block: () -> T): T? = try {
        block()
    } catch (error: RuntimeException) {
        android.util.Log.w("Island", "Adapter call failed", error)
        null
    }
}
