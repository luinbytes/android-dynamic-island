package dev.luinbytes.dynamicisland.core

import android.content.Context
import android.service.notification.NotificationListenerService

/** One line on the diagnostics screen. [ok] null means informational. */
data class DiagnosticLine(
    val label: String,
    val value: String,
    val ok: Boolean? = null,
    /** What a debug report says instead of [value], when [value] names something personal. */
    val reportValue: String? = null,
)

/**
 * A source of activities and alerts. Adapters report facts to [IslandStateEngine] and answer
 * taps for the sources they published; they never draw. Every method runs on the main thread.
 */
interface IslandAdapter : IslandSourceOwner {
    /** Source IDs published by this adapter start with "<idPrefix>:". */
    val idPrefix: String

    /**
     * True when a pressed button shows its result at once, because this adapter changes the
     * source itself. False when the press goes to another app and the answer comes back later as
     * a new notification, so the button may show a short waiting state in between.
     */
    val actionsSettleInstantly: Boolean get() = false

    /** Called once at process start. Read [IslandSettingsStore.settings] to decide what to observe. */
    fun start(context: Context)

    fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {}

    /** The notification listener is bound and may be queried. */
    fun onListenerConnected(service: NotificationListenerService) {}

    /** The listener is gone: drop everything that depended on it and never replay cached content. */
    fun onListenerDisconnected() {}

    /** The app's own screen came to the foreground; a good moment to re-read permission state. */
    fun onForeground() {}

    /**
     * The screen came back on. Handler delays do not count while the phone is in deep sleep, so
     * anything this adapter times with one (a grace period, an expiry) is overdue by an unknown
     * amount and should be checked again against the clock now.
     */
    fun onScreenOn() {}

    fun diagnostics(): List<DiagnosticLine> = emptyList()
}
