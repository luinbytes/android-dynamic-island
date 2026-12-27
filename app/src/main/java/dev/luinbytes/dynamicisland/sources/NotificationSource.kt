package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandLog
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandAppRegistry
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandIntents
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.notification.ExtractedNotification
import dev.luinbytes.dynamicisland.sources.notification.LargeIconLoader
import dev.luinbytes.dynamicisland.sources.notification.LockScreenFacts
import dev.luinbytes.dynamicisland.sources.notification.NavigationCues
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission.Decision
import dev.luinbytes.dynamicisland.sources.notification.NotificationCards
import dev.luinbytes.dynamicisland.sources.notification.NotificationExtractor
import dev.luinbytes.dynamicisland.sources.notification.NotificationFacts
import dev.luinbytes.dynamicisland.sources.notification.NotificationImages
import dev.luinbytes.dynamicisland.sources.notification.NotificationParts
import dev.luinbytes.dynamicisland.sources.notification.NotificationShade
import dev.luinbytes.dynamicisland.sources.notification.OtpCode
import dev.luinbytes.dynamicisland.sources.notification.PublishPacer
import dev.luinbytes.dynamicisland.sources.notification.RankingFacts
import dev.luinbytes.dynamicisland.sources.notification.UnreadStack
import dev.luinbytes.dynamicisland.statusbar.StatusBarReplacement
import kotlin.math.ceil

/**
 * Other apps' notifications as Island activities and pop ups: calls, navigation, downloads,
 * rides and deliveries, Live Updates and third-party timers, plus a short pop up for a message.
 * A message whose pop up went by unread joins the unread stack, one more activity of this
 * source, see [UnreadStack]. A tap on the status bar's clock opens the card with all of the
 * phone's notifications, see [NotificationShade].
 *
 * Everything here lives in memory for exactly as long as its notification exists. Nothing is
 * written to disk or to the log, and when the listener goes away it all goes with it.
 *
 * The listener service is referenced only between its connect and disconnect callbacks, and the
 * other context held here is the application's.
 */
@SuppressLint("StaticFieldLeak")
object NotificationSource : IslandAdapter {
    override val idPrefix = "notif"

    private const val SOURCE_PREFIX = "notif:"

    /** The unread stack. No notification key is "unread": a key always holds the package and the user. */
    private const val UNREAD_ID = SOURCE_PREFIX + "unread"

    /** The notifications card. */
    internal const val SHADE_ID = SOURCE_PREFIX + "all"
    private const val ALERT_PREFIX = "notif-alert:"
    private const val UPDATE_ALERT_PREFIX = "notif-update:"
    private const val MESSAGE_POP_UP_MS = 4_500L

    /** Five times a message, 30 seconds at the default pop up length: time to go to where the code is typed. */
    private const val CODE_POP_UP_MS = 5 * MESSAGE_POP_UP_MS

    /** How long a pop up says Copied before it leaves. */
    private const val COPIED_MS = 1_200L

    private const val CALL_POP_UP_MS = 8_000L
    private const val POP_UP_GAP_MS = 2_000L
    private const val MAX_POP_UPS = 32
    private const val MAX_SEEN = 256
    private const val MAX_LABELS = 200
    private const val MAX_REASONS = 6

    /** How finely the log says how far away a turn was when the Island opened for it. */
    private const val TURN_LOG_STEP_M = 50

    /** A look at an activity's age lands just past the moment it is waiting for, never just before. */
    private const val RECHECK_SLACK_MS = 50L

    /** How long a pop up waits for its contact photo before it is shown without one. */
    private const val POP_UP_PHOTO_WAIT_MS = 150L

    /** ClipDescription.EXTRA_IS_SENSITIVE, which has a name only from API 33. Older versions read the same key. */
    private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

    /** One activity backed by one live notification. */
    private class Record(val key: String, val packageName: String, val startedAtMillis: Long) {
        lateinit var facts: NotificationFacts
        lateinit var parts: NotificationParts
        lateinit var decision: Decision.Activity
        lateinit var content: IslandContent
        var images = NotificationImages()

        /** A call that rings or an alarm that is going off, as of the last post. */
        var alerting = false
        var revision = 0L
        var published: IslandContent? = null
        var publishedKind: IslandSourceKind? = null
        var publishedStale = false
        var publishedPriority = Int.MIN_VALUE

        /** What tells a new stage from a tick. A hash and two times, no text. */
        var updateMemory: NotificationAdmission.UpdateMemory? = null

        /** Which turn the Island last opened for, so it opens once per turn. A hash, no text. */
        var turnMemory: NavigationCues.TurnMemory? = null

        /** A hash of everything that shows the activity is kept up to date, and when it last changed. */
        var freshness: Int? = null
        var lastChangeElapsed = 0L

        /** Its countdown has passed zero, so the card is built without the clock. */
        var clockPassed = false

        /** Since when the activity counts as no longer kept up to date. Null while it is fresh. */
        var staleSince: Long? = null

        /** Stale for so long that it left the Island. The notification is untouched and the record waits for news. */
        var parked = false
        val recheck = Runnable { if (records[key] === this) reviewStaleness(this) }

        /** The parts the card on screen was drawn from. Buttons are pressed through these. */
        var publishedParts: NotificationParts? = null

        /** A hash of the last line [logButtons] wrote, so a repost with the same buttons is not a new line. */
        var loggedButtons: Int? = null
        val pacer = PublishPacer()
        var flushQueued = false
        val flush = Runnable {
            flushQueued = false
            if (records[key] === this) publish(this)
        }

        // The chronometer is converted to a monotonic instant once per `when`, so repeated posts
        // of the same notification do not each produce a slightly different, republished time.
        var chronometerWhen = Long.MIN_VALUE
        var chronometerBase: Long? = null
    }

    /**
     * What is remembered of a notification that popped up. While its pop up is showing or
     * waiting this holds what a tap and its buttons need: the notification's own intents,
     * buttons and ready answers ([parts], [shownParts]). They are let go the moment the pop up
     * has left the Island, see [releaseGonePopUps]. What stays until the notification is
     * removed is flags, numbers and times, and no words: it tells a repeat from news.
     */
    private class PopUp(val packageName: String, var facts: NotificationFacts) {
        var lastShownAt = Long.MIN_VALUE

        /** The latest post's parts, for the tap. Null once the pop up has left the Island. */
        var parts: NotificationParts? = null

        /** The parts the buttons on screen were drawn from. Null once the pop up has left the Island. */
        var shownParts: NotificationParts? = null

        /** True from the moment the pop up was handed to the Island until it is seen to have left. */
        var raised = false

        /** [ExtractedNotification.alertSignature] of the words on screen: a hash, so a change under it is noticed. */
        var shownSignature = 0

        /** The phone was locked when the message first popped up. It carries no answers, also after a redraw. */
        var arrivedLocked = false

        /** Whether the pop up on screen was built as one to redact on the lock screen. */
        var shownSensitive = false

        /** Counts the times this was shown, so a photo asked for by an older showing is not used. */
        var appearance = 0

        /**
         * What the pop up on screen shows, for the unread stack. Let go with [parts]. Null for a
         * code, which never joins. [shownParts] cannot tell: they describe the next message from
         * the moment it is drawn, while the code may still be up as that message waits for its photo.
         */
        var glance: IslandContent? = null

        /**
         * The user, or a press that reached its app, dealt with the pop up showing now: it was
         * pulled open, opened, answered, pressed or sent away. It then does not join the unread stack.
         */
        var dealtWith = false

        /**
         * The user brought back the pop up showing now with the unread stack's Reply. Its row stays
         * until it is answered, and what keeps a new one from popping up does not end it.
         */
        var fromUnread = false
    }

    private val handler = Handler(Looper.getMainLooper())

    /** Stands in for the system's ranking in unit tests, where one cannot be built. */
    @Volatile
    internal var rankingForTest: RankingFacts? = null
    private var appContext: Context? = null
    private var service: NotificationListenerService? = null
    private var icons: LargeIconLoader? = null

    private val records = HashMap<String, Record>()
    private val popUps = LinkedHashMap<String, PopUp>()

    /** The messages whose pop ups went by unread, and what of them the Island shows now. */
    private val unread = UnreadStack()
    private var unreadShown: IslandContent? = null
    private var unreadRevision = 0L
    private var unreadSince = 0L
    private var unreadQueued = false
    private val publishUnreadLater = Runnable {
        unreadQueued = false
        publishUnread()
    }

    /** The phone's notifications while their card is open. */
    private var shade: NotificationShade? = null
    private var shadeRevision = 0L
    private val refreshShadeLater = Runnable(::refreshShade)

    /** One press on the notifications card: when, and the post of the notification it was for. */
    private class Sent(val postedAt: Long) {
        val at = SystemClock.uptimeMillis()
    }

    /**
     * The notifications whose app was just sent a button or an answer from the card, by key, and
     * those that were just cleared from it. They outlive the card, which may be closed and opened
     * again before the app has answered. See [stillWaits].
     */
    private val sentFromShade = HashMap<String, Sent>()
    private val clearedFromShade = HashMap<String, Sent>()

    /** Until when the card takes no press, because it folded under the finger. See [sentFromRow]. */
    private var shadeSettlesAt = 0L

    /** Ends the watch on the Island that lets go of what a pop up held once it has left. */
    private var stopWatchingPopUps: (() -> Unit)? = null

    /** Stands in for asking the system for one posted notification in unit tests. */
    @Volatile
    internal var postedForTest: ((String) -> StatusBarNotification?)? = null

    /** Key to alert signature for live notifications, so only real news raises a pop up. */
    private val seen = LinkedHashMap<String, Int>()
    private val labels = HashMap<String, String>()

    /** Key to the last decision the debug log recorded for it, so a repost is not a new line. */
    private val loggedDecisions = LinkedHashMap<String, Int>()
    private val ignoreReasons = ArrayDeque<String>()
    private var seenCount = 0L
    private var shownCount = 0L

    /** What the lock screen allowed when notifications were last looked at. */
    private var lockScreen = LockScreenFacts()
    private var lockReceiverRegistered = false

    /** Locking hides what the user keeps off the lock screen; unlocking brings it back. */
    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (service != null && readLockScreen() != lockScreen) reconcile()
        }
    }

    override fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (lockReceiverRegistered) return
        lockReceiverRegistered = true
        app.registerReceiver(
            lockReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
        )
    }

    // region Listener

    override fun onListenerConnected(service: NotificationListenerService) {
        if (appContext == null) appContext = service.applicationContext
        this.service = service
        if (stopWatchingPopUps == null) stopWatchingPopUps = IslandStateEngine.addListener(::releaseGonePopUps)
        IslandLog.log("notif", "listener connected, reading what is posted")
        reconcile()
    }

    override fun onListenerDisconnected() {
        service = null
        IslandLog.log("notif", "listener disconnected, dropping activities=${records.size} popUps=${popUps.size}")
        records.keys.toList().forEach(::endActivity)
        popUps.keys.toList().forEach(::endPopUp)
        unread.clear()
        publishUnread()
        IslandStateEngine.setNotifications(null)
        stopWatchingPopUps?.invoke()
        stopWatchingPopUps = null
        seen.clear()
        loggedDecisions.clear()
        sentFromShade.clear()
        clearedFromShade.clear()
        shadeSettlesAt = 0L
        icons?.cancelAll()
    }

    fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: NotificationListenerService.RankingMap?) {
        if (service == null) return
        val lock = readLockScreen()
        val lockChanged = lock != lockScreen
        lockScreen = lock
        process(sbn, rankingForTest ?: NotificationExtractor.ranking(rankingMap, sbn.key), fromSnapshot = false)
        refreshShadeSoon()
        // The device locked, or a lock screen choice changed, without a broadcast reaching us
        // first. Done after the post, so the snapshot does not make this notification old news.
        if (lockChanged) reconcile()
    }

    fun onNotificationRemoved(sbn: StatusBarNotification, reason: Int) {
        val key = sbn.key
        if (key in records || key in popUps) {
            IslandLog.log("notif", "removed ${sbn.packageName} ${IslandLog.keyHash(key)} systemReason=$reason")
        }
        forget(key)
        refreshShadeSoon()
    }

    /** Importance, Do Not Disturb and app suspension can change under a notification we show. */
    fun onNotificationRankingUpdate(rankingMap: NotificationListenerService.RankingMap) {
        if (service == null) return
        val settings = IslandSettingsStore.settings
        val own = ownPackage()
        val lock = lockScreen
        for (record in records.values.toList()) {
            val facts = record.facts.withRanking(rankingForTest ?: NotificationExtractor.ranking(rankingMap, record.key))
            if (facts == record.facts) continue
            when (val decision = NotificationAdmission.decide(facts, settings, isNewPost = false, own, lock)) {
                // A change of ranking is not a post, so it is never news.
                is Decision.Activity -> show(record, facts, record.parts, decision, fromSnapshot = true)
                is Decision.Ignore -> {
                    logDecision(record.packageName, record.key, "ranking changed, ended", decision.reason)
                    endActivity(record.key)
                    noteIgnored(record.packageName, decision.reason)
                }
                Decision.PopUp -> {
                    logDecision(record.packageName, record.key, "ranking changed, ended", "no longer an activity")
                    endActivity(record.key)
                }
            }
        }
        for ((key, popUp) in popUps.entries.toList()) {
            val ranking = rankingForTest ?: NotificationExtractor.ranking(rankingMap, key)
            popUp.facts = popUp.facts.withRanking(ranking)
            if (!popUp.fromUnread && !popUp.facts.matchesInterruptionFilter) {
                // Do Not Disturb came on over a pop up that is showing or still waiting its turn.
                logDecision(popUp.packageName, key, "pop up ended", "silenced by Do Not Disturb")
                endPopUp(key)
            } else if (!popUp.fromUnread && popUp.facts.importance < NotificationFacts.IMPORTANCE_HIGH) {
                // Its channel was turned down: a new post there would no longer pop up, so
                // the one showing or still waiting its turn does not either.
                logDecision(popUp.packageName, key, "pop up ended", "not urgent enough to pop up")
                endPopUp(key)
            } else if (ranking.isSuspended) {
                logDecision(popUp.packageName, key, "pop up ended", "app is paused")
                endPopUp(key)
                noteIgnored(popUp.packageName, "app is paused")
            } else if (NotificationAdmission.hiddenWhileLocked(popUp.facts, lock)) {
                logDecision(popUp.packageName, key, "pop up ended", "hidden on the lock screen")
                endPopUp(key)
                noteIgnored(popUp.packageName, "hidden on the lock screen")
            } else if (!popUp.shownSensitive && NotificationCards.isSensitive(popUp.facts, lock)) {
                // The pop up was drawn as public and is now private: it carries text that
                // must not reach the lock screen, and the notification stays in the shade.
                logDecision(popUp.packageName, key, "pop up ended", "became private")
                endPopUp(key)
            }
        }
        // The lock screen rules of an unread row follow its channel, which may have changed, and
        // the app may have been paused.
        for (row in unread.newestFirst) {
            unread.update(row.key, facts = row.facts.withRanking(rankingForTest ?: NotificationExtractor.ranking(rankingMap, row.key)))
        }
        if (unread.removeIf { keptOutOfUnread(it.facts) != null }) {
            IslandLog.log("notif", "unread stack let go of what is no longer shown, rows=${unread.size}")
        }
        publishUnread()
        refreshShadeSoon()
    }

    override fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        val relevant = previous.callsEnabled != current.callsEnabled ||
            previous.liveNotificationsEnabled != current.liveNotificationsEnabled ||
            previous.notificationAlertsEnabled != current.notificationAlertsEnabled ||
            previous.alarmsEnabled != current.alarmsEnabled ||
            previous.recordingActivity != current.recordingActivity ||
            previous.unreadStack != current.unreadStack ||
            // Codes are only looked for while it is on, so a row may hold one found only now.
            previous.copyCodes != current.copyCodes ||
            previous.blockedPackages != current.blockedPackages ||
            previous.alwaysShowPackages != current.alwaysShowPackages
        if (relevant) reconcile()
    }

    /** Handler delays stop in deep sleep, so every activity's age is checked against the clock again. */
    override fun onScreenOn() {
        records.values.toList().forEach(::reviewStaleness)
    }

    /**
     * Rebuilds everything from what the system says is posted right now. Used on connection and
     * when a setting changes; it never raises a pop up, because none of it is news.
     */
    private fun reconcile() {
        val listener = service ?: return
        val active = try {
            listener.activeNotifications?.filterNotNull().orEmpty()
        } catch (_: RuntimeException) {
            // Access was revoked between the callback and the query, or the system is busy.
            emptyList()
        }
        val ranking = try {
            listener.currentRanking
        } catch (_: RuntimeException) {
            null
        }
        val activeKeys = active.mapTo(HashSet()) { it.key }
        IslandLog.log("notif", "reconcile posted=${active.size} activities=${records.size} popUps=${popUps.size} ranking=${ranking != null}")
        records.keys.filterNot(activeKeys::contains).forEach(::endActivity)
        seen.keys.retainAll(activeKeys)

        val settings = IslandSettingsStore.settings
        val lock = readLockScreen()
        if (lock != lockScreen) IslandLog.log("notif", "lock screen facts $lockScreen to $lock")
        lockScreen = lock
        for ((key, popUp) in popUps.entries.toList()) {
            val allowed = key in activeKeys &&
                settings.notificationAlertsEnabled &&
                !settings.isBlocked(popUp.packageName) &&
                !NotificationAdmission.hiddenWhileLocked(popUp.facts, lock)
            if (!allowed) {
                logDecision(popUp.packageName, key, "pop up ended", "no longer allowed")
                endPopUp(key)
            } else if (!popUp.shownSensitive && NotificationCards.isSensitive(popUp.facts, lock)) {
                logDecision(popUp.packageName, key, "pop up ended", "became private")
                endPopUp(key)
            }
        }
        for (sbn in active) process(sbn, rankingForTest ?: NotificationExtractor.ranking(ranking, sbn.key), fromSnapshot = true)
        // A post that says nothing new changes nobody's age, so the ages are looked at here too.
        records.values.toList().forEach(::reviewStaleness)
        val dropped = unread.removeIf { it.key !in activeKeys || keptOutOfUnread(it.facts) != null }
        if (dropped) IslandLog.log("notif", "unread stack let go of what is no longer posted or allowed, rows=${unread.size}")
        // Also for the lock: what the lock screen hides is left out of the stack while it is locked.
        publishUnread()
        refreshShadeSoon()
    }

    // endregion

    // region Admission

    private fun process(sbn: StatusBarNotification, ranking: RankingFacts, fromSnapshot: Boolean) {
        val key = sbn.key ?: return
        val packageName = sbn.packageName ?: return
        if (!fromSnapshot) seenCount++
        val extracted = NotificationExtractor.extract(sbn, ranking, findCode = IslandSettingsStore.settings.copyCodes)
        if (extracted == null) {
            logDecision(packageName, key, "ignored", "could not be read")
            endActivity(key)
            noteIgnored(packageName, "could not be read")
            return
        }
        val facts = extracted.facts
        val isNewPost = NotificationAdmission.isNewPost(seen[key], facts, fromSnapshot, extracted.alertSignature)
        remember(key, extracted.alertSignature)
        if (key in unread) refreshUnread(extracted)
        popUps[key]?.let { known ->
            // Keep the tap target current even when the update itself is not announced. The
            // buttons already on screen keep the actions they were drawn from. Nothing of the
            // post is kept for a pop up that has left the Island.
            known.facts = facts.withoutText()
            if (known.parts != null) known.parts = extracted.parts
            // A quiet repost can turn the notification private under a pop up that is still up.
            if (!known.shownSensitive && NotificationCards.isSensitive(facts, lockScreen)) {
                logDecision(packageName, key, "pop up ended", "became private")
                endPopUp(key)
            } else if (!known.fromUnread && !facts.matchesInterruptionFilter) {
                logDecision(packageName, key, "pop up ended", "silenced by Do Not Disturb")
                endPopUp(key)
            } else if (!known.fromUnread && facts.importance < NotificationFacts.IMPORTANCE_HIGH) {
                logDecision(packageName, key, "pop up ended", "not urgent enough to pop up")
                endPopUp(key)
            }
        }

        val settings = IslandSettingsStore.settings
        when (val decision = NotificationAdmission.decide(facts, settings, isNewPost, ownPackage(), lockScreen)) {
            is Decision.Activity -> {
                val record = records[key] ?: Record(key, packageName, elapsedAt(sbn.postTime)).also {
                    logDecision(
                        packageName,
                        key,
                        "activity",
                        "kind=${decision.kind} template=${decision.template} popUp=${decision.popUp} " +
                            "newPost=$isNewPost fromSnapshot=$fromSnapshot recorder=${decision.recorder}" + systemDetail(facts),
                    )
                    records[key] = it
                    shownCount++
                    IslandAppRegistry.record(packageName)
                }
                show(record, facts, extracted.parts, decision, fromSnapshot)
            }
            Decision.PopUp -> {
                logDecision(packageName, key, "pop up", "new and urgent") {
                    "importance=${facts.importance} category=${IslandLog.category(facts.category)} conversation=${facts.isConversation}"
                }
                endActivity(key)
                if (IslandStateEngine.notificationsOpen) {
                    // It is news on the open notifications card already, as in the phone's own shade.
                    popUps[key]?.let { known -> redrawIfChanged(known, extracted, ranking.smartReplies) }
                } else {
                    raisePopUp(extracted, ranking.smartReplies)
                }
            }
            is Decision.Ignore -> {
                logDecision(
                    packageName,
                    key,
                    if (key in records) "ignored, activity ended" else "ignored",
                    decision.reason,
                ) {
                    "ongoing=${facts.isOngoing} promoted=${facts.promoted} importance=${facts.importance} " +
                        "category=${IslandLog.category(facts.category)} newPost=$isNewPost canBeForced=${decision.canBeForced}" +
                        systemDetail(facts)
                }
                endActivity(key)
                // Hidden while locked covers the pop up as well as the activity.
                if (NotificationAdmission.hiddenWhileLocked(facts, lockScreen)) endPopUp(key)
                // Not news to announce, but the words may have changed under a pop up that is
                // still showing or waiting: an edit, or "This message was deleted".
                popUps[key]?.let { known -> redrawIfChanged(known, extracted, ranking.smartReplies) }
                // Listed under Activities, so the user can choose "Always show" for the app.
                if (decision.canBeForced) IslandAppRegistry.record(packageName)
                noteIgnored(packageName, decision.reason)
            }
        }
    }

    private fun show(
        record: Record,
        facts: NotificationFacts,
        parts: NotificationParts,
        decision: Decision.Activity,
        fromSnapshot: Boolean,
    ) {
        val now = SystemClock.elapsedRealtime()
        record.facts = facts
        record.parts = parts
        record.decision = decision
        if (!facts.hasChronometer) {
            record.chronometerWhen = Long.MIN_VALUE
            record.chronometerBase = null
        } else if (record.chronometerWhen != facts.whenMillis) {
            record.chronometerWhen = facts.whenMillis
            record.chronometerBase = now - (System.currentTimeMillis() - facts.whenMillis)
        }
        // Only a post that says something different proves the activity is still looked after.
        val freshness = facts.freshnessSignature
        if (record.freshness != freshness) {
            record.freshness = freshness
            record.lastChangeElapsed = now
            if (record.staleSince != null) {
                IslandLog.log("notif", "updating again ${record.packageName} ${IslandLog.keyHash(record.key)} parked=${record.parked}")
            }
            record.staleSince = null
            record.parked = false
        }
        assessStaleness(record, now)
        rebuild(record)
        logButtons(record)
        keepItsPopUpsTrue(record)
        requestImages(record)
        requestPublish(record)

        val alertId = ALERT_PREFIX + record.key
        val sourceId = SOURCE_PREFIX + record.key
        when (NotificationAdmission.alertStep(decision, facts, record.alerting)) {
            NotificationAdmission.AlertStep.RAISE_CALL -> IslandStateEngine.postAlert(
                IslandAlert(
                    id = alertId,
                    content = record.content,
                    durationMillis = CALL_POP_UP_MS,
                    // The phone is already ringing and vibrating.
                    haptic = IslandHaptic.NONE,
                    sourceId = sourceId,
                    // A call still shows over a fullscreen app set to "Important only".
                    urgent = true,
                ),
            )
            NotificationAdmission.AlertStep.RAISE_STICKY -> {
                // The card must not be for something the pill does not show yet.
                publishNow(record)
                val shown = IslandStateEngine.postAlert(
                    IslandAlert(
                        id = alertId,
                        content = record.content,
                        // The clock app is already making the noise.
                        haptic = IslandHaptic.NONE,
                        sourceId = sourceId,
                        // An alarm matters as much as a call does.
                        urgent = true,
                        untilDismissed = true,
                    ),
                )
                IslandLog.log(
                    "notif",
                    "alarm ringing ${record.packageName} ${IslandLog.keyHash(record.key)} " +
                        "fsi=${if (facts.hasFullScreenIntent) "true" else "denied"} buttons=${parts.buttons.size} alert raised=$shown",
                )
            }
            NotificationAdmission.AlertStep.DISMISS -> {
                // Answered, handed off, stopped or snoozed: the banner is no longer true.
                IslandStateEngine.dismissAlert(alertId)
            }
            NotificationAdmission.AlertStep.NONE -> if (decision.sticky && !record.alerting) {
                IslandLog.log(
                    "notif",
                    "alarm ringing ${record.packageName} ${IslandLog.keyHash(record.key)} " +
                        "fsi=${if (facts.hasFullScreenIntent) "true" else "denied"} alert not raised: silenced by Do Not Disturb",
                )
            }
        }
        record.alerting = NotificationAdmission.isAlerting(decision, facts)

        val verdict = NotificationAdmission.updateAlert(record.updateMemory, facts, decision.kind, fromSnapshot, now)
        val before = record.updateMemory
        record.updateMemory = verdict.memory
        if (verdict.alert) {
            val refused = openForUpdate(record)
            if (refused != null) {
                // An opening that did not happen does not count against the next one.
                record.updateMemory = verdict.memory.copy(lastAlertElapsed = before?.lastAlertElapsed)
            }
            IslandLog.log(
                "notif",
                "new stage ${record.packageName} ${IslandLog.keyHash(record.key)} " + (refused?.let { "not opened: $it" } ?: "opened"),
            )
        } else if (before != null && before.signature != verdict.memory.signature) {
            IslandLog.log("notif", "new stage ${record.packageName} ${IslandLog.keyHash(record.key)} not opened: ${verdict.reason}")
        }
        if (decision.kind == IslandSourceKind.NAVIGATION && !fromSnapshot) approachTurn(record, facts)
    }

    /**
     * Opens the Island for a moment as a turn comes close, see [NavigationCues.approach]. Unlike
     * a new stage, a turn that cannot be shown right now stays due: the next post is still
     * before the turn, so it tries again.
     */
    private fun approachTurn(record: Record, facts: NotificationFacts) {
        val cue = NavigationCues.parse(facts)
        val step = NavigationCues.approach(record.turnMemory, cue)
        if (!step.open) {
            record.turnMemory = step.memory
            return
        }
        val refused = openForUpdate(record)
        if (refused == null) record.turnMemory = step.memory
        // Rounded up to 50 m: enough to tell an early opening from a late one.
        val meters = cue.meters?.let { ceil(it / TURN_LOG_STEP_M).toInt() * TURN_LOG_STEP_M }
        IslandLog.log(
            "notif",
            "approaching turn ${record.packageName} ${IslandLog.keyHash(record.key)} within=${meters}m " +
                (refused?.let { "not opened: $it" } ?: "opened"),
        )
    }

    /**
     * Opens the Island for a moment because [record] reached a new stage or a turn. Returns why
     * it did not, or null when it did. A new stage that cannot be shown right now is let go,
     * not kept for later: the pill already shows it, and a late replay is worse than none.
     */
    private fun openForUpdate(record: Record): String? {
        val sourceId = SOURCE_PREFIX + record.key
        val snapshot = IslandStateEngine.snapshot
        when {
            !IslandSettingsStore.settings.alertingUpdates -> return "turned off"
            !record.facts.matchesInterruptionFilter -> return "silenced by Do Not Disturb"
            record.parked || record.staleSince != null -> return "no longer updating"
            snapshot.expandedSourceId == sourceId -> return "its card is open"
            IslandStateEngine.alerts.isNotEmpty() -> return "another pop up is up or waiting"
            IslandStateEngine.isHeld -> return "a finger is on the Island"
            // Asked before anything is changed: a pop up that will not show must not undo a swipe away.
            IslandStateEngine.priorityFloor > 0 -> return "held back by the fullscreen rule"
        }
        // Swiped away earlier: a new stage is the kind of change that brings it back.
        if (sourceId in snapshot.hiddenIds) IslandStateEngine.setHidden(sourceId, false)
        publishNow(record)
        val shown = IslandStateEngine.postAlert(
            IslandAlert(
                id = UPDATE_ALERT_PREFIX + record.key,
                // A glance, so no buttons. Pulling it down opens the activity's own card.
                content = record.content.copy(actions = emptyList()),
                durationMillis = MESSAGE_POP_UP_MS,
                // The app has already made its own sound if it wanted one.
                haptic = IslandHaptic.NONE,
                sourceId = sourceId,
            ),
        )
        return if (shown) null else "held back by the fullscreen rule"
    }

    /**
     * A pop up an activity raised keeps the content it was raised with, and an alarm's stays up
     * for a long time. Two things must not go stale under it. When the activity turns private
     * (the device locked, or the channel's lock screen choice changed) the pop up may not keep
     * showing the old text. And when the app changes or reorders its buttons, a press is sent
     * to whatever sits at that place now, so the pop up may not keep showing the old ones.
     * And one built for the lock screen, without its details, is built again whole once the
     * phone is unlocked. In each case a pop up that is still up is given the new content in
     * place, and the card behind it is published at once so both name the same buttons. One that was swiped away
     * is not brought back. Changing text alone redraws nothing: a clock app posts every second.
     */
    private fun keepItsPopUpsTrue(record: Record) {
        val sourceId = SOURCE_PREFIX + record.key
        for (alert in IslandStateEngine.alerts) {
            if (alert.sourceId != sourceId) continue
            // A glance at a new stage carries no buttons.
            val glance = alert.id.startsWith(UPDATE_ALERT_PREFIX)
            // Do Not Disturb came on under it: the activity stays, the glance that announced it goes.
            if (glance && !record.facts.matchesInterruptionFilter) {
                IslandStateEngine.dismissAlert(alert.id)
                logDecision(record.packageName, record.key, "pop up ended", "silenced by Do Not Disturb")
                continue
            }
            val becamePrivate = record.content.sensitive && !alert.content.sensitive
            val buttonsChanged = !glance && buttonsOf(alert.content) != buttonsOf(record.content)
            // Built for the lock screen, without its details, and the phone is unlocked now.
            val unlocked = alert.content.details == null && record.content.details != null
            if (!becamePrivate && !buttonsChanged && !unlocked) continue
            if (buttonsChanged) publishNow(record)
            val content = if (glance) record.content.copy(actions = emptyList()) else record.content
            // Refused by the fullscreen rule: gone is the safe side.
            if (!IslandStateEngine.postAlert(alert.copy(content = content))) IslandStateEngine.dismissAlert(alert.id)
            logDecision(
                record.packageName,
                record.key,
                "pop up redrawn",
                if (becamePrivate) "became private" else if (buttonsChanged) "buttons changed" else "no longer built for the lock screen",
            )
        }
    }

    private fun buttonsOf(content: IslandContent) = content.actions.map { Triple(it.id, it.label, it.enabled) }

    /** Publishes what the record holds at once, ahead of the pacing gap. */
    private fun publishNow(record: Record) {
        handler.removeCallbacks(record.flush)
        record.flushQueued = false
        publish(record)
    }

    /**
     * Works out whether [record] is still kept up to date, see [NotificationAdmission.staleness],
     * and sets the one timer that looks again. An activity that has been stale for
     * [NotificationAdmission.PARK_AFTER_STALE_MS] leaves the Island: its source is discarded and
     * the record is kept, so the next post that says something new brings it back. Nothing is
     * done to the notification itself.
     */
    private fun assessStaleness(record: Record, now: Long) {
        handler.removeCallbacks(record.recheck)
        val decision = record.decision
        val verdict = if (decision.sticky) {
            // Something that is going off is as alive as it gets.
            NotificationAdmission.Staleness.FRESH
        } else {
            NotificationAdmission.staleness(
                facts = record.facts,
                kind = decision.kind,
                countdownEndElapsed = record.chronometerBase.takeIf { record.facts.chronometerCountDown },
                lastChangeElapsed = record.lastChangeElapsed,
                nowElapsed = now,
            )
        }
        val key = IslandLog.keyHash(record.key)
        if (verdict.clockPassed != record.clockPassed) {
            record.clockPassed = verdict.clockPassed
            if (verdict.clockPassed) IslandLog.log("notif", "countdown passed zero ${record.packageName} $key, clock dropped")
        }
        if (!verdict.stale) {
            record.staleSince = null
            record.parked = false
        } else if (record.staleSince == null) {
            record.staleSince = now
            IslandLog.log("notif", "no longer updating ${record.packageName} $key, dimmed")
        }
        val since = record.staleSince
        if (since != null && !record.parked && now - since >= NotificationAdmission.PARK_AFTER_STALE_MS) park(record)
        // A dimmed activity still has its countdown to look at, but never later than it is parked.
        val lookAgain = if (record.parked) {
            null
        } else {
            listOfNotNull(verdict.recheckAtElapsed, since?.plus(NotificationAdmission.PARK_AFTER_STALE_MS)).minOrNull()
        }
        if (lookAgain != null) handler.postDelayed(record.recheck, (lookAgain - now).coerceAtLeast(0L) + RECHECK_SLACK_MS)
    }

    /**
     * The wall clock time [millis] on the clock that every other source dates its start with, so
     * that the engine can tell which of two activities is newer.
     */
    private fun elapsedAt(millis: Long): Long =
        SystemClock.elapsedRealtime() - (System.currentTimeMillis() - millis).coerceAtLeast(0L)

    /** The age of [record] against the clock, outside a post: its timer fired or the screen came on. */
    private fun reviewStaleness(record: Record) {
        if (records[record.key] !== record) return
        assessStaleness(record, SystemClock.elapsedRealtime())
        if (record.parked) return
        rebuild(record)
        requestPublish(record)
    }

    private fun park(record: Record) {
        record.parked = true
        handler.removeCallbacks(record.flush)
        record.flushQueued = false
        record.published = null
        IslandLog.log("notif", "still not updating ${record.packageName} ${IslandLog.keyHash(record.key)}, left the Island until its app updates it")
        // Not a hide: nothing is "hidden by you", and the next real update brings it back.
        IslandStateEngine.discard(SOURCE_PREFIX + record.key)
    }

    private fun rebuild(record: Record) {
        record.content = NotificationCards.activity(
            decision = record.decision,
            facts = record.facts,
            parts = record.parts,
            appLabel = appLabel(record.packageName, record.parts.appInfo),
            images = record.images,
            // A countdown that has passed zero would stand still at 0:00, so it is not shown.
            chronometerBase = record.chronometerBase.takeUnless { record.clockPassed && !record.decision.sticky },
            lockScreen = lockScreen,
        )
    }

    /** One picture of a notification: which icon it is loaded from and where the bitmap is kept. */
    private enum class ImageSlot(
        val idPrefix: String,
        val icon: (Record) -> Icon?,
        val get: (NotificationImages) -> Bitmap?,
        val set: (NotificationImages, Bitmap?) -> NotificationImages,
    ) {
        /** A contact photo for a call; for anything else the large icon, which a navigation app uses for the turn arrow. */
        MAIN(
            idPrefix = "",
            icon = { record ->
                val parts = record.parts
                if (record.decision.kind == IslandSourceKind.CALL) parts.personIcon ?: parts.largeIcon else parts.largeIcon
            },
            get = { it.main },
            set = { images, bitmap -> images.copy(main = bitmap) },
        ),
        PROGRESS_TRACKER(
            idPrefix = "tracker:",
            icon = { it.parts.progressTrackerIcon },
            get = { it.progressTracker },
            set = { images, bitmap -> images.copy(progressTracker = bitmap) },
        ),
        PROGRESS_START(
            idPrefix = "start:",
            icon = { it.parts.progressStartIcon },
            get = { it.progressStart },
            set = { images, bitmap -> images.copy(progressStart = bitmap) },
        ),
        PROGRESS_END(
            idPrefix = "end:",
            icon = { it.parts.progressEndIcon },
            get = { it.progressEnd },
            set = { images, bitmap -> images.copy(progressEnd = bitmap) },
        ),
    }

    /** Loads every picture the card uses. Each arrives on its own and republishes the card. */
    private fun requestImages(record: Record) {
        val loader = iconLoader()
        for (slot in ImageSlot.entries) {
            val id = slot.idPrefix + record.key
            val icon = slot.icon(record)
            if (icon == null || loader == null) {
                icons?.cancel(id)
                if (slot.get(record.images) != null) {
                    record.images = slot.set(record.images, null)
                    rebuild(record)
                }
                continue
            }
            loader.load(id, icon) { bitmap ->
                if (records[record.key] !== record) return@load
                val current = slot.get(record.images)
                // Every post carries a fresh copy of the same picture; only a different one is news.
                val unchanged = if (bitmap == null || current == null) bitmap == current else current.sameAs(bitmap)
                if (!unchanged) {
                    record.images = slot.set(record.images, bitmap)
                    rebuild(record)
                    requestPublish(record)
                }
            }
        }
    }

    /**
     * Publishes now, or once the pacing gap has passed. The delayed publish reads the record
     * when it fires, so however fast a download ticks, its final state is what ends up shown.
     */
    private fun requestPublish(record: Record) {
        if (record.parked) return
        if (isPublished(record)) {
            // Same card on screen, but the intents behind its buttons may be new.
            record.publishedParts = record.parts
            return
        }
        val wait = record.pacer.delayBefore(SystemClock.uptimeMillis())
        if (wait <= 0L) {
            publish(record)
        } else if (!record.flushQueued) {
            record.flushQueued = true
            handler.postDelayed(record.flush, wait)
        }
    }

    private fun publish(record: Record) {
        val kind = record.decision.kind
        // Same card, possibly new intents behind the same buttons: those may follow at once.
        record.publishedParts = record.parts
        if (record.parked || isPublished(record)) return
        val stale = record.staleSince != null
        val priority = if (stale) IslandPriority.STALE else record.decision.priority
        record.revision++
        record.published = record.content
        record.publishedKind = kind
        record.publishedStale = stale
        record.publishedPriority = priority
        record.pacer.published(SystemClock.uptimeMillis())
        IslandStateEngine.upsert(
            IslandSource(
                id = SOURCE_PREFIX + record.key,
                kind = kind,
                // Dimmed, and behind everything that is still alive.
                lifecycle = if (stale) IslandLifecycle.STALE else IslandLifecycle.ACTIVE,
                revision = record.revision,
                publisherId = record.packageName,
                startedAtMillis = record.startedAtMillis,
                content = record.content,
                priority = priority,
            ),
        )
    }

    /** True when the Island already shows exactly what [record] holds. */
    private fun isPublished(record: Record): Boolean =
        record.content == record.published &&
            record.decision.kind == record.publishedKind &&
            (record.staleSince != null) == record.publishedStale &&
            (if (record.staleSince != null) IslandPriority.STALE else record.decision.priority) == record.publishedPriority

    /**
     * @param smartReplies what the phone suggests as answers to this post. They go into the pop
     * up's own content, where the user's settings allow it, and are kept nowhere else: not on
     * the [PopUp] entry, which outlives the pop up, and not in the log.
     */
    private fun raisePopUp(extracted: ExtractedNotification, smartReplies: List<String> = emptyList()) {
        val facts = extracted.facts
        val key = facts.key
        val now = SystemClock.uptimeMillis()
        val known = popUps.remove(key)
        val entry = known ?: PopUp(facts.packageName, facts.withoutText())
        // Put back at the end: the one shown last is the last to be let go.
        popUps[key] = entry
        if (known == null) evictOldPopUps(key)
        if (entry.lastShownAt != Long.MIN_VALUE && now - entry.lastShownAt < POP_UP_GAP_MS) {
            // Too soon to announce it again. What is held back is the announcement, never the
            // words: a pop up that is still up or waiting is given the newer message in place.
            val up = isUp(key)
            val redrawn = (up || entry.parts != null) && redraw(entry, extracted, smartReplies, "newer post inside the gap", inPlace = up)
            logDecision(facts.packageName, key, "pop up held back", "shown ${now - entry.lastShownAt}ms ago redrawn=$redrawn")
            return
        }
        entry.lastShownAt = now
        entry.arrivedLocked = lockScreen.locked
        entry.fromUnread = false
        IslandAppRegistry.record(facts.packageName)
        shownCount++
        draw(entry, extracted, smartReplies, inPlace = false)
    }

    /** True while the pop up of the notification [key] is showing or waiting its turn. */
    private fun isUp(key: String): Boolean {
        val alertId = ALERT_PREFIX + key
        return IslandStateEngine.alerts.any { it.id == alertId }
    }

    /**
     * Old entries go first, with their pop up if one is somehow still up, so nothing is left
     * on the Island that a tap could no longer open. One whose pop up is showing or waiting is
     * only let go when every other entry is in the same position.
     */
    private fun evictOldPopUps(keep: String) {
        while (popUps.size > MAX_POP_UPS) {
            val oldest = popUps.keys.firstOrNull { it != keep && !isUp(it) } ?: popUps.keys.first { it != keep }
            IslandLog.log("notif", "pop up memory full, letting go of ${IslandLog.keyHash(oldest)} up=${isUp(oldest)}")
            endPopUp(oldest)
        }
    }

    /**
     * The app posted again under a pop up that is showing or waiting, without it being news to
     * announce. When the words differ from the ones on screen the pop up is redrawn in place.
     */
    private fun redrawIfChanged(entry: PopUp, extracted: ExtractedNotification, smartReplies: List<String>) {
        val key = extracted.facts.key
        if (entry.shownSignature == extracted.alertSignature) return
        val up = isUp(key)
        // Neither up nor about to go up, where it waits a moment for its photo: nothing to redraw.
        if (!up && entry.parts == null) return
        redraw(entry, extracted, smartReplies, "words changed", inPlace = up)
    }

    /**
     * Gives the pop up of [entry], which is showing or waiting, what the app says now: same
     * place in the queue, pulled open or not as it was, and not counted as shown again. A post
     * that says nothing at all ends it. Returns true when the pop up was redrawn.
     */
    private fun redraw(
        entry: PopUp,
        extracted: ExtractedNotification,
        smartReplies: List<String>,
        why: String,
        inPlace: Boolean,
    ): Boolean {
        val facts = extracted.facts
        if (facts.alertTitle == null && facts.alertText == null) {
            logDecision(facts.packageName, facts.key, "pop up ended", "$why, nothing left to say")
            endPopUp(facts.key)
            return false
        }
        IslandLog.log("notif", "pop up redrawn in place ${facts.packageName} ${IslandLog.keyHash(facts.key)}: $why")
        draw(entry, extracted, smartReplies, inPlace)
        return true
    }

    /**
     * Builds the pop up from [extracted] and hands it to the Island. [inPlace] is for one that
     * is already there: it is replaced at once, keeping the photo it shows. [atOnce] posts it
     * without waiting for its photo, with [photoAtHand] where there is one, for a caller that
     * acts on the pop up straight away. A photo still to come is added while the pop up is up.
     */
    private fun draw(
        entry: PopUp,
        extracted: ExtractedNotification,
        smartReplies: List<String>,
        inPlace: Boolean,
        atOnce: Boolean = false,
        photoAtHand: Bitmap? = null,
    ) {
        val facts = extracted.facts
        val key = facts.key
        val appearance = ++entry.appearance
        // A new showing has been dealt with by nobody yet.
        if (!inPlace) entry.dealtWith = false
        // The buttons on the pop up are pressed through these, so they are the ones just shown.
        entry.parts = extracted.parts
        entry.shownParts = extracted.parts
        entry.shownSensitive = NotificationCards.isSensitive(facts, extracted.parts, lockScreen)
        entry.shownSignature = extracted.alertSignature

        val parts = extracted.parts
        val label = appLabel(facts.packageName, parts.appInfo)
        val alertId = ALERT_PREFIX + key
        val lock = lockScreen
        val settings = IslandSettingsStore.settings
        // A message that arrives on a locked phone carries no answers, and gains none by being unlocked.
        val replies = NotificationCards.ReplyOptions(
            settings.quickReply, settings.suggestedReplies, smartReplies, arrivedLocked = lock.locked || entry.arrivedLocked,
        )
        if (parts.otpCode != null) IslandLog.log("notif", "code pop up ${facts.packageName} ${IslandLog.keyHash(key)}")
        parts.reply?.let { reply ->
            // Numbers only: what the app's reply button accepts and how many answers were on offer.
            IslandLog.log(
                "notif",
                "reply offered ${facts.packageName} ${IslandLog.keyHash(key)} index=${reply.index} freeForm=${reply.freeForm} " +
                    "appChoices=${reply.choiceCount} phoneSuggestions=${smartReplies.size} allowGenerated=${reply.allowGenerated} " +
                    "editFirst=${reply.editBeforeSend} locked=${lock.locked} quickReply=${settings.quickReply} " +
                    "suggestedReplies=${settings.suggestedReplies}",
            )
        }
        // The pop up is built whole, as for an unlocked phone, and marked private where it is.
        // What a locked phone may show of it is decided each time it is drawn, so a message that
        // arrives while the phone is locked can be read and pulled open once it is unlocked.
        val whole = lock.copy(locked = false)
        val post = { image: Bitmap? ->
            val glance = NotificationCards.popUp(facts, parts, label, image, whole)
            val detail = NotificationCards.popUpDetail(glance, parts, whole, replies)
            val taken = IslandStateEngine.postAlert(
                IslandAlert(
                    id = alertId,
                    content = glance,
                    detail = detail,
                    durationMillis = if (parts.otpCode != null) CODE_POP_UP_MS else MESSAGE_POP_UP_MS,
                    // The system has already buzzed for this notification.
                    haptic = IslandHaptic.NONE,
                    sourceId = SOURCE_PREFIX + key,
                ),
            )
            if (taken) {
                entry.raised = true
                entry.glance = glance.takeIf { parts.otpCode == null }
                // Let go meanwhile, where an older showing left while the photo was loading.
                if (entry.parts == null) entry.parts = parts
                if (entry.shownParts == null) entry.shownParts = parts
            } else {
                // Held back by the fullscreen rule: there is no pop up, so nothing is kept for one.
                entry.raised = false
                release(entry)
            }
        }
        val photo = senderPhoto(extracted)
        val loader = iconLoader()
        if (photoAtHand != null) {
            loader?.cancel(alertId)
            post(photoAtHand)
            return
        }
        if (photo == null || loader == null) {
            // A photo still loading for an earlier message of this conversation must not come
            // back later and put that message's words over this one.
            loader?.cancel(alertId)
            post(null)
            return
        }
        var posted = false
        if (inPlace || atOnce) {
            // The words go up at once, with the photo that is already there. Only where none
            // has arrived yet is it asked for again, and added if the pop up is still showing.
            val current = IslandStateEngine.alerts.firstOrNull { it.id == alertId }?.content?.icon
            val shown = (current as? IslandIcon.Image)?.bitmap
            posted = true
            post(shown)
            if (shown != null) {
                loader.cancel(alertId)
                return
            }
        }
        // Waiting a moment for the photo beats showing the banner and swapping its icon, but the
        // photo comes from another app and may be slow or never arrive, so the wait is short.
        val withoutPhoto = Runnable {
            if (!posted && popUps[key] === entry && entry.appearance == appearance) {
                posted = true
                post(null)
            }
        }
        if (!posted) handler.postDelayed(withoutPhoto, POP_UP_PHOTO_WAIT_MS)
        loader.load(alertId, photo) { image ->
            handler.removeCallbacks(withoutPhoto)
            if (popUps[key] !== entry || entry.appearance != appearance) return@load
            if (!posted) {
                posted = true
                post(image)
            } else if (image != null && IslandStateEngine.snapshot.alert?.id == alertId) {
                // The photo arrived late and the banner is still up: add it in place.
                post(image)
            }
        }
    }

    /**
     * [detail] with every button that would only ask for the unlock marked so, which takes it off
     * a locked phone. For the notifications card, where one can be expanded there.
     */
    private fun markWhatNeedsUnlock(detail: IslandContent, parts: NotificationParts): IslandContent = detail.copy(
        actions = detail.actions.map { button ->
            val index = actionIndex(button.id)
            val action = index?.let(parts.actions::getOrNull)
            val needsUnlock = index != null && index == parts.reply?.index || action != null && unlockReason(action, lenient = false) != null
            if (needsUnlock) button.copy(needsUnlock = true) else button
        },
    )

    /**
     * Lets go of what the pop ups that have left the Island held: the notification's intents,
     * its buttons and the ready answers its app supplied. Runs on every change of the Island.
     * A tap that still has to find its notification afterwards, such as a button pressed on a
     * locked phone and sent once it is unlocked, asks the system for it again, see [postedParts].
     */
    private fun releaseGonePopUps(snapshot: IslandSnapshot) {
        if (shade != null && !IslandStateEngine.notificationsOpen) releaseShade()
        if (popUps.isEmpty()) return
        // Pulled open to its full text, it was read on the Island. This runs inside the
        // Island's own change, so the stack follows on the next turn.
        snapshot.alert?.takeIf { snapshot.alertOpened && it.id.startsWith(ALERT_PREFIX) }?.let { alert ->
            val key = alert.id.removePrefix(ALERT_PREFIX)
            if (popUps[key]?.let { markRead(key, it) } == true) publishUnreadSoon()
        }
        var up: Set<String>? = null
        for ((key, entry) in popUps) {
            if (!entry.raised) continue
            val live = up ?: IslandStateEngine.alerts.mapTo(HashSet()) { it.id }.also { up = it }
            if (ALERT_PREFIX + key in live) continue
            entry.raised = false
            val glance = entry.glance
            val joins = glance != null && joinsUnread(entry)
            release(entry)
            IslandLog.log(
                "notif",
                "pop up left the Island ${entry.packageName} ${IslandLog.keyHash(key)}, its buttons and answers let go " +
                    "dealtWith=${entry.dealtWith} joinsUnread=$joins",
            )
            if (joins) {
                unread.add(key, entry.packageName, entry.facts, glance!!)
                IslandLog.log("notif", "unread stack took ${entry.packageName} ${IslandLog.keyHash(key)} rows=${unread.size}")
                publishUnreadSoon()
            }
        }
    }

    /**
     * The pop up [entry] of [key] showing now was read: pulled open, or sent away. It does not
     * join the unread stack when it leaves, and the row its conversation already has there goes
     * too, as the pop up showed its newest message. One the stack's own Reply brought back
     * keeps its row until it is answered. True when a row went.
     */
    private fun markRead(key: String, entry: PopUp): Boolean {
        entry.dealtWith = true
        if (entry.fromUnread || !unread.remove(key)) return false
        IslandLog.log("notif", "unread stack let go of ${IslandLog.keyHash(key)}: a later pop up of it was read, rows=${unread.size}")
        return true
    }

    /**
     * Whether the pop up of [entry], which has just left the Island, joins the unread stack: a
     * message from someone, without a code, that nobody dealt with, and that nothing in
     * [keptOutOfUnread] keeps out. A pop up its app or the phone took back never gets this far:
     * its entry is gone first.
     */
    private fun joinsUnread(entry: PopUp): Boolean =
        !entry.dealtWith && entry.shownParts?.otpCode == null && UnreadStack.isConversation(entry.facts) &&
            keptOutOfUnread(entry.facts) == null

    /**
     * Why the unread stack cannot hold a message with [facts], or null when it can: the Island
     * never shows its notification at all, as one marked secret or from an app that is blocked
     * or paused, or the stack is off. [facts] may be without text. Asked as a pop up leaves and
     * again whenever any of it can change, so a row goes as soon as one of these holds.
     */
    private fun keptOutOfUnread(facts: NotificationFacts): String? {
        val settings = IslandSettingsStore.settings
        return NotificationAdmission.neverShown(facts, settings, ownPackage()) ?: when {
            !settings.unreadStack || !settings.notificationAlertsEnabled -> "the stack is off"
            else -> null
        }
    }

    private fun release(entry: PopUp) {
        entry.parts = null
        entry.shownParts = null
        entry.glance = null
    }

    /**
     * The parts of the notification [key] as it is posted right now, asked from the system. For
     * a tap on a pop up whose own copy was let go when it left the Island. Null when the
     * notification is gone or cannot be read.
     */
    private fun postedParts(key: String): NotificationParts? = postedNow(key)?.first?.parts

    /** The notification [key] as it is posted right now, read whole, with its ranking. Null when it is gone. */
    private fun postedNow(key: String): Pair<ExtractedNotification, RankingFacts>? {
        val sbn = try {
            postedForTest?.invoke(key) ?: service?.getActiveNotifications(arrayOf(key))?.firstOrNull { it?.key == key }
        } catch (_: RuntimeException) {
            null
        } ?: return null
        val ranking = rankingForTest ?: try {
            NotificationExtractor.ranking(service?.currentRanking, key)
        } catch (_: RuntimeException) {
            return null
        }
        val extracted = NotificationExtractor.extract(sbn, ranking, findCode = IslandSettingsStore.settings.copyCodes) ?: return null
        return extracted to ranking
    }

    // endregion

    // region Endings

    private fun forget(key: String) {
        endActivity(key)
        endPopUp(key)
        seen.remove(key)
        loggedDecisions.remove(key)
        // Read in its app, or cleared from the shade: it is not unread any more.
        if (unread.remove(key)) {
            IslandLog.log("notif", "unread stack let go of ${IslandLog.keyHash(key)}: its notification is gone, rows=${unread.size}")
            publishUnread()
        }
    }

    /** Notification keys are reused, so the activity is discarded outright, not tombstoned. */
    private fun endActivity(key: String) {
        val record = records.remove(key) ?: return
        IslandLog.log(
            "notif",
            "activity ended ${record.packageName} ${IslandLog.keyHash(key)} alerting=${record.alerting} parked=${record.parked}",
        )
        handler.removeCallbacks(record.flush)
        handler.removeCallbacks(record.recheck)
        ImageSlot.entries.forEach { icons?.cancel(it.idPrefix + key) }
        IslandStateEngine.discard(SOURCE_PREFIX + key)
    }

    private fun endPopUp(key: String) {
        popUps.remove(key)
        icons?.cancel(ALERT_PREFIX + key)
        IslandStateEngine.dismissAlert(ALERT_PREFIX + key)
    }

    // endregion

    // region Taps

    override fun performAction(sourceId: String, actionId: String): Boolean {
        if (sourceId == UNREAD_ID) return performUnreadAction(actionId)
        if (sourceId == SHADE_ID) return performShadeAction(actionId)
        val key = sourceId.removePrefix(SOURCE_PREFIX)
        val record = records[key] ?: return performPopUpAction(key, actionId)
        // Only a button that is on the card right now can be pressed.
        // A paced update may already sit in the record; the card still shows the published one.
        val shown = record.published ?: record.content
        val parts = record.publishedParts ?: record.parts
        if (shown.actions.none { it.id == actionId && it.enabled }) {
            return pressed(record.packageName, key, actionId, parts, sent = false, why = "not on the card")
        }
        val context = service ?: appContext
            ?: return pressed(record.packageName, key, actionId, parts, sent = false, why = "no context")
        val intent = when (actionId) {
            NotificationCards.ACTION_ANSWER -> parts.answerIntent
            NotificationCards.ACTION_DECLINE -> parts.declineIntent
            NotificationCards.ACTION_HANG_UP -> parts.hangUpIntent
            else -> {
                val action = actionIndex(actionId)?.let(parts.actions::getOrNull)
                    ?: return pressed(record.packageName, key, actionId, parts, sent = false, why = "no such action")
                // The app may have put another button in this place since the card was drawn.
                if (!NotificationCards.isSameButton(shown, actionId, parts)) {
                    return pressed(record.packageName, key, actionId, parts, sent = false, why = "another button is there now")
                }
                if (isLocked(context)) {
                    // A call and an alarm are dealt with from the lock screen, like in the shade:
                    // their own screens show over it. Only what the app marks as needing the
                    // unlock waits for it there.
                    val lenient = record.decision.kind == IslandSourceKind.CALL || record.decision.sticky
                    unlockReason(action, lenient)?.let { why ->
                        return deferUntilUnlocked(record.packageName, key, actionId, parts, why)
                    }
                }
                action.actionIntent
            }
        }
        return pressed(record.packageName, key, actionId, parts, sent = IslandIntents.send(context, intent))
    }

    /**
     * A button on a pop up that was pulled open, or the Copy button of one with a code, which
     * is there at a glance too. The pop up has done its job once it is pressed.
     */
    private fun performPopUpAction(key: String, actionId: String): Boolean {
        val popUp = popUps[key] ?: return false
        val alertId = ALERT_PREFIX + key
        // A pop up that has left the Island has no buttons to press.
        val parts = popUp.shownParts ?: return false
        if (actionId == NotificationCards.ACTION_COPY_CODE) {
            val showing = IslandStateEngine.snapshot.takeIf { it.alert?.id == alertId }?.alertContent
            if (showing == null || showing.actions.none { it.id == actionId && it.enabled }) {
                return codeCopied(popUp.packageName, key, copied = false, why = "not on the pop up")
            }
            return copyCode(popUp.packageName, key, parts.otpCode, afterUnlock = false)
        }
        // Only a button that is on the pop up right now can be pressed.
        val shown = IslandStateEngine.snapshot.alert?.takeIf { it.id == alertId }?.detail
        if (shown == null || shown.actions.none { it.id == actionId && it.enabled }) {
            return pressed(popUp.packageName, key, actionId, parts, sent = false, why = "not on the pop up", popUp = true)
        }
        val context = service ?: appContext
            ?: return pressed(popUp.packageName, key, actionId, parts, sent = false, why = "no context", popUp = true)
        val index = actionIndex(actionId)
        val action = index?.let(parts.actions::getOrNull)
            ?: return pressed(popUp.packageName, key, actionId, parts, sent = false, why = "no such action", popUp = true)
        if (!NotificationCards.isSameButton(shown, actionId, parts)) {
            return pressed(popUp.packageName, key, actionId, parts, sent = false, why = "another button is there now", popUp = true)
        }
        if (parts.reply?.index == index) {
            // The reply button wants words. A press only gets this far when the field to type
            // them in could not be opened here (see IslandInteractor.beginReply), so it leads
            // to the conversation in its app, where they can be typed. Behind a lock screen
            // that is no use, so there the phone asks for the unlock first.
            val sourceId = SOURCE_PREFIX + key
            if (isLocked(context)) {
                val asked = unlock("reply ${IslandLog.keyHash(key)}") { open(sourceId) }
                return pressed(
                    popUp.packageName, key, actionId, parts, sent = false, popUp = true,
                    why = if (asked) "reply opens the app, waits for unlock" else "reply opens the app, needs the phone unlocked",
                )
            }
            return pressed(popUp.packageName, key, actionId, parts, sent = open(sourceId), why = "reply opens the app", popUp = true)
        }
        if (isLocked(context)) {
            unlockReason(action, lenient = false)?.let { why ->
                return deferUntilUnlocked(popUp.packageName, key, actionId, parts, why, popUp = true)
            }
        }
        val sent = IslandIntents.send(context, action.actionIntent)
        if (sent) {
            popUp.dealtWith = true
            IslandStateEngine.dismissAlert(alertId)
        }
        return pressed(popUp.packageName, key, actionId, parts, sent, popUp = true)
    }

    /**
     * Puts [code] on the clipboard, marked as private so the phone does not show it in its
     * clipboard preview, then lets the pop up say Copied and leave, or its expanded row say so for
     * as long. Never on a locked phone:
     * there the phone asks for the unlock first, and the code is copied once it is unlocked.
     */
    private fun copyCode(packageName: String, key: String, code: OtpCode?, afterUnlock: Boolean): Boolean {
        if (code == null) return codeCopied(packageName, key, copied = false, why = "no code")
        if (!IslandSettingsStore.settings.copyCodes) return codeCopied(packageName, key, copied = false, why = "Copy codes is off")
        val context = service ?: appContext ?: return codeCopied(packageName, key, copied = false, why = "no context")
        if (isLocked(context)) {
            if (afterUnlock) return codeCopied(packageName, key, copied = false, why = "after unlock: still locked")
            val asked = unlock("copy code ${IslandLog.keyHash(key)}") { copyCodeAfterUnlock(key) }
            return codeCopied(packageName, key, copied = false, why = if (asked) "waits for unlock" else "needs the phone unlocked")
        }
        if (!putOnClipboard(context, code)) return codeCopied(packageName, key, copied = false, why = "the clipboard refused it")
        sayCopiedAndLeave(ALERT_PREFIX + key)
        sayCopiedOnRow(key)
        return codeCopied(packageName, key, copied = true, why = if (afterUnlock) "after unlock" else null)
    }

    /** The pop up may have left while the phone was unlocked. Its notification is what counts. */
    private fun copyCodeAfterUnlock(key: String) {
        val popUp = popUps[key]
        if (popUp == null) {
            IslandLog.log("notif", "code ${IslandLog.keyHash(key)} not copied after unlock: its notification is gone")
            return
        }
        copyCode(popUp.packageName, key, (popUp.shownParts ?: postedParts(key))?.otpCode, afterUnlock = true)
    }

    private fun putOnClipboard(context: Context, code: OtpCode): Boolean {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText("Code", code.value)
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        return try {
            clipboard.setPrimaryClip(clip)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    /** The pop up [alertId], showing or waiting, says Copied for a moment and then goes. */
    private fun sayCopiedAndLeave(alertId: String) {
        val alert = IslandStateEngine.alerts.firstOrNull { it.id == alertId } ?: return
        // A sender's photo still on its way would put the pop up back as it was, Copy and all.
        icons?.cancel(alertId)
        val copied = alert.copy(
            content = NotificationCards.copied(alert.content),
            detail = alert.detail?.let(NotificationCards::copied),
            durationMillis = COPIED_MS,
        )
        if (!IslandStateEngine.postAlert(copied)) return
        handler.postDelayed({ IslandStateEngine.dismissAlerts { it === copied } }, COPIED_MS)
    }

    private fun sayCopiedOnRow(key: String) {
        val shade = shade?.takeIf { it.expanded == key } ?: return
        shade.copied = key
        refreshShade()
        handler.postDelayed({
            if (shade.copied == key) shade.copied = null
            if (this.shade === shade) refreshShade()
        }, COPIED_MS)
    }

    /** One line for a press of Copy: whether the code went and why not. Never the code. */
    private fun codeCopied(packageName: String, key: String, copied: Boolean, why: String?): Boolean {
        IslandLog.log("notif", "code ${if (copied) "copied" else "not copied"} $packageName ${IslandLog.keyHash(key)}" + (why?.let { " ($it)" } ?: ""))
        return copied
    }

    /**
     * Stands in for [IslandRuntime.requestUnlock] in unit tests. Takes what is asked for, as
     * the debug report names it, and what to do once the phone is unlocked.
     */
    @Volatile
    internal var unlockForTest: ((String, () -> Unit) -> Boolean)? = null

    private fun unlock(what: String, then: () -> Unit): Boolean =
        unlockForTest?.invoke(what, then) ?: IslandRuntime.requestUnlock(what, then = then)

    /**
     * Why pressing [action] on a locked phone has to wait for the unlock, or null when it may
     * go at once, the way a notification's button behaves in the shade:
     *
     * - The app says the button needs the user to be authenticated (Android 12 on).
     * - The button opens a screen (Android 12 on, where this can be asked), which would open
     *   behind the lock screen. Not for a call or a ringing alarm ([lenient]), whose own
     *   screens show over it.
     *
     * A button that sends a broadcast or starts a service goes at once: decline, stop, pause.
     */
    private fun unlockReason(action: Notification.Action, lenient: Boolean): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            when {
                action.isAuthenticationRequired -> "its app asks for the unlock"
                !lenient && action.actionIntent?.isActivity == true -> "it opens a screen"
                else -> null
            }
        } catch (_: RuntimeException) {
            // The sender of the intent can no longer be asked. Unlocking first is the safe side.
            "it cannot be asked"
        }
    }

    /**
     * Brings up the phone's unlock prompt for a press that has to wait for it, and reports the
     * press as not sent. What runs after the unlock holds the notification's key, the button's
     * place and a hash of its label: no intent and no text. It looks the button up again in
     * whatever the app has posted by then, see [pressAfterUnlock].
     */
    private fun deferUntilUnlocked(
        packageName: String,
        key: String,
        actionId: String,
        parts: NotificationParts,
        why: String,
        popUp: Boolean = false,
    ): Boolean {
        val index = actionIndex(actionId)
        val label = parts.buttons.firstOrNull { it.index == index }?.label.hashCode()
        val asked = unlock("button ${IslandLog.keyHash(key)} $actionId") { pressAfterUnlock(key, actionId, label) }
        return pressed(
            packageName, key, actionId, parts, sent = false, popUp = popUp,
            why = if (asked) "waits for unlock: $why" else "needs the phone unlocked: $why",
        )
    }

    /**
     * The phone was unlocked for the button [actionId] of the notification [key]. The app may
     * have posted again while the PIN was typed, so the button is looked up afresh: it is only
     * pressed when the notification is still there and still has a button with the same words
     * ([labelHash]) at that place. A pop up may have left the screen by now; its notification
     * is what counts.
     */
    internal fun pressAfterUnlock(key: String, actionId: String, labelHash: Int): Boolean {
        val record = records[key]
        val popUp = popUps[key]
        val packageName = record?.packageName ?: popUp?.packageName
        // The pop up's own copy is let go when it leaves the Island, so the notification is asked for again.
        val parts = record?.parts ?: popUp?.let { it.parts ?: postedParts(key) }
        if (packageName == null || parts == null) {
            IslandLog.log("notif", "button ${IslandLog.keyHash(key)} $actionId not sent after unlock: its notification is gone")
            return false
        }
        val after = { sent: Boolean, why: String -> pressed(packageName, key, actionId, parts, sent, why, popUp = record == null) }
        val index = actionIndex(actionId) ?: return after(false, "after unlock: no such action")
        val button = parts.buttons.firstOrNull { it.index == index }
        if (button == null || button.label.hashCode() != labelHash) return after(false, "after unlock: no longer offered")
        if (record != null && record.parked) return after(false, "after unlock: its activity left the Island")
        val context = service ?: appContext ?: return after(false, "after unlock: no context")
        if (isLocked(context)) return after(false, "after unlock: still locked")
        val sent = IslandIntents.send(context, parts.actions.getOrNull(index)?.actionIntent)
        if (sent && record == null) {
            popUp?.dealtWith = true
            IslandStateEngine.dismissAlert(ALERT_PREFIX + key)
        }
        return after(sent, "after unlock")
    }

    /**
     * Sends [text] as the answer to the message pop up [sourceId] through its app's own reply
     * button, and never from a locked phone. A ready answer ([fromChoice]) has to be one of
     * those the pop up is showing right now, word for word. A typed answer is only taken while
     * the pop up's reply field is open and its app takes typed text; it is sent as typed, less
     * the blanks around it, and is never kept or logged here.
     *
     * It travels the way an answer given in the shade does: as a result added to the button's
     * intent, marked as a chosen answer or as typed text. Nothing is cancelled or marked read
     * from here; the messaging app does with its notification what it does after any reply.
     */
    override fun reply(sourceId: String, actionId: String, text: String, fromChoice: Boolean): Boolean {
        if (sourceId == SHADE_ID) return replyFromShade(actionId, text, fromChoice)
        val key = sourceId.removePrefix(SOURCE_PREFIX)
        val popUp = popUps[key] ?: return false
        val alertId = ALERT_PREFIX + key
        val refuse = { why: String -> replied(popUp.packageName, key, fromChoice, sent = false, why = why) }
        val snapshot = IslandStateEngine.snapshot
        val offered = snapshot.alert?.takeIf { it.id == alertId && snapshot.alertOpened }?.detail?.reply
        if (offered == null || offered.actionId != actionId) return refuse("not on the pop up")
        val context = service ?: appContext ?: return refuse("no context")
        if (isLocked(context)) return refuse("the phone is locked")
        val answer = if (fromChoice) text else text.trim()
        if (fromChoice) {
            if (text !in offered.suggestions) return refuse("not one of the answers shown")
            // Such an answer goes into the reply field first and is then sent as typed text.
            if (offered.editBeforeSend) return refuse("its app wants ready answers edited first")
        } else {
            if (!offered.freeForm) return refuse("its app takes no typed text")
            if (!snapshot.composing) return refuse("no reply field is open")
            if (answer.isEmpty()) return refuse("nothing typed")
        }
        val parts = popUp.shownParts ?: return refuse("the pop up has left")
        val index = actionIndex(actionId)
        if (index == null || parts.reply?.index != index) return refuse("no such reply button")
        val action = parts.actions.getOrNull(index) ?: return refuse("no such action")
        val input = NotificationExtractor.replyInput(action) ?: return refuse("no text input")
        val sent = sendAnswer(context, action, input, answer, fromChoice)
        if (sent) {
            popUp.dealtWith = true
            IslandStateEngine.dismissAlert(alertId)
            // Answered: it is not unread any more.
            if (unread.remove(key)) publishUnread()
        }
        return replied(popUp.packageName, key, fromChoice, sent)
    }

    private fun sendAnswer(context: Context, action: Notification.Action, input: RemoteInput, answer: String, fromChoice: Boolean): Boolean = try {
        val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val results = Bundle().apply { putCharSequence(input.resultKey, answer) }
        RemoteInput.addResultsToIntent(action.remoteInputs, fill, results)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            RemoteInput.setResultsSource(fill, if (fromChoice) RemoteInput.SOURCE_CHOICE else RemoteInput.SOURCE_FREE_FORM_INPUT)
        }
        IslandIntents.send(context, action.actionIntent, fill)
    } catch (_: RuntimeException) {
        false
    }

    /** One line per answer for the debug report: who it went to and how, never what it said. */
    private fun replied(packageName: String, key: String, fromChoice: Boolean, sent: Boolean, why: String? = null): Boolean {
        IslandLog.log(
            "notif",
            "reply $packageName ${IslandLog.keyHash(key)} via ${if (fromChoice) "choice" else "typed"} sent=$sent" +
                (if (why != null) " ($why)" else ""),
        )
        return sent
    }

    /**
     * One line for the debug report whenever the buttons of a call or of the screen recorder
     * change: how many the app offered, which of them carry a picture, and how many the card
     * draws. It answers "does my phone app offer Speaker and Mute at all". Never a label.
     */
    private fun logButtons(record: Record) {
        val recorder = record.decision.recorder
        if (!recorder && record.decision.kind != IslandSourceKind.CALL) return
        val parts = record.parts
        val line = "offered=${parts.actions.size} usable=${parts.buttons.size} " +
            "icons=${parts.buttons.joinToString("") { if (it.hasIcon) "1" else "0" }.ifEmpty { "none" }} " +
            "callStyle=${record.facts.isCallStyle} ringing=${record.facts.isRinging} drawn=${record.content.actions.size}"
        if (record.loggedButtons == line.hashCode()) return
        record.loggedButtons = line.hashCode()
        IslandLog.log("notif", "${if (recorder) "recorder" else "call"} buttons ${record.packageName} ${IslandLog.keyHash(record.key)} $line")
    }

    /**
     * What the system's own interface posted on, for the debug report: the channel is a name
     * Android's developers chose, the same on every phone of a build, and it is how the screen
     * recorder is told apart. Empty for every other app, whose channel names are its own business.
     */
    private fun systemDetail(facts: NotificationFacts): String =
        if (facts.packageName == NotificationAdmission.SYSTEM_UI) {
            " channel=${facts.channelId} chronometer=${facts.hasChronometer} actions=${facts.actionCount}"
        } else {
            ""
        }

    /** The place in Notification.actions that an "action:<index>" ID names. Null for any other ID. */
    private fun actionIndex(actionId: String): Int? =
        actionId.takeIf { it.startsWith(NotificationCards.ACTION_PREFIX) }?.removePrefix(NotificationCards.ACTION_PREFIX)?.toIntOrNull()

    /**
     * One line per pressed button for the debug report, and the answer handed back to the press.
     * It names the app, the notification by hash, which button by its place and what the app
     * said the button does as a number. Never the label: that is the other app's wording.
     */
    private fun pressed(
        packageName: String,
        key: String,
        actionId: String,
        parts: NotificationParts,
        sent: Boolean,
        why: String? = null,
        popUp: Boolean = false,
    ): Boolean {
        val index = actionIndex(actionId)
        val semantic = parts.buttons.firstOrNull { it.index == index }?.semantic
        IslandLog.log(
            "notif",
            "button $packageName ${IslandLog.keyHash(key)} " +
                (if (index != null) "index=$index semantic=${semantic ?: "none"}" else "call=$actionId") +
                (if (popUp) " popUp=true" else "") + " sent=$sent" + (if (why != null) " ($why)" else ""),
        )
        return sent
    }

    override fun open(sourceId: String): Boolean {
        val key = sourceId.removePrefix(SOURCE_PREFIX)
        val record = records[key]
        val popUp = popUps[key]
        val row = unread.row(key)
        val packageName = record?.packageName ?: popUp?.packageName ?: row?.packageName ?: return false
        val parts = record?.parts ?: popUp?.parts ?: if (popUp != null || row != null) postedParts(key) else null
        return open(key, packageName, parts, flags = record?.facts?.flags ?: popUp?.facts?.flags ?: row?.facts?.flags ?: 0)
    }

    private fun open(key: String, packageName: String, parts: NotificationParts?, flags: Int): Boolean {
        val context = service ?: appContext ?: return false
        val autoCancel = flags and Notification.FLAG_AUTO_CANCEL != 0
        val opened = IslandIntents.send(context, parts?.contentIntent) || IslandIntents.launchPackage(context, packageName)
        IslandLog.log(
            "notif",
            "open $packageName ${IslandLog.keyHash(key)} opened=$opened hasIntent=${parts?.contentIntent != null} " +
                "autoCancel=$autoCancel",
        )
        if (opened) {
            popUps[key]?.dealtWith = true
            IslandStateEngine.dismissAlert(ALERT_PREFIX + key)
            // Opened, from wherever: it is not unread any more.
            if (unread.remove(key)) publishUnread()
            if (autoCancel) cancel(key)
        }
        return opened
    }

    override fun dismissedByUser(sourceId: String, alertId: String) {
        val key = sourceId.removePrefix(SOURCE_PREFIX)
        if (alertId != ALERT_PREFIX + key) return
        val entry = popUps[key] ?: return
        if (markRead(key, entry)) publishUnread()
    }

    // endregion

    // region Unread stack

    /** [publishUnread] on the next turn, for a caller inside the Island's own change. */
    private fun publishUnreadSoon() {
        if (unreadQueued) return
        unreadQueued = true
        handler.post(publishUnreadLater)
    }

    /**
     * Puts the unread stack on the Island as it should be now, or takes it away when it has no
     * row left to show. On a locked phone a row whose notification the lock screen hides is
     * left out until the phone is unlocked, and each row is marked private by the lock screen
     * rules that hold now. Safe to call at any time: an unchanged stack is not published again.
     */
    private fun publishUnread() {
        handler.removeCallbacks(publishUnreadLater)
        unreadQueued = false
        val lock = lockScreen
        val content = unread.content(
            shows = { !NotificationAdmission.hiddenWhileLocked(it.facts, lock) },
            sensitive = { NotificationCards.isSensitive(it.facts, lock) },
        )
        if (content == unreadShown) return
        val was = unreadShown
        unreadShown = content
        if (content == null) {
            IslandLog.log("notif", "unread stack gone, rows=${unread.size} locked=${lock.locked}")
            IslandStateEngine.discard(UNREAD_ID)
            return
        }
        if (was == null) unreadSince = System.currentTimeMillis()
        IslandLog.log("notif", "unread stack shows rows=${content.unread.size} of ${unread.size} locked=${lock.locked}")
        IslandStateEngine.upsert(
            IslandSource(
                id = UNREAD_ID,
                kind = IslandSourceKind.UNREAD,
                lifecycle = IslandLifecycle.ACTIVE,
                revision = ++unreadRevision,
                publisherId = ownPackage().ifBlank { "unread" },
                startedAtMillis = unreadSince,
                content = content,
            ),
        )
    }

    /**
     * The notification of an unread row was posted again: the row shows what it says now, in
     * its place. The row goes instead when the post could not join the stack: when
     * [keptOutOfUnread] keeps it out, as one now marked secret, when it has nothing left to say,
     * as a message taken back, and when it has a one time code, which the stack would show on a
     * locked phone by the app's own rules. The photo the row has stays unless the post brings
     * none at all.
     */
    private fun refreshUnread(extracted: ExtractedNotification) {
        val facts = extracted.facts
        val row = unread.row(facts.key) ?: return
        val gone = keptOutOfUnread(facts) ?: when {
            facts.alertTitle == null && facts.alertText == null -> "nothing left to say"
            extracted.parts.otpCode != null -> "it now has a code"
            else -> null
        }
        if (gone != null) {
            unread.remove(facts.key)
            IslandLog.log("notif", "unread stack let go of ${IslandLog.keyHash(facts.key)}: $gone, rows=${unread.size}")
            publishUnread()
            return
        }
        val photo = (row.content.icon as? IslandIcon.Image)?.bitmap?.takeIf { extracted.parts.largeIcon != null }
        val content = NotificationCards.popUp(facts, extracted.parts, appLabel(facts.packageName, extracted.parts.appInfo), photo, lockScreen.copy(locked = false))
        if (unread.update(facts.key, facts.withoutText(), content)) publishUnread()
    }

    /** Clear, Reply, or a tap on a row of the unread stack. Only what the stack on screen offers. */
    private fun performUnreadAction(actionId: String): Boolean {
        val shown = unreadShown ?: return unreadPressed(actionId, done = false, why = "no unread stack")
        return when {
            actionId == UnreadStack.ACTION_CLEAR -> {
                if (shown.actions.none { it.id == actionId }) return unreadPressed(actionId, done = false, why = "not on the card")
                unread.clear()
                publishUnread()
                unreadPressed(actionId, done = true)
            }
            actionId.startsWith(UnreadStack.REPLY_PREFIX) -> {
                if (shown.actions.none { it.id == actionId }) return unreadPressed(actionId, done = false, why = "not on the card")
                replyFromUnread(actionId.removePrefix(UnreadStack.REPLY_PREFIX))
            }
            shown.unread.any { it.id == actionId } -> openFromUnread(actionId)
            else -> unreadPressed(actionId, done = false, why = "not on the card")
        }
    }

    /**
     * Opens the conversation of the row [rowId] in its app, and closes the card, which has done
     * its job. On a locked phone the phone asks for the unlock first.
     */
    private fun openFromUnread(rowId: String): Boolean {
        val row = unread.byId(rowId) ?: return unreadPressed(rowId, done = false, why = "no longer in the stack")
        val context = service ?: appContext ?: return unreadPressed(rowId, done = false, why = "no context")
        if (isLocked(context)) {
            val asked = unlock("open unread ${IslandLog.keyHash(row.key)}") { openFromUnread(rowId) }
            return unreadPressed(rowId, done = false, why = if (asked) "waits for unlock" else "needs the phone unlocked")
        }
        val opened = open(SOURCE_PREFIX + row.key)
        if (opened) IslandStateEngine.collapse()
        return unreadPressed(rowId, opened)
    }

    /**
     * Brings the message of the row [rowId] back as its pop up, pulled open, for an answer: the
     * same pop up, ready answers, Reply button and all, that it was when it arrived, and the one
     * a press of its own Reply button opens the field on. Where it cannot be answered from here,
     * because its app takes no answer or Reply from pop ups is off, the conversation opens in its
     * app instead. It stays in the stack until it is answered.
     */
    private fun replyFromUnread(rowId: String): Boolean {
        val row = unread.byId(rowId) ?: return unreadPressed(rowId, done = false, why = "no longer in the stack")
        val context = service ?: appContext ?: return unreadPressed(rowId, done = false, why = "no context")
        // Never drawn on a locked phone, so a press cannot come from one; it is refused all the same.
        if (isLocked(context)) return unreadPressed(rowId, done = false, why = "the phone is locked")
        val (extracted, ranking) = postedNow(row.key) ?: return unreadPressed(rowId, done = false, why = "its notification is gone")
        if (!IslandSettingsStore.settings.quickReply || extracted.parts.reply == null) {
            IslandLog.log("notif", "unread reply ${row.packageName} ${IslandLog.keyHash(row.key)} opens the app: quickReply=${IslandSettingsStore.settings.quickReply}")
            return openFromUnread(rowId)
        }
        IslandStateEngine.collapse()
        val opened = bringBack(extracted, ranking.smartReplies, photo = (row.content.icon as? IslandIcon.Image)?.bitmap)
        return unreadPressed(rowId, done = isUp(row.key), why = "pulled open=$opened")
    }

    /**
     * Puts the pop up of a posted notification on the Island because the user asked for it,
     * pulled open: its whole text, its buttons and its answers. True when it is pulled open.
     */
    private fun bringBack(extracted: ExtractedNotification, smartReplies: List<String>, photo: Bitmap?): Boolean {
        val facts = extracted.facts
        val key = facts.key
        val entry = popUps.remove(key) ?: PopUp(facts.packageName, facts.withoutText())
        popUps[key] = entry
        evictOldPopUps(key)
        entry.facts = facts.withoutText()
        entry.lastShownAt = SystemClock.uptimeMillis()
        // It carries its answers whenever it first arrived, but never on a locked phone.
        entry.arrivedLocked = lockScreen.locked
        entry.fromUnread = true
        draw(entry, extracted, smartReplies, inPlace = false, atOnce = true, photoAtHand = photo)
        return IslandStateEngine.openAlert(ALERT_PREFIX + key)
    }

    /** One line per press on the unread stack: which row by its ID, a number, and whether it did anything. */
    private fun unreadPressed(actionId: String, done: Boolean, why: String? = null): Boolean {
        IslandLog.log("notif", "unread $actionId done=$done" + (why?.let { " ($it)" } ?: ""))
        return done
    }

    // endregion

    // region Notifications card

    /**
     * Opens the card with the phone's notifications, on a locked phone those its lock screen
     * lists. Returns false when there is none to list, and when something else is on the Island.
     */
    fun openNotifications(): Boolean {
        if (service == null || shade != null) return false
        catchUpWithLock()
        shade = NotificationShade()
        refreshShade()
        val opened = IslandStateEngine.notificationsOpen
        if (!opened) releaseShade()
        IslandLog.log("notif", "notifications card opened=$opened rows=${shade?.rows?.size ?: 0}")
        return opened
    }

    /** Reads everything again when the phone locked or unlocked and no broadcast has said so yet. True when it had. */
    private fun catchUpWithLock(): Boolean {
        if (readLockScreen() == lockScreen) return false
        reconcile()
        return true
    }

    private fun releaseShade() {
        handler.removeCallbacks(refreshShadeLater)
        shade?.photos?.keys?.forEach { icons?.cancel(SHADE_ID + it) }
        shade = null
    }

    /** One look at the shade for however many posts arrive together. */
    private fun refreshShadeSoon() {
        if (shade == null) return
        handler.removeCallbacks(refreshShadeLater)
        handler.post(refreshShadeLater)
    }

    /**
     * Lists what is posted right now: the notifications whose apps the status bar counts, in the
     * same order, less those of an app the user keeps off the Island and of a paused one. On a
     * locked phone a private one says which app it is from and nothing else, as its pop up does.
     * The card closes when none is left.
     */
    private fun refreshShade() {
        val shade = shade ?: return
        val before = shade.content
        shade.show(readShade(shade), lockScreen.locked)
        val content = shade.content
        if (content == null) {
            IslandStateEngine.setNotifications(null)
        } else if (content != before) {
            IslandStateEngine.setNotifications(
                IslandSource(
                    id = SHADE_ID,
                    kind = IslandSourceKind.SYSTEM,
                    lifecycle = IslandLifecycle.ACTIVE,
                    revision = ++shadeRevision,
                    publisherId = ownPackage().ifBlank { "notifications" },
                    startedAtMillis = 0L,
                    content = content,
                ),
            )
        }
    }

    private fun readShade(shade: NotificationShade): List<NotificationShade.Item> {
        val listener = service ?: return emptyList()
        val lock = lockScreen
        val posted = try {
            listener.activeNotifications?.filterNotNull().orEmpty().associateBy { it.key }
        } catch (_: RuntimeException) {
            emptyMap()
        }
        val rankings = try {
            listener.currentRanking
        } catch (_: RuntimeException) {
            null
        }
        val settings = IslandSettingsStore.settings
        return StatusBarReplacement.notifications(lock).mapNotNull { key ->
            val sbn = posted[key] ?: return@mapNotNull null
            // On a lock screen a code makes a message private, whether or not it offers Copy.
            val ranking = rankingForTest ?: NotificationExtractor.ranking(rankings, key)
            val extracted = NotificationExtractor.extract(sbn, ranking, findCode = lock.locked || settings.copyCodes) ?: return@mapNotNull null
            val facts = extracted.facts
            if (settings.isBlocked(facts.packageName) || facts.isSuspended || NotificationAdmission.hiddenWhileLocked(facts, lock)) return@mapNotNull null
            val label = appLabel(facts.packageName, extracted.parts.appInfo)
            val hidden = lock.locked && NotificationCards.hiddenOnLockScreen(facts, extracted.parts, lock)
            val photo = if (hidden) null else photoFor(shade, extracted)
            val content = NotificationCards.listed(facts, extracted.parts, label, photo, lock)
            NotificationShade.Item(
                key = key,
                app = "${facts.packageName}|${sbn.user}",
                group = sbn.groupKey,
                summary = facts.isGroupSummary,
                postedAt = sbn.postTime,
                clearable = facts.isClearable && !hidden,
                private = NotificationCards.isSensitive(facts, extracted.parts, lock),
                content = content,
                open = if (key == shade.expanded && !hidden) expanded(content, extracted.parts, ranking, copied = key == shade.copied) else null,
                waits = stillWaits(sentFromShade, key, sbn.postTime),
            )
        }
    }

    /** [listed], a row of the card, as it is once expanded: with its buttons and what it can be answered with. */
    private fun expanded(listed: IslandContent, parts: NotificationParts, ranking: RankingFacts, copied: Boolean): IslandContent {
        val own = listed.copy(actions = NotificationCards.ownActions(parts)).let { if (copied) NotificationCards.copied(it) else it }
        return NotificationCards.popUpDetail(own, parts, lockScreen, replyOptions(ranking))?.let { markWhatNeedsUnlock(it, parts) } ?: own
    }

    private fun replyOptions(ranking: RankingFacts): NotificationCards.ReplyOptions {
        val settings = IslandSettingsStore.settings
        return NotificationCards.ReplyOptions(settings.quickReply, settings.suggestedReplies, ranking.smartReplies)
    }

    /**
     * The picture on a row, as far as it is loaded: the notification's large icon, whatever its app
     * uses that for, or who wrote the message. A new post asks for its picture and keeps the old one
     * until it is there.
     */
    private fun photoFor(shade: NotificationShade, extracted: ExtractedNotification): Bitmap? {
        val key = extracted.facts.key
        val photo = extracted.parts.largeIcon ?: extracted.parts.personIcon ?: return null
        val postedAt = extracted.parts.postTimeMillis
        val known = shade.photos[key]
        if (known?.postedAt != postedAt) {
            shade.photos[key] = NotificationShade.Photo(postedAt, known?.bitmap)
            iconLoader()?.load(SHADE_ID + key, photo) { bitmap ->
                if (this.shade === shade && bitmap != null) {
                    shade.photos[key] = NotificationShade.Photo(postedAt, bitmap)
                    refreshShadeSoon()
                }
            }
        }
        return known?.bitmap
    }

    /** The picture of who a message is from. A large icon means that on a conversation alone. */
    private fun senderPhoto(extracted: ExtractedNotification): Icon? =
        extracted.parts.largeIcon.takeIf { extracted.facts.isConversation || extracted.facts.isMessagingStyle }

    /**
     * A tap on a row or a button on it, its swipe sideways, its arrow, or Clear all. On a locked phone
     * opening one waits for the unlock, and so does expanding a private one.
     */
    private fun performShadeAction(actionId: String): Boolean {
        val shade = shade ?: return false
        if (service == null) return false
        // What was pressed is not what the card shows now.
        if (catchUpWithLock()) return shadePressed(actionId, done = false, why = "the phone locked or unlocked under it")
        if (shadeSettles()) return shadePressed(actionId, done = false, why = "the card folded a moment ago")
        if (actionId == NotificationShade.CLEAR_ALL) return shadePressed("clear all", clear(shade.clearing(shade.rows)))
        shade.button(actionId)?.let { (item, button) -> return pressOnRow(actionId, item, button) }
        val shown = shade.content?.unread.orEmpty().firstOrNull { actionId == it.id || actionId == it.clearId || actionId == it.moreId }
        val row = shade.rows.firstOrNull { it.id == shown?.id } ?: return shadePressed(actionId, done = false, why = "not on the card")
        // The words being typed must not be thrown away by a finger that missed the field.
        if (IslandStateEngine.isComposing && actionId == row.id && (shown?.open == true || IslandRuntime.replyHasText)) {
            return shadePressed(actionId, done = false, why = "the reply field is open")
        }
        return when (actionId) {
            shown?.clearId -> shadePressed(actionId, clear(shade.clearing(listOf(row))))
            shown?.moreId -> when {
                row.items.size > 1 -> {
                    shade.unfold(row)
                    refreshShade()
                    shadePressed(actionId, done = true, why = "unfolded ${row.items.size}")
                }
                shown?.open == true -> {
                    shade.fold()
                    refreshShade()
                    shadePressed(actionId, done = true, why = "folded")
                }
                else -> onceUnlocked(actionId, "expand", row.newest.key, wait = lockScreen.locked && row.newest.private, ::expand)
            }
            else -> onceUnlocked(actionId, "open", row.newest.key, wait = lockScreen.locked, ::openPosted)
        }
    }

    /**
     * One of the notification's own buttons on its expanded row, sent through its app like a button
     * of a pop up, or the Island's Copy. See [sentFromRow] for what happens once it is sent.
     */
    private fun pressOnRow(actionId: String, item: NotificationShade.Item, button: String): Boolean {
        val parts = postedParts(item.key) ?: return shadePressed(actionId, done = false, why = "its notification is gone")
        val packageName = item.app.substringBefore('|')
        val refuse = { why: String -> pressed(packageName, item.key, button, parts, sent = false, why = why) }
        val shown = item.open?.actions?.firstOrNull { it.id == button } ?: return refuse("not on the card")
        // A press on Reply only gets this far when the field could not be opened, so it leads to the app.
        if (button == item.open.reply?.actionId) return onceUnlocked(actionId, "open", item.key, wait = lockScreen.locked, ::openPosted)
        if (lockScreen.locked && shown.needsUnlock) return refuse("needs the phone unlocked")
        if (button == NotificationCards.ACTION_COPY_CODE) return copyCode(packageName, item.key, parts.otpCode, afterUnlock = false)
        if (stillWaits(sentFromShade, item.key, parts.postTimeMillis)) return refuse("still waiting for its app")
        val action = actionIndex(button)?.let(parts.actions::getOrNull) ?: return refuse("no such action")
        if (!NotificationCards.isSameButton(item.open, button, parts)) return refuse("another button is there now")
        val context = service ?: appContext ?: return refuse("no context")
        val sent = IslandIntents.send(context, action.actionIntent)
        if (sent) sentFromRow(item.key, parts.postTimeMillis)
        return pressed(packageName, item.key, button, parts, sent)
    }

    /**
     * A button or an answer of the expanded notification [key], posted at [postedAt], went to its
     * app, which may not take the same twice. The row folds, and until the app posts it again none
     * of its buttons is sent and it takes no answer, for [IslandRuntime.PENDING_MAX_MS] at most:
     * the app may never answer. The card takes no press at all for [IslandRuntime.PENDING_MIN_MS],
     * so the second half of a double tap does not land on what moved up under the finger.
     */
    private fun sentFromRow(key: String, postedAt: Long) {
        remember(sentFromShade, key, postedAt)
        shadeSettlesAt = SystemClock.uptimeMillis() + IslandRuntime.PENDING_MIN_MS
        // A post that arrived in that time was drawn with its buttons still waiting.
        handler.postDelayed(::refreshShade, IslandRuntime.PENDING_MIN_MS)
        shade?.takeIf { it.expanded == key }?.fold()
        refreshShade()
    }

    private fun shadeSettles(): Boolean = SystemClock.uptimeMillis() < shadeSettlesAt

    /** Notes in [presses] that [key] was pressed, for as long as a press waits at the most. */
    private fun remember(presses: HashMap<String, Sent>, key: String, postedAt: Long) {
        val sent = Sent(postedAt)
        presses[key] = sent
        handler.postDelayed({ if (presses.remove(key, sent)) refreshShade() }, IslandRuntime.PENDING_MAX_MS)
    }

    /** Whether the press in [presses] on [key] waits for an answer, which is any post but the one it was for, [postedAt]. */
    private fun stillWaits(presses: Map<String, Sent>, key: String, postedAt: Long): Boolean {
        val sent = presses[key] ?: return false
        return sent.postedAt == postedAt || SystemClock.uptimeMillis() - sent.at < IslandRuntime.PENDING_MIN_MS
    }

    /**
     * Answers the notification on the expanded row, whose reply is [actionId], by the rules of
     * [reply]: a ready answer goes only to the very post it was offered for, a typed one only while
     * the field is open. The row folds once it is sent, and offers no reply until its app posts again.
     */
    private fun replyFromShade(actionId: String, text: String, fromChoice: Boolean): Boolean {
        val shade = shade ?: return false
        if (catchUpWithLock()) return shadePressed(actionId, done = false, why = "the phone locked or unlocked under it")
        if (shadeSettles()) return shadePressed(actionId, done = false, why = "the card folded a moment ago")
        val item = shade.button(actionId)?.first ?: return shadePressed(actionId, done = false, why = "not on the card")
        val (extracted, ranking) = postedNow(item.key) ?: return shadePressed(actionId, done = false, why = "its notification is gone")
        val parts = extracted.parts
        val refuse = { why: String -> replied(extracted.facts.packageName, item.key, fromChoice, sent = false, why = why) }
        if (stillWaits(sentFromShade, item.key, parts.postTimeMillis)) return refuse("still waiting for its app")
        val context = service ?: appContext ?: return refuse("no context")
        if (isLocked(context)) return refuse("the phone is locked")
        val offered = NotificationCards.replyOf(parts, lockScreen, replyOptions(ranking)) ?: return refuse("no longer offered")
        val answer = if (fromChoice) text else text.trim()
        if (fromChoice) {
            if (parts.postTimeMillis != item.postedAt || text !in offered.suggestions) return refuse("no longer offered")
            if (offered.editBeforeSend) return refuse("its app wants ready answers edited first")
        } else {
            if (!offered.freeForm) return refuse("its app takes no typed text")
            if (!IslandStateEngine.snapshot.composing) return refuse("no reply field is open")
            if (answer.isEmpty()) return refuse("nothing typed")
        }
        val action = parts.reply?.index?.let(parts.actions::getOrNull) ?: return refuse("no such action")
        val input = NotificationExtractor.replyInput(action) ?: return refuse("no text input")
        val sent = sendAnswer(context, action, input, answer, fromChoice)
        if (sent) {
            shade.answered(item)
            sentFromRow(item.key, parts.postTimeMillis)
            if (unread.remove(item.key)) publishUnread()
        }
        return replied(extracted.facts.packageName, item.key, fromChoice, sent)
    }

    /**
     * Does [act] to the notification [key], after the phone is unlocked when it has to [wait]. The
     * card may have closed by then, under the finger that typed the PIN, so only the key is held.
     */
    private fun onceUnlocked(actionId: String, what: String, key: String, wait: Boolean, act: (String) -> Boolean): Boolean {
        if (!wait) return shadePressed(actionId, act(key))
        val asked = unlock("$what notification ${IslandLog.keyHash(key)}") {
            catchUpWithLock()
            shadePressed(actionId, act(key), why = "after unlock")
        }
        return shadePressed(actionId, done = false, why = if (asked) "waits for unlock" else "needs the phone unlocked")
    }

    /** Opens the notification [key] as it is posted right now, and closes the card, which has done its job. */
    private fun openPosted(key: String): Boolean {
        val posted = postedNow(key)?.first ?: return false
        val opened = open(key, posted.facts.packageName, posted.parts, posted.facts.flags)
        if (opened) IslandStateEngine.collapse()
        return opened
    }

    /**
     * Expands the notification [key] in its place on the card, which opens again if it closed under
     * the PIN. It was read then, as a pop up is once it is pulled open, and leaves the unread stack.
     */
    private fun expand(key: String): Boolean {
        if (shade == null && !openNotifications()) return false
        val shade = shade ?: return false
        shade.expand(shade.rows.flatMap(NotificationShade.Row::items).firstOrNull { it.key == key } ?: return false)
        refreshShade()
        if (shade.expanded != key) return false
        if (unread.remove(key)) publishUnread()
        return true
    }

    /** Clears each of [items] once: a second swipe before Android has taken them away does nothing. */
    private fun clear(items: List<NotificationShade.Item>): Boolean {
        val left = items.filterNot { stillWaits(clearedFromShade, it.key, it.postedAt) }
        left.forEach {
            remember(clearedFromShade, it.key, it.postedAt)
            cancel(it.key)
        }
        return left.isNotEmpty()
    }

    /** One line per press on the notifications card: which row by its number, and whether it did anything. */
    private fun shadePressed(actionId: String, done: Boolean, why: String? = null): Boolean {
        IslandLog.log("notif", "notifications card $actionId done=$done" + (why?.let { " ($it)" } ?: ""))
        return done
    }

    /**
     * Clears a notification from the phone. Only the user asks for it: by opening one that its
     * app wants gone once it is tapped, as in the shade, or by clearing it on the notifications card.
     */
    private fun cancel(key: String) {
        try {
            service?.cancelNotification(key)
        } catch (_: RuntimeException) {
            // The listener was unbound in the meantime; the notification simply stays.
        }
    }

    private fun isLocked(context: Context): Boolean = try {
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    } catch (_: RuntimeException) {
        true
    }

    // endregion

    // region Bookkeeping

    override fun diagnostics(): List<DiagnosticLine> = buildList {
        val connected = service != null
        add(DiagnosticLine("Notification access", if (connected) "connected" else "not connected", connected))
        add(DiagnosticLine("Notifications seen", seenCount.toString()))
        add(DiagnosticLine("Activities and pop ups shown", "$shownCount (${records.size} now)"))
        ignoreReasons.forEach { add(DiagnosticLine("Skipped", it)) }
    }

    /**
     * One line per decision for the debug report: the package, a hash of the key, what was
     * decided and why. Never a word of the notification. A download that reposts every second
     * gets the same line each time, which the log folds into a count.
     */
    private inline fun logDecision(
        packageName: String,
        key: String,
        decision: String,
        reason: String,
        detail: () -> String = { "" },
    ) {
        // Most notifications are ignored, for the same reason, every time they repost. Only a
        // decision that differs from the last one for the key is built into a line.
        val signature = decision.hashCode() * 31 + reason.hashCode()
        if (loggedDecisions[key] == signature) return
        loggedDecisions.remove(key)
        loggedDecisions[key] = signature
        while (loggedDecisions.size > MAX_SEEN) loggedDecisions.remove(loggedDecisions.keys.first())
        IslandLog.log("notif", "$packageName ${IslandLog.keyHash(key)} $decision: $reason ${detail()}".trimEnd())
    }

    private fun remember(key: String, signature: Int) {
        seen.remove(key)
        seen[key] = signature
        while (seen.size > MAX_SEEN) seen.remove(seen.keys.first())
    }

    /** Package and reason only. Notification text never reaches the diagnostics screen. */
    private fun noteIgnored(packageName: String, reason: String) {
        val line = "$packageName: $reason"
        ignoreReasons.remove(line)
        ignoreReasons.addLast(line)
        while (ignoreReasons.size > MAX_REASONS) ignoreReasons.removeFirst()
    }

    private fun ownPackage(): String = appContext?.packageName.orEmpty()

    /** Reads the lock state and the user's lock screen choices. */
    private fun readLockScreen(): LockScreenFacts {
        val context = appContext ?: return LockScreenFacts()
        // The choices are read while unlocked too, so a card is already right when the device locks.
        return LockScreenFacts.read(context, locked = isLocked(context))
    }

    private fun iconLoader(): LargeIconLoader? =
        icons ?: appContext?.let { context -> LargeIconLoader(context, handler).also { icons = it } }

    private fun appLabel(packageName: String, info: ApplicationInfo?): String? {
        labels[packageName]?.let { return it }
        val manager = appContext?.packageManager ?: return null
        val label = try {
            (info ?: manager.getApplicationInfo(packageName, 0)).loadLabel(manager).toString().trim()
        } catch (_: Exception) {
            // Not visible to this app, or removed a moment ago. The card works without a label.
            return null
        }
        if (label.isEmpty()) return null
        if (labels.size >= MAX_LABELS) labels.clear()
        labels[packageName] = label
        return label
    }

    /** A pop up keeps its flags for the tap, and none of its words. */
    private fun NotificationFacts.withoutText(): NotificationFacts = copy(
        title = null,
        text = null,
        subText = null,
        bigText = null,
        conversationTitle = null,
        latestMessage = null,
        shortCriticalText = null,
    )

    // endregion
}
