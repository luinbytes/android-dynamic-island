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
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.accessibility.AccessibilityManager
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
import dev.luinbytes.dynamicisland.core.SystemMotion
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.core.pendingKey
import dev.luinbytes.dynamicisland.overlay.IslandKeepAliveService
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import dev.luinbytes.dynamicisland.overlay.UnlockActivity
import dev.luinbytes.dynamicisland.sources.CalendarSource
import dev.luinbytes.dynamicisland.sources.DeviceSource
import dev.luinbytes.dynamicisland.sources.GlanceSource
import dev.luinbytes.dynamicisland.sources.MediaSource
import dev.luinbytes.dynamicisland.sources.NotificationSource
import dev.luinbytes.dynamicisland.sources.ScreenshotSource
import dev.luinbytes.dynamicisland.sources.TestActivitySource
import dev.luinbytes.dynamicisland.sources.notification.NotificationCards
import dev.luinbytes.dynamicisland.statusbar.StatusBarReplacement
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

    /** The two timers of each pressed button that waits for its app, by [pendingKey]. See [awaitAnswer]. */
    private val pendingTimers = HashMap<String, List<Runnable>>()

    /** Whether [shownAlert] has been pulled open, which is when it stays as long as a card does. */
    private var shownAlertOpened = false

    /** True while a finger is down on the Island; nothing closes or times out under it. */
    var touching = false
        private set

    /** Whether a reply field is open, on [shownAlert] or on the notifications card. See [trackReply]. */
    private var shownComposing = false

    /**
     * Whether the open reply field holds anything. Only that: what it holds never leaves the
     * renderer. False whenever no field is open.
     */
    var replyHasText = false
        private set

    /**
     * Whether the keyboard is on screen for the open reply field, as far as the window can
     * tell. Null when it cannot tell, and whenever no field is open.
     */
    var replyKeyboardShown: Boolean? = null
        private set

    private val replyIdle = Runnable {
        IslandLog.log("timing", "reply field left alone for ${replyIdleMs(replyHasText)}ms hasText=$replyHasText, closing it")
        IslandStateEngine.endReply()
    }
    private val expireAlert = Runnable {
        shownAlert?.let {
            IslandLog.log(
                "alert",
                "expired ${IslandLog.ref(it.id)} opened=$shownAlertOpened" +
                    (if (it.untilDismissed) ", nobody dealt with it in ${UNTIL_DISMISSED_CAP_MS / 60_000L} minutes" else ""),
            )
            IslandStateEngine.dismissAlert(it.id)
        }
    }
    private val autoCollapse = Runnable {
        IslandLog.log("timing", "auto collapse fired for ${IslandLog.ref(expandedId)}")
        IslandStateEngine.collapse()
    }

    lateinit var appContext: Context
        private set

    /**
     * In start order. Everything shown is observed from the phone, its calendar or other apps,
     * with two exceptions the user starts on the Home tab: [TestActivitySource], the "Show a test
     * activity" button, and a Do Not Disturb for a set time, which [DeviceSource] counts down.
     */
    val adapters: List<IslandAdapter> =
        listOf(MediaSource, DeviceSource, NotificationSource, CalendarSource, GlanceSource, ScreenshotSource, TestActivitySource)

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
        guarded { RemovedTimers.cleanUp(appContext) }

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
        // Before the overlay, so the first frame is already calm on a phone with animations removed.
        SystemMotion.onChange = { IslandOverlay.sync() }
        guarded { SystemMotion.start(appContext) }
        IslandOverlay.initialize(appContext)
        guarded { StatusBarReplacement.start(appContext, onChange = { IslandOverlay.sync() }, onCard = GlanceSource::refresh) }
        adapters.forEach { adapter -> guarded { adapter.start(appContext) } }
        IslandKeepAliveService.sync(appContext)
        IslandOverlay.sync()
        IslandLog.start()
    }

    // region Routing

    /** Stands in for [adapters] in unit tests, which have no other apps to press buttons on. */
    @Volatile
    internal var adaptersForTest: List<IslandAdapter>? = null

    private fun ownerOf(sourceId: String): IslandAdapter? {
        val prefix = sourceId.substringBefore(':')
        return (adaptersForTest ?: adapters).firstOrNull { it.idPrefix == prefix }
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
     * The press of [actionId] on [sourceId] was sent. When it went to another app, the button
     * waits for that app's answer and this keeps the two times the engine leaves to its caller:
     * [PENDING_MIN_MS], before which an answer does not free the button yet, and
     * [PENDING_MAX_MS], after which the wait is given up, because a press that was sent is not
     * a press that was handled. Returns false when there is nothing to wait for: the owner
     * changes its sources itself, or the button is not on a running activity (a pop up's button
     * takes the pop up away).
     */
    fun awaitAnswer(sourceId: String, actionId: String): Boolean {
        val owner = ownerOf(sourceId) ?: return false
        if (owner.actionsSettleInstantly) return false
        if (!IslandStateEngine.markPending(sourceId, actionId)) return false
        val key = pendingKey(sourceId, actionId)
        val release = Runnable { IslandStateEngine.releasePending(sourceId, actionId) }
        val giveUp = Runnable {
            IslandLog.log("timing", "no answer to button $actionId on ${IslandLog.ref(sourceId)} in ${PENDING_MAX_MS}ms")
            IslandStateEngine.clearPending(sourceId, actionId)
        }
        pendingTimers.put(key, listOf(release, giveUp))?.forEach(handler::removeCallbacks)
        handler.postDelayed(release, PENDING_MIN_MS)
        handler.postDelayed(giveUp, PENDING_MAX_MS)
        return true
    }

    /** Cancels the timers of every pressed button the engine has let go of in the meantime. */
    private fun prunePendingTimers(snapshot: IslandSnapshot) {
        if (pendingTimers.isEmpty()) return
        val iterator = pendingTimers.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key in snapshot.pendingActions) continue
            entry.value.forEach(handler::removeCallbacks)
            iterator.remove()
        }
    }

    /**
     * The user sent the pop up [alertId] away. Its owner, found through [sourceId], hears of it
     * first, see [IslandSourceOwner.dismissedByUser]; then it goes.
     */
    fun dismissByUser(alertId: String, sourceId: String?): Boolean {
        if (sourceId != null) guarded { ownerOf(sourceId)?.dismissedByUser(sourceId, alertId) }
        return IslandStateEngine.dismissAlert(alertId)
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

    /** False when the owner of [sourceId] never has anything to open, so there is nothing to unlock the phone for. */
    fun opens(sourceId: String): Boolean = ownerOf(sourceId)?.opens != false

    /** Opens the card with the phone's notifications. False when there is none to show. */
    fun openNotifications(): Boolean = guarded { NotificationSource.openNotifications() } == true

    fun seek(sourceId: String, positionMs: Long): Boolean {
        if (sourceId !in IslandStateEngine.snapshot.sourcesById) return false
        return guarded { ownerOf(sourceId)?.seek(sourceId, positionMs) } == true
    }

    /** Sets the level of a running activity: see [IslandSourceOwner.setLevel]. Never while the level is not shown. */
    fun setLevel(sourceId: String, value: Int, locked: Boolean = deviceLocked): Boolean {
        val content = IslandStateEngine.snapshot.sourcesById[sourceId]?.content ?: return false
        // What is drawn decides: a level the lock screen hides cannot be set from it.
        if (content.forDisplay(locked).level == null) return false
        return guarded { ownerOf(sourceId)?.setLevel(sourceId, value) } == true
    }

    /** Opens or folds away the controls of a switch: see [IslandSourceOwner.hold]. */
    fun hold(sourceId: String, actionId: String): Boolean {
        if (sourceId !in IslandStateEngine.snapshot.sourcesById) return false
        return guarded { ownerOf(sourceId)?.hold(sourceId, actionId) } == true
    }

    /** Sets a slider of the open panel: see [IslandSourceOwner.setSlider]. Never one that is not shown. */
    fun setSlider(sourceId: String, sliderId: String, value: Int): Boolean {
        val content = IslandStateEngine.snapshot.sourcesById[sourceId]?.content ?: return false
        val shown = content.forDisplay(deviceLocked).glance?.status?.panel?.controls as? IslandGlance.Controls.Sliders ?: return false
        if (shown.sliders.none { it.id == sliderId }) return false
        return guarded { ownerOf(sourceId)?.setSlider(sourceId, sliderId, value) } == true
    }

    /**
     * Sends an answer through the reply button of the pop up that is showing or of the notification
     * expanded on its card, see [IslandSourceOwner.reply]. Only for the one that is open right now
     * and only through the button it names: an answer never goes to something that is not on screen.
     */
    fun reply(sourceId: String, actionId: String, text: String, fromChoice: Boolean): Boolean {
        // A pop up made while the switch was on may still be drawn with its answers for a moment.
        if (!IslandSettingsStore.settings.quickReply) {
            IslandLog.log("route", "reply refused: Reply from pop ups is off")
            return false
        }
        val snapshot = IslandStateEngine.snapshot
        val offered = snapshot.replyOn(sourceId)
        if (offered == null || offered.actionId != actionId) {
            IslandLog.log("route", "reply refused: ${IslandLog.ref(sourceId)} is not showing a reply")
            return false
        }
        // Typed words only go where the field is open and the app takes them.
        if (!fromChoice && (!snapshot.composing || !offered.freeForm)) {
            IslandLog.log("route", "typed reply refused: ${IslandLog.ref(sourceId)} has no reply field open")
            return false
        }
        if (text.isBlank()) {
            IslandLog.log("route", "reply refused: nothing to send")
            return false
        }
        return guarded { ownerOf(sourceId)?.reply(sourceId, actionId, text, fromChoice) } == true
    }

    // endregion

    // region Unlock, then carry on

    /** What waits for the phone to be unlocked. It holds IDs and never a word of anything shown. */
    private class UnlockRequest(val what: String, val then: () -> Unit, val orElse: (() -> Unit)?) {
        var promptShown = false
    }

    /** The one thing waiting for an unlock. A newer request replaces it. */
    private var unlockRequest: UnlockRequest? = null

    /** Counts every unlock that was asked for, so a caller can tell "not done" from "waiting for the unlock". */
    var unlockRequests = 0
        private set

    /** Stands in for the lock state in unit tests. */
    @Volatile
    internal var lockedForTest: Boolean? = null

    /** Stands in for starting [UnlockActivity] in unit tests. Returns whether the prompt "started". */
    @Volatile
    internal var unlockPromptForTest: (() -> Boolean)? = null

    private val unlockNoShow = Runnable {
        val request = unlockRequest ?: return@Runnable
        if (request.promptShown) return@Runnable
        IslandLog.log(
            "unlock",
            "the unlock prompt for ${request.what} did not appear in ${UNLOCK_NO_SHOW_MS}ms: " +
                "this phone seems to block it, carrying on as before fallback=${request.orElse != null}",
        )
        clearUnlockRequest()
        guarded { request.orElse?.invoke() }
    }
    private val unlockTimeout = Runnable { onUnlockResult(false, "nobody unlocked in ${UNLOCK_TIMEOUT_MS / 1_000L}s") }

    /** Whether the phone is locked right now, asked fresh where it can be. */
    fun isLocked(): Boolean {
        lockedForTest?.let { return it }
        if (!initialized) return deviceLocked
        return try {
            appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: deviceLocked
        } catch (_: RuntimeException) {
            deviceLocked
        }
    }

    /**
     * Runs [then] now on an unlocked phone. On a locked one it brings up the phone's own PIN,
     * pattern or fingerprint prompt and runs [then] once the phone is unlocked, and nothing if
     * the user backs out. Returns true when [then] ran or the prompt was asked for.
     *
     * [what] is for the debug report: a kind and an ID, never text. [then] must look everything
     * up again by ID when it runs, because whatever was on screen may have changed meanwhile.
     */
    fun unlockThen(what: String, orElse: (() -> Unit)? = null, then: () -> Unit): Boolean {
        if (!isLocked()) {
            then()
            return true
        }
        return requestUnlock(what, orElse, then)
    }

    /**
     * Asks for the unlock prompt without looking at the lock state: for a caller that has just
     * looked itself. See [unlockThen]. Where the prompt cannot be started, or does not appear
     * (some Android versions may refuse an app in the background), [orElse] runs instead: what
     * the Island did before it could ask for an unlock.
     */
    fun requestUnlock(what: String, orElse: (() -> Unit)? = null, then: () -> Unit): Boolean {
        unlockRequest?.let { IslandLog.log("unlock", "${it.what} gave way to a newer request") }
        val promptShown = unlockRequest?.promptShown == true
        clearUnlockRequest()
        val request = UnlockRequest(what, then, orElse)
        unlockRequest = request
        unlockRequests++
        if (promptShown) {
            // The prompt is up already and answers for whatever waits when the phone unlocks.
            // Starting it again would not bring up another, so nothing would report it as shown.
            request.promptShown = true
            IslandLog.log("unlock", "$what waits for the prompt that is on screen")
            handler.postDelayed(unlockTimeout, UNLOCK_TIMEOUT_MS)
            return true
        }
        val started = startUnlockPrompt()
        IslandLog.log(
            "unlock",
            "asked to unlock for $what started=$started layer=${IslandSettingsStore.settings.layer} sdk=${Build.VERSION.SDK_INT}",
        )
        if (!started) {
            clearUnlockRequest()
            guarded { orElse?.invoke() }
            return false
        }
        handler.postDelayed(unlockNoShow, UNLOCK_NO_SHOW_MS)
        handler.postDelayed(unlockTimeout, UNLOCK_TIMEOUT_MS)
        return true
    }

    /** True while something waits for the unlock prompt. [UnlockActivity] leaves at once when nothing does. */
    val awaitingUnlock: Boolean get() = unlockRequest != null

    /** [UnlockActivity] reached the screen, so the phone did not block it. */
    fun onUnlockPromptShown() {
        val request = unlockRequest ?: return
        request.promptShown = true
        handler.removeCallbacks(unlockNoShow)
        IslandLog.log("unlock", "prompt on screen for ${request.what}")
    }

    /**
     * The unlock prompt is over. [succeeded] runs what waited for it, once; anything else drops
     * it. [why] is for the debug report.
     */
    fun onUnlockResult(succeeded: Boolean, why: String) {
        val request = unlockRequest ?: return
        clearUnlockRequest()
        IslandLog.log("unlock", "${request.what}: ${if (succeeded) "unlocked, carrying on" else "dropped"} ($why)")
        if (!succeeded) return
        if (initialized) refreshLockState(screenOff = false)
        guarded { request.then() }
        haptic(IslandHaptic.CONFIRM)
    }

    private fun clearUnlockRequest() {
        unlockRequest = null
        handler.removeCallbacks(unlockNoShow)
        handler.removeCallbacks(unlockTimeout)
    }

    /**
     * Starts the empty screen that asks Android for its unlock prompt. From the application
     * context: the accessibility service is used to place the Island's window and to notice Android's
     * shade, and for nothing else. Returns false when the start was refused outright.
     */
    private fun startUnlockPrompt(): Boolean {
        unlockPromptForTest?.let { return it() }
        if (!initialized) return false
        return try {
            appContext.startActivity(
                Intent(appContext, UnlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
            true
        } catch (error: RuntimeException) {
            IslandLog.log("unlock", "the unlock prompt could not be started: ${error.javaClass.simpleName}")
            false
        }
    }

    // endregion

    // region Listener and lifecycle

    fun onListenerConnection(connected: Boolean, service: NotificationListenerService?) {
        IslandLog.log("listener", "notification listener connected=$connected service=${service != null}")
        listenerConnected = connected
        guarded { StatusBarReplacement.onListener(service.takeIf { connected }) }
        adapters.forEach { adapter ->
            guarded {
                if (connected && service != null) adapter.onListenerConnected(service) else adapter.onListenerDisconnected()
            }
        }
    }

    /** Called when the app's own screen is resumed. */
    fun onForeground() {
        IslandLog.log("app", "app screen resumed")
        SystemMotion.refresh()
        refreshLockState(screenOff = false)
        adapters.forEach { adapter -> guarded { adapter.onForeground() } }
        IslandKeepAliveService.sync(appContext)
        IslandOverlay.sync()
    }

    fun diagnostics(): List<DiagnosticLine> = adapters.flatMap { adapter ->
        guarded { adapter.diagnostics() }.orEmpty()
    } + StatusBarReplacement.diagnostics()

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
        // And nobody is typing a PIN on a dark screen.
        if (!screenOn && unlockRequest != null) onUnlockResult(false, "the screen went off")
        if (!screenOn || deviceLocked) {
            // First of all the reply field: a window that takes the keyboard has no place on a
            // dark or locked screen, where it could sit between the user and the PIN.
            closeForDarkOrLockedScreen("screenOn=$screenOn locked=$deviceLocked")
        }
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
     * The screen went dark or the phone locked: whatever was opened closes. The reply field
     * first, then an open card, and a pop up that was pulled open to its full text and buttons.
     * That one is as much an open card to the person who opened it, and left up it would hold
     * every later pop up behind it until the next touch. Its notification stays in the shade.
     */
    internal fun closeForDarkOrLockedScreen(why: String) {
        if (IslandStateEngine.endReply()) IslandLog.log("screen", "reply field closed: $why")
        IslandStateEngine.collapse()
        val snapshot = IslandStateEngine.snapshot
        val opened = snapshot.alert?.takeIf { snapshot.alertOpened } ?: return
        IslandLog.log("screen", "pulled open pop up ${IslandLog.ref(opened.id)} closed: $why")
        IslandStateEngine.dismissAlert(opened.id)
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
            alert === overdue || isStaleWhileQueued(alert, now - (alertPostedAt[alert] ?: now))
        }
    }

    // endregion

    // region Alerts, auto-collapse and haptics

    /** Any gesture on the Island restarts the auto-collapse countdown. */
    fun noteInteraction() {
        if (expandedId != null) scheduleAutoCollapse()
        if (shownComposing) scheduleReplyIdle()
    }

    /**
     * The reply field changed and now holds something ([hasText]) or nothing. Every key counts
     * as the user still being there, so the time the field may be left alone starts again.
     */
    fun noteTyping(hasText: Boolean) {
        if (!shownComposing && !IslandStateEngine.isComposing) return
        replyHasText = hasText
        scheduleReplyIdle()
    }

    /** The window learned whether the keyboard is on screen for the reply field, or that it cannot tell (null). */
    fun noteReplyKeyboard(shown: Boolean?) {
        if (shown != null && !IslandStateEngine.isComposing) return
        if (replyKeyboardShown == shown) return
        replyKeyboardShown = shown
        IslandLog.log("reply", "keyboard shown=${shown ?: "unknown"}")
    }

    /**
     * How long an open reply field may be left alone before it closes by itself: its window
     * holds the keyboard away from the app underneath, so an abandoned one must not linger.
     * Shorter while nothing is typed, when nothing is lost by closing it.
     */
    internal fun replyIdleMs(hasText: Boolean): Long = if (hasText) REPLY_IDLE_TEXT_MS else REPLY_IDLE_BLANK_MS

    private fun scheduleReplyIdle() {
        handler.removeCallbacks(replyIdle)
        if (touching || !IslandStateEngine.isComposing) return
        handler.postDelayed(replyIdle, accessibleStayMs(replyIdleMs(replyHasText), controls = true, ::recommendedTimeout))
    }

    /**
     * Follows the reply field as it opens and closes with [snapshot]. Opening starts the time
     * it may be left alone; closing forgets everything that was known about it.
     */
    internal fun trackReply(snapshot: IslandSnapshot) {
        if (snapshot.composing == shownComposing) return
        shownComposing = snapshot.composing
        replyHasText = false
        replyKeyboardShown = null
        if (shownComposing) {
            IslandLog.log("timing", "reply field open, closes after ${replyIdleMs(false)}ms left alone, ${replyIdleMs(true)}ms with text")
            scheduleReplyIdle()
        } else {
            handler.removeCallbacks(replyIdle)
        }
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
            handler.removeCallbacks(replyIdle)
            // A finger on the resting camera, or beside a pill, may be about to open the glance: it says now.
            if (IslandStateEngine.snapshot.expandedSourceId == null) guarded { GlanceSource.refresh() }
        }
        // Lifting publishes whatever waited, and with it the timers for what shows now.
        IslandStateEngine.setHeld(down)
        if (!down) {
            noteInteraction()
            if (shownAlert != null) scheduleAlertExpiry(ALERT_GRACE_MS)
        }
    }

    internal fun onSnapshot(snapshot: IslandSnapshot) {
        prunePendingTimers(snapshot)
        val alert = snapshot.alert
        val pending = IslandStateEngine.alerts
        val now = SystemClock.elapsedRealtime()
        alertPostedAt.keys.retainAll { known -> pending.any { it === known } }
        pending.forEach { if (it !in alertPostedAt) alertPostedAt[it] = now }
        val opened = snapshot.alertOpened
        val composingChanged = snapshot.composing != shownComposing
        trackReply(snapshot)
        if (alert !== shownAlert || opened != shownAlertOpened || composingChanged) {
            val arrived = alert !== shownAlert
            if (arrived && alert != null && isStaleWhileQueued(alert, now - (alertPostedAt[alert] ?: now))) {
                // It waited behind an alarm or a pop up that was held open, and is no longer news.
                // It goes on the next turn of the loop, before it has been drawn or announced,
                // together with everything behind it that waited as long.
                IslandLog.log("alert", "not showing ${IslandLog.ref(alert.id)}: it waited ${now - (alertPostedAt[alert] ?: now)}ms for its turn")
                val stale = staleQueued(pending, alertPostedAt, now)
                handler.post { IslandStateEngine.dismissAlerts { queued -> stale.any { it === queued } } }
                return
            }
            shownAlert = alert
            shownAlertOpened = opened
            handler.removeCallbacks(expireAlert)
            if (alert != null) {
                val settings = IslandSettingsStore.settings
                val asked = alertStayMs(alert, opened, settings.autoCollapseSeconds, settings.popUpSeconds, snapshot.composing)
                // An alarm keeps its own cap: it is not waiting to be read, it is waiting to be stopped.
                val stay = if (alert.untilDismissed) {
                    asked
                } else {
                    val controls = opened || alert.detail?.actions?.isNotEmpty() == true ||
                        (snapshot.alertContent ?: alert.content).actions.isNotEmpty()
                    accessibleStayMs(asked, controls, ::recommendedTimeout)
                }
                alertDeadline = if (stay > 0L) now + stay else Long.MAX_VALUE
                IslandLog.log(
                    "alert",
                    "showing ${IslandLog.ref(alert.id)} arrived=$arrived opened=$opened composing=${snapshot.composing} " +
                        "stays=${if (stay > 0L) "${stay}ms" else "until closed"}" +
                        (if (stay != asked) " (${asked}ms before the phone's time to take action)" else "") +
                        " touching=$touching",
                )
                scheduleAlertExpiry()
                if (arrived) {
                    announce(alert)
                    if (alert.announce) logSpoken(alert)
                }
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
                    "auto collapse armed for ${IslandLog.ref(expanded)} in ${autoCollapseMs()}ms" +
                        (if (touching) ", held by a finger" else "")
                } else {
                    "auto collapse cancelled: no card on screen"
                },
            )
            if (expanded != null) scheduleAutoCollapse() else handler.removeCallbacks(autoCollapse)
        } else if (composingChanged && expanded != null) {
            scheduleAutoCollapse()
        }
    }

    /**
     * How long a pop up that has just taken the Island stays, or 0 for until it is closed.
     *
     * - One that stays until it is dealt with, such as a ringing alarm, ignores every setting
     *   and its own duration. It still leaves after [UNTIL_DISMISSED_CAP_MS], so a phone left
     *   alone is not covered for good; its activity stays in the pill.
     * - Pulled open, a pop up is something being read: it stays as long as a card would. Where
     *   cards are set to stay until closed it still leaves after [OPENED_POP_UP_CAP_MS]: a card
     *   covers nothing but its own pill, and a pop up holds every later pop up behind it.
     * - Sources time their pop ups against a 4.5 second message; the setting moves that
     *   baseline, so quick status blips stay shorter and calls stay longer.
     * - While its reply field is open ([composing]) it never leaves by this clock. The field
     *   has its own, see [replyIdleMs], and the pop up gets a full stay again once it closes.
     */
    internal fun alertStayMs(
        alert: IslandAlert,
        opened: Boolean,
        autoCollapseSeconds: Int,
        popUpSeconds: Int,
        composing: Boolean = false,
    ): Long = when {
        composing -> 0L
        alert.untilDismissed -> UNTIL_DISMISSED_CAP_MS
        opened -> if (autoCollapseSeconds > 0) autoCollapseSeconds * 1_000L else OPENED_POP_UP_CAP_MS
        else -> (alert.durationMillis * popUpSeconds * 1_000L / POP_UP_BASELINE_MS).coerceAtLeast(1_500L)
    }

    /**
     * Whether a pop up that waited [waitedMs] behind an overdue one has slept through its turn.
     * One that stays until it is dealt with never has: an alarm that is still ringing is still news.
     * Neither has an urgent one: a call's banner is taken back by its source the moment the call
     * stops ringing, so one that is still waiting is still ringing.
     */
    internal fun isStaleWhileQueued(alert: IslandAlert, waitedMs: Long): Boolean =
        !alert.untilDismissed && !alert.urgent && waitedMs >= STALE_ALERT_MS

    /** The pop ups in [pending] that have waited too long, by when each was [postedAt], to still be news at [now]. */
    internal fun staleQueued(pending: List<IslandAlert>, postedAt: Map<IslandAlert, Long>, now: Long): List<IslandAlert> =
        pending.filter { alert -> isStaleWhileQueued(alert, now - (postedAt[alert] ?: now)) }

    /** The haptic that goes with a pop up, only when the pop up can actually be seen. */
    private fun announce(alert: IslandAlert) {
        if (alert.haptic == IslandHaptic.NONE) return
        val visible = IslandOverlay.wouldShow()
        IslandLog.log("alert", "announce ${IslandLog.ref(alert.id)} haptic=${alert.haptic} wouldShow=$visible")
        if (visible) haptic(alert.haptic)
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

    /** A card with its reply field open does not leave by this clock. The field has its own, see [replyIdleMs]. */
    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapse)
        if (touching || IslandStateEngine.isComposing) return
        val stay = autoCollapseMs()
        if (stay > 0L) handler.postDelayed(autoCollapse, stay)
    }

    /** How long an open card stays untouched, or 0 for until it is closed. A card has buttons to reach. */
    private fun autoCollapseMs(): Long =
        accessibleStayMs(IslandSettingsStore.settings.autoCollapseSeconds * 1_000L, controls = true, ::recommendedTimeout)

    /**
     * [stayMs] as long as Android's "Time to take action" setting asks for. That setting gives
     * back the time it was handed when the user set nothing, so nothing changes for anyone
     * else. Zero is "until closed" and stays zero. [recommend] takes the time asked for and
     * what the user has to take in: text and icons always, and [controls] where there is a
     * button to reach. It never makes a stay shorter.
     */
    internal fun accessibleStayMs(stayMs: Long, controls: Boolean, recommend: (Int, Int) -> Int): Long {
        if (stayMs <= 0L) return stayMs
        val flags = AccessibilityManager.FLAG_CONTENT_TEXT or
            AccessibilityManager.FLAG_CONTENT_ICONS or
            (if (controls) AccessibilityManager.FLAG_CONTENT_CONTROLS else 0)
        val asked = stayMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val recommended = try {
            recommend(asked, flags)
        } catch (_: RuntimeException) {
            asked
        }
        return maxOf(stayMs, recommended.toLong())
    }

    /** The phone's own answer, where it has one: the setting came with Android 10. */
    private fun recommendedTimeout(originalMs: Int, flags: Int): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return originalMs
        val manager = appContext.getSystemService(AccessibilityManager::class.java) ?: return originalMs
        return manager.getRecommendedTimeoutMillis(originalMs, flags)
    }

    /**
     * One of the phone's own pop ups went to the screen marked to be read out. Whether a screen
     * reader then says it from a window that never takes focus can only be heard on a phone, so
     * the report says what was offered: no words, only whether a screen reader was listening.
     */
    private fun logSpoken(alert: IslandAlert) {
        val manager = guarded { appContext.getSystemService(AccessibilityManager::class.java) }
        IslandLog.log(
            "alert",
            "marked to be read out ${IslandLog.ref(alert.id)} screenReader=${manager?.isTouchExplorationEnabled == true} " +
                "accessibility=${manager?.isEnabled == true} layer=${IslandSettingsStore.settings.layer}",
        )
    }

    private fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        IslandLog.log("settings", "changed: ${IslandLog.describeChange(previous, current)}")
        // Switched off: an open reply field closes. Switched on again: the keyboard gets another try.
        if (previous.quickReply && !current.quickReply) {
            IslandStateEngine.endReply()
            dropRepliesFromAlerts()
        }
        if (!previous.quickReply && current.quickReply) IslandOverlay.retryReplyKeyboard()
        if (previous.suggestedReplies && !current.suggestedReplies) dropPhoneSuggestionsFromAlerts()
        if (previous.copyCodes && !current.copyCodes) dropCodesFromAlerts()
        adapters.forEach { adapter -> guarded { adapter.onSettingsChanged(previous, current) } }
        if (previous.persistentService != current.persistentService || previous.enabled != current.enabled) {
            IslandKeepAliveService.sync(appContext)
        }
        IslandOverlay.sync()
    }

    /**
     * "Reply from pop ups" was switched off: the pop ups that are showing or waiting were made
     * with the switch on and still carry their ready answers and their reply field. Each is put
     * back in its place without them, so none is offered by a feature that is off.
     */
    internal fun dropRepliesFromAlerts() {
        val carrying = IslandStateEngine.alerts.filter { it.detail?.reply != null }
        carrying.forEach { alert ->
            val posted = alertPostedAt[alert]
            val without = alert.copy(detail = alert.detail?.copy(reply = null))
            if (IslandStateEngine.postAlert(without) && posted != null) alertPostedAt[without] = posted
        }
        if (carrying.isNotEmpty()) IslandLog.log("settings", "answers taken off ${carrying.size} pop up(s): Reply from pop ups is off")
    }

    /**
     * "Show the phone's suggested replies" was switched off: the pop ups that are showing or
     * waiting still carry the answers the phone suggested. Each is put back in its place
     * without them, so none is drawn, and none can be sent, by a feature that is off. The
     * answers the app itself supplied stay. A pop up that could only be answered with the
     * phone's suggestions loses its reply altogether.
     */
    internal fun dropPhoneSuggestionsFromAlerts() {
        val carrying = IslandStateEngine.alerts.filter { (it.detail?.reply?.fromPhone ?: 0) > 0 }
        carrying.forEach { alert ->
            val posted = alertPostedAt[alert]
            val reply = alert.detail?.reply ?: return@forEach
            val kept = reply.suggestions.dropLast(reply.fromPhone)
            val without = reply.copy(suggestions = kept, fromPhone = 0).takeIf { it.freeForm || kept.isNotEmpty() }
            val replaced = alert.copy(detail = alert.detail?.copy(reply = without))
            if (IslandStateEngine.postAlert(replaced) && posted != null) alertPostedAt[replaced] = posted
        }
        if (carrying.isNotEmpty()) IslandLog.log("settings", "phone suggestions taken off ${carrying.size} pop up(s): the switch is off")
    }

    /**
     * "Copy codes from pop ups" was switched off: the pop ups that are showing or waiting were
     * made with it on. Each is put back in its place without its code and its Copy button.
     */
    internal fun dropCodesFromAlerts() {
        val carrying = IslandStateEngine.alerts.filter { alert ->
            alert.content.actions.any { it.id == NotificationCards.ACTION_COPY_CODE }
        }
        carrying.forEach { alert ->
            val posted = alertPostedAt[alert]
            val without = alert.copy(
                content = NotificationCards.withoutCode(alert.content),
                detail = alert.detail?.let(NotificationCards::withoutCode),
            )
            if (IslandStateEngine.postAlert(without) && posted != null) alertPostedAt[without] = posted
        }
        if (carrying.isNotEmpty()) IslandLog.log("settings", "codes taken off ${carrying.size} pop up(s): Copy codes from pop ups is off")
    }

    /** Ordinary touch feedback. Best effort: a phone without a vibrator stays quiet. */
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

    /** An unlock prompt that has not reached the screen after this long was blocked by the phone. */
    internal const val UNLOCK_NO_SHOW_MS = 2_500L

    /** How long something waits for the phone to be unlocked before it is dropped. */
    internal const val UNLOCK_TIMEOUT_MS = 30_000L

    /** How long a pop up stays, at the least, after a finger has let go of it. */
    private const val ALERT_GRACE_MS = 1_500L

    /** Longer than a full queue of pop ups takes to play; one that has waited this long slept through its turn. */
    internal const val STALE_ALERT_MS = 30_000L

    /** The longest a pop up that waits to be dealt with covers the camera row when nobody deals with it. */
    internal const val UNTIL_DISMISSED_CAP_MS = 30 * 60_000L

    /** The longest a pulled open pop up stays untouched where cards are set to stay until closed. */
    internal const val OPENED_POP_UP_CAP_MS = 30_000L

    /** An empty reply field that nobody touches closes after this long. */
    internal const val REPLY_IDLE_BLANK_MS = 20_000L

    /** A reply field with words in it is given this long between keys before it closes. */
    internal const val REPLY_IDLE_TEXT_MS = 60_000L

    /** A pressed button stays dimmed at least this long, so a double tap cannot land on what replaces it. */
    internal const val PENDING_MIN_MS = 400L

    /** How long a pressed button waits for its app before it can be pressed again. */
    internal const val PENDING_MAX_MS = 2_500L

    /** One misbehaving adapter must not take the others, or the process, down with it. */
    private inline fun <T> guarded(block: () -> T): T? = try {
        block()
    } catch (error: RuntimeException) {
        android.util.Log.w("Island", "Adapter call failed", error)
        IslandLog.log("route", "adapter call failed: ${error.javaClass.simpleName}")
        null
    }
}
