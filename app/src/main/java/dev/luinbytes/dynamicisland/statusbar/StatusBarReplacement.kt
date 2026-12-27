package dev.luinbytes.dynamicisland.statusbar

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.sources.notification.LockScreenFacts

/**
 * "Replace the status bar": hides the phone's own clock and icons through [StatusBarControl] and
 * says what the pill carries at its ends in their place.
 *
 * The pill carries them only after Android confirms that the phone's are hidden, and lets go of
 * them in the same pass that asks for the phone's back, so there are never two. Main thread only.
 */
@SuppressLint("StaticFieldLeak")
internal object StatusBarReplacement {
    /** Android 12 is the first that tells an app the mobile network's kind. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private var onChange: () -> Unit = {}

    private var onCard: () -> Unit = {}
    private val handler = Handler(Looper.getMainLooper())

    /** True while the pill carries the phone's state. */
    var carrying = false
        private set

    /**
     * What the status card is made from, or null while Island does not stand in for the status
     * bar. It is there in landscape and fullscreen apps too, where the phone's own bar shows.
     */
    var card: BarFacts? = null
        private set

    /** Android refused the Island's window. No bar of either kind would be worse than the phone's own. */
    private var refused = false

    /** [onChange] asks for another call to [sync]. [onCard] hears that [card] or [carrying] changed. */
    fun start(context: Context, onChange: () -> Unit, onCard: () -> Unit) {
        this.onChange = onChange
        this.onCard = onCard
        if (supported) StatusBarControl.start(context, onChange)
    }

    /**
     * Follows what the overlay is about to do and returns what the pill carries, or null while
     * the phone's own bar shows.
     *
     * @param drawable whether the Island may draw at all right now, which on a locked phone takes
     * the System layer and "Show on lock screen"
     * @param locked whether the pill counts only the notifications a lock screen may show
     */
    fun sync(context: Context, drawable: Boolean, screenOn: Boolean, locked: Boolean, landscape: Boolean, barHidden: Boolean): BarFacts? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val settings = IslandSettingsStore.settings
        val on = settings.enabled && settings.replaceStatusBar
        if (on) {
            StatusBarSource.start(context, onChange)
            // First of all, so the pill never counts for the lock screen what that does not show.
            StatusBarSource.lockScreen = LockScreenFacts.read(context, locked)
        } else {
            refused = false
            StatusBarControl.release()
            StatusBarSource.stop()
        }
        if (!screenOn) refused = false
        val replaces = !refused && StatusBarRule.replaces(
            on = on,
            available = StatusBarControl.available,
            drawable = drawable,
            screenOn = screenOn,
            landscape = landscape,
            barHidden = barHidden,
        )
        if (on) StatusBarControl.setHidden(replaces)
        val carries = replaces && StatusBarControl.hidden
        if (carries != carrying) IslandLog.log("statusbar", if (carries) "the pill carries the status bar" else "the phone's own bar shows")
        // The clock and the apps are the pill's alone: a new minute is no news for the card.
        val facts = if (on && StatusBarControl.available) StatusBarSource.facts.copy(time = "", apps = emptyList()) else null
        if (carries != carrying || facts != card) {
            // Not from inside the overlay's pass, which this may ask to run again.
            handler.removeCallbacks(tellCard)
            handler.post(tellCard)
        }
        carrying = carries
        card = facts
        StatusBarSource.countSeconds(carries && settings.statusBarSeconds)
        if (!carries) return null
        return StatusBarSource.facts.shown(
            apps = settings.statusBarApps,
            batteryStyle = settings.statusBarBatteryStyle,
            batteryNumber = settings.statusBarBatteryNumber,
            hidden = BarItem.named(settings.statusBarHiddenIcons),
        )
    }

    private val tellCard = Runnable { onCard() }

    /** The Island's window could not be shown, so the phone gets its own bar back until the screen has been off. */
    fun onDrawingRefused() {
        if (!carrying) return
        refused = true
        carrying = false
        handler.post(tellCard)
        StatusBarControl.setHidden(false)
    }

    // region From the notification listener

    /** The keys of the notifications whose apps the pill counts with [lockScreen] as it is, in the shade's order. */
    fun notifications(lockScreen: LockScreenFacts): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.keys(lockScreen) else emptyList()

    fun onListener(service: NotificationListenerService?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.onListener(service)
    }

    fun onPosted(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.onPosted(sbn, ranking)
    }

    fun onRemoved(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.onRemoved(sbn.key, ranking)
    }

    fun onRanking(ranking: NotificationListenerService.RankingMap) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) StatusBarSource.onRanking(ranking)
    }

    // endregion

    fun diagnostics(): List<DiagnosticLine> {
        if (!supported || !IslandSettingsStore.settings.replaceStatusBar) return emptyList()
        val failure = StatusBarControl.failure
        val value = when {
            carrying -> "On the pill"
            refused -> "The phone's own. Android would not let Island show"
            failure != null -> "The phone's own. Hiding it failed: $failure"
            StatusBarControl.available -> "The phone's own for now"
            StatusBarControl.shizuku == ShizukuState.NOT_ALLOWED -> "The phone's own. Shizuku does not allow Island"
            else -> "The phone's own. Shizuku is not running"
        }
        return listOf(DiagnosticLine("Status bar", value, carrying || (failure == null && !refused && StatusBarControl.available)))
    }
}
