package dev.luinbytes.dynamicisland.sources.notification

import android.annotation.SuppressLint
import android.app.Notification
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate

/**
 * Decides what, if anything, a notification becomes in the Island. Pure, so every rule can be
 * tested without a device. The bias is towards silence: an activity has to prove it is live.
 *
 * The category names are plain strings compiled into this class, so the newer ones are safe to
 * compare against on any Android version.
 */
@SuppressLint("InlinedApi")
object NotificationAdmission {

    sealed interface Decision {
        /**
         * A lasting activity. [popUp] is set when it should also announce itself once.
         * [sticky] is set for something that is going off, such as an alarm: its pop up stays
         * until it is dealt with. [priority] is where it stands among the other activities.
         * [recorder] is set for the phone's own screen recorder, which gets a card of its own.
         */
        data class Activity(
            val kind: IslandSourceKind,
            val template: IslandTemplate,
            val popUp: Boolean = false,
            val sticky: Boolean = false,
            val priority: Int = IslandPriority.forKind(kind),
            val recorder: Boolean = false,
        ) : Decision

        /** A short banner that disappears on its own. */
        data object PopUp : Decision

        /**
         * [reason] is shown on the diagnostics screen and never contains notification text.
         * [canBeForced] is set when the "Always show" rule for the app would have let it in.
         */
        data class Ignore(val reason: String, val canBeForced: Boolean = false) : Decision
    }

    private val liveCategories = setOf(
        Notification.CATEGORY_STOPWATCH,
        Notification.CATEGORY_WORKOUT,
        Notification.CATEGORY_LOCATION_SHARING,
        Notification.CATEGORY_PROGRESS,
    )

    fun decide(
        facts: NotificationFacts,
        settings: IslandSettings,
        isNewPost: Boolean,
        ownPackage: String,
        lockScreen: LockScreenFacts = LockScreenFacts(),
    ): Decision {
        neverShown(facts, settings, ownPackage)?.let { return Decision.Ignore(it) }
        if (hiddenWhileLocked(facts, lockScreen)) return Decision.Ignore("hidden on the lock screen")

        if (isCall(facts)) {
            if (!settings.callsEnabled) return Decision.Ignore("calls are turned off")
            return Decision.Activity(
                kind = IslandSourceKind.CALL,
                template = IslandTemplate.CALL,
                // Do Not Disturb silences the ringer, so it silences the pop up too.
                popUp = isNewPost && facts.isRinging && facts.matchesInterruptionFilter,
            )
        }

        if (isAlarmRinging(facts)) {
            if (!settings.alarmsEnabled) return Decision.Ignore("alarms are turned off")
            return Decision.Activity(
                kind = IslandSourceKind.TIMER,
                template = IslandTemplate.STATUS,
                // Do Not Disturb that silences alarms silences the card too. The pill stays.
                popUp = facts.matchesInterruptionFilter,
                sticky = true,
                priority = IslandPriority.TIMER_FINISHED,
            )
        }

        // With the switch off the recorder is a notification like any other.
        if (settings.recordingActivity && isScreenRecorder(facts)) {
            return Decision.Activity(
                kind = IslandSourceKind.SYSTEM,
                template = IslandTemplate.STATUS,
                // Ahead of a download or a paused song, behind a call, a route and a clock.
                priority = IslandPriority.LIVE_UPDATE,
                recorder = true,
            )
        }

        if (facts.isOngoing || facts.promoted) {
            return liveActivity(facts, settings)
        }
        return popUp(facts, settings, isNewPost)
    }

    /**
     * The phone's own screen recorder while it records. Android has no public signal for this,
     * so it is recognised by the notification the recorder posts, and by all of these at once:
     *
     * - it comes from the system's own interface, [SYSTEM_UI]
     * - on the channel it keeps for the recorder, [RECORDER_CHANNEL]
     * - it is ongoing
     * - it counts the time up, which the "saving" and "saved" notifications on the same channel do not
     *
     * These are the values in Android's open source recorder. They are not a promise: a phone
     * whose recorder posts something else is simply not recognised, and its notification is
     * then treated like any other. See docs/android/25-screen-recording-ownership.md.
     */
    fun isScreenRecorder(facts: NotificationFacts): Boolean =
        facts.packageName == SYSTEM_UI &&
            facts.channelId == RECORDER_CHANNEL &&
            facts.isOngoing &&
            facts.hasChronometer &&
            !facts.chronometerCountDown

    const val SYSTEM_UI = "com.android.systemui"
    const val RECORDER_CHANNEL = "screen_record"

    /**
     * An alarm or a clock's timer that is going off right now. A clock app asks for the whole
     * screen only for that, so the request is the signal: an ongoing notification in the alarm
     * category that carries one, or had one taken away by Android. A running or paused timer
     * and a "next alarm" reminder have neither, however loud their channel is.
     */
    fun isAlarmRinging(facts: NotificationFacts): Boolean =
        facts.category == Notification.CATEGORY_ALARM &&
            facts.isOngoing &&
            (facts.hasFullScreenIntent || facts.fullScreenDenied)

    /** What a post does to the pop up of its activity. */
    enum class AlertStep {
        /** Nothing: there is no pop up to raise, or the one for this episode was raised already. */
        NONE,

        /** An incoming call: a pop up that leaves by itself after a while. */
        RAISE_CALL,

        /** Something started going off: a pop up that stays until it is dealt with. */
        RAISE_STICKY,

        /** The call was answered or the alarm stopped: the pop up is no longer true. */
        DISMISS,
    }

    /** True while [facts] under [decision] is a call that rings or an alarm that is going off. */
    fun isAlerting(decision: Decision.Activity, facts: NotificationFacts): Boolean = facts.isRinging || decision.sticky

    /**
     * A call keeps its rule: every post that is news while it rings shows the pop up. Something
     * that is going off raises its pop up once, on the post where it starts. A clock app may
     * post again every second, and that must not bring back a card the user swiped away.
     *
     * @param wasAlerting what [isAlerting] said for the post before this one under the same key
     */
    fun alertStep(decision: Decision.Activity, facts: NotificationFacts, wasAlerting: Boolean): AlertStep = when {
        decision.sticky -> when {
            decision.popUp && !wasAlerting -> AlertStep.RAISE_STICKY
            // Do Not Disturb came on while it was going off: the card goes, the pill stays. It
            // still counts as going off, so lifting Do Not Disturb does not announce it again.
            !decision.popUp && wasAlerting -> AlertStep.DISMISS
            else -> AlertStep.NONE
        }
        decision.popUp -> AlertStep.RAISE_CALL
        // Do Not Disturb came on while the call rings: the banner goes, the call's pill stays.
        wasAlerting && facts.isRinging && !facts.matchesInterruptionFilter -> AlertStep.DISMISS
        wasAlerting && !isAlerting(decision, facts) -> AlertStep.DISMISS
        else -> AlertStep.NONE
    }

    /** What is remembered between posts to tell a new stage from a tick. No text. */
    data class UpdateMemory(
        val signature: Int,
        val firstSeenElapsed: Long,
        val lastAlertElapsed: Long? = null,
    )

    /** [alert] says whether the Island opens for this post. [reason] is for the debug report. */
    data class UpdateVerdict(val alert: Boolean, val memory: UpdateMemory, val reason: String)

    /**
     * Decides whether an update to a running activity is worth opening the Island for. Android
     * has no way for an app to say so, so the only thing that counts is a new stage, see
     * [NotificationFacts.stageSignature]. Ticking numbers and body text never count, and
     * whether the app asked to alert only once is not looked at: most live notifications do,
     * and not doing so proves nothing.
     *
     * @param previous what the last post under this key left behind, or null when it is the first
     * @param nowElapsed SystemClock.elapsedRealtime()
     */
    fun updateAlert(
        previous: UpdateMemory?,
        facts: NotificationFacts,
        kind: IslandSourceKind,
        fromSnapshot: Boolean,
        nowElapsed: Long,
    ): UpdateVerdict {
        val signature = facts.stageSignature
        if (previous == null) return UpdateVerdict(false, UpdateMemory(signature, nowElapsed), "first appearance")
        if (previous.signature == signature) return UpdateVerdict(false, previous, "same stage")
        // The new stage is remembered whatever happens next: one that was passed over is not replayed later.
        val moved = previous.copy(signature = signature)
        val refused = when {
            kind != IslandSourceKind.LIVE_UPDATE && kind != IslandSourceKind.PROGRESS -> "not for this kind of activity"
            fromSnapshot -> "not news"
            facts.importance < NotificationFacts.IMPORTANCE_DEFAULT -> "quiet channel"
            !facts.matchesInterruptionFilter -> "silenced by Do Not Disturb"
            facts.isSuspended -> "app is paused"
            nowElapsed - previous.firstSeenElapsed < UPDATE_SETTLE_MS -> "just appeared"
            previous.lastAlertElapsed != null && nowElapsed - previous.lastAlertElapsed < UPDATE_GAP_MS -> "opened a moment ago"
            else -> null
        }
        if (refused != null) return UpdateVerdict(false, moved, refused)
        return UpdateVerdict(true, moved.copy(lastAlertElapsed = nowElapsed), "new stage")
    }

    /** An activity that has only just appeared is still settling: its first changes are not news. */
    const val UPDATE_SETTLE_MS = 3_000L

    /** One activity opens the Island at most this often. */
    const val UPDATE_GAP_MS = 20_000L

    /**
     * How an activity stands that may have stopped being kept up to date.
     *
     * @property clockPassed its countdown has reached zero, so the clock is no longer shown
     * @property stale it is drawn dimmed and gives way to everything still alive
     * @property recheckAtElapsed when to look again, or null when only a new post can change it
     */
    data class Staleness(val clockPassed: Boolean, val stale: Boolean, val recheckAtElapsed: Long?) {
        companion object {
            val FRESH = Staleness(clockPassed = false, stale = false, recheckAtElapsed = null)
        }
    }

    /**
     * Android has no date after which an activity counts as out of date, so this is inferred
     * from the only two signs that are safe:
     *
     * - A countdown that has passed zero. Its clock goes at once, as it does on Android's own
     *   status bar chip, and [STALE_AFTER_COUNTDOWN_MS] later the activity is stale.
     * - A bar with a known length that is not full and where nothing changed for
     *   [STALE_AFTER_NO_PROGRESS_MS]. Not for a Live Update: the system keeps showing those
     *   itself, so it is not second guessed.
     *
     * Calls, navigation, stopwatches, bars of unknown length and activities with neither a bar
     * nor a countdown are never stale. There is no maximum lifetime.
     *
     * @param countdownEndElapsed where the notification's countdown points, as an elapsedRealtime
     * instant, or null when it has none
     * @param lastChangeElapsed when [NotificationFacts.freshnessSignature] last changed
     */
    fun staleness(
        facts: NotificationFacts,
        kind: IslandSourceKind,
        countdownEndElapsed: Long?,
        lastChangeElapsed: Long,
        nowElapsed: Long,
    ): Staleness {
        if (kind == IslandSourceKind.CALL || kind == IslandSourceKind.NAVIGATION) return Staleness.FRESH
        var clockPassed = false
        var stale = false
        var recheck: Long? = null
        fun lookAgainAt(instant: Long) {
            if (instant > nowElapsed) recheck = minOf(recheck ?: Long.MAX_VALUE, instant)
        }
        if (facts.hasChronometer && facts.chronometerCountDown && countdownEndElapsed != null) {
            clockPassed = nowElapsed >= countdownEndElapsed
            stale = nowElapsed >= countdownEndElapsed + STALE_AFTER_COUNTDOWN_MS
            lookAgainAt(countdownEndElapsed)
            lookAgainAt(countdownEndElapsed + STALE_AFTER_COUNTDOWN_MS)
        }
        val unfinishedBar = !facts.indeterminate && facts.progressMax > 0 && facts.progress < facts.progressMax
        if (unfinishedBar && !facts.promoted) {
            if (nowElapsed - lastChangeElapsed >= STALE_AFTER_NO_PROGRESS_MS) stale = true
            lookAgainAt(lastChangeElapsed + STALE_AFTER_NO_PROGRESS_MS)
        }
        return Staleness(clockPassed, stale, recheck.takeUnless { stale })
    }

    const val STALE_AFTER_COUNTDOWN_MS = 120_000L
    const val STALE_AFTER_NO_PROGRESS_MS = 30 * 60_000L

    /** A stale activity that stays stale this long leaves the Island until its app updates it. */
    const val PARK_AFTER_STALE_MS = 30 * 60_000L

    /**
     * True when a post should be treated as news: the first time a key is seen after connecting,
     * or an update that says something different and has not asked to stay quiet.
     *
     * @param previousSignature the [signature] last seen under this key
     * @param signature what the post says now, [NotificationFacts.alertSignature] unless more
     * than its words count, see [ExtractedNotification.alertSignature]
     */
    fun isNewPost(
        previousSignature: Int?,
        facts: NotificationFacts,
        fromSnapshot: Boolean,
        signature: Int = facts.alertSignature,
    ): Boolean {
        if (fromSnapshot) return false
        if (previousSignature == null) return true
        val alertsOnce = facts.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        return !alertsOnce && previousSignature != signature
    }

    /** Why the Island never shows the notification [facts], locked or not, or null when it may. [facts] may be without text. */
    fun neverShown(facts: NotificationFacts, settings: IslandSettings, ownPackage: String): String? = when {
        facts.packageName == ownPackage -> "Island's own notification"
        settings.isBlocked(facts.packageName) -> "you blocked this app"
        facts.isSuspended -> "app is paused"
        facts.isGroupSummary -> "group summary"
        // The transport category means playback controls, whatever layout the player draws.
        facts.hasMediaSession || facts.isMediaStyle || facts.category == Notification.CATEGORY_TRANSPORT ->
            "media is shown from the player"
        facts.visibility == Notification.VISIBILITY_SECRET -> "marked secret"
        else -> null
    }

    /**
     * The user asked Android to keep this off the lock screen, for the whole device or for the
     * notification's channel. It is held back only while locked and comes back after unlocking.
     */
    fun hiddenWhileLocked(facts: NotificationFacts, lockScreen: LockScreenFacts): Boolean = lockScreen.hides(facts.effectiveVisibility)

    /**
     * Whether the user may clear the notification from here. Android's lock screen keeps what it
     * hides the words of, so nobody clears a message they were not let to read.
     */
    fun mayClear(facts: NotificationFacts, lockScreen: LockScreenFacts): Boolean = facts.isClearable &&
        !(lockScreen.locked && lockScreen.hidesPrivateContent && facts.effectiveVisibility != Notification.VISIBILITY_PUBLIC)

    /**
     * A missed-call reminder can carry the call category too. Only something that is happening
     * now may take the highest-priority slot.
     */
    private fun isCall(facts: NotificationFacts): Boolean =
        facts.isCallStyle ||
            (facts.category == Notification.CATEGORY_CALL && (facts.isOngoing || facts.isRinging))

    private fun liveActivity(facts: NotificationFacts, settings: IslandSettings): Decision {
        if (!settings.liveNotificationsEnabled) return Decision.Ignore("live activities are turned off")
        // The user's own rule for the app comes before anything guessed from the notification.
        val forced = facts.packageName in settings.alwaysShowPackages
        val navigation = NavigationCues.isNavigation(facts)
        if (!facts.promoted && !forced) {
            if (facts.importance in 0..NotificationFacts.IMPORTANCE_MIN) {
                return Decision.Ignore("minimised by the system", canBeForced = true)
            }
            val live = facts.hasProgress ||
                facts.hasChronometer ||
                facts.category in liveCategories ||
                navigation ||
                facts.requestsPromotion
            if (!live) return Decision.Ignore("ongoing, but nothing live to show", canBeForced = true)
        }
        return when {
            navigation -> Decision.Activity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS)
            facts.hasChronometer && isClockCategory(facts.category) ->
                Decision.Activity(IslandSourceKind.TIMER, IslandTemplate.STATUS)
            facts.hasProgress || facts.category == Notification.CATEGORY_PROGRESS ->
                Decision.Activity(IslandSourceKind.PROGRESS, IslandTemplate.PROGRESS)
            else -> Decision.Activity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS)
        }
    }

    private fun isClockCategory(category: String?): Boolean =
        category == Notification.CATEGORY_STOPWATCH || category == Notification.CATEGORY_ALARM

    private fun popUp(facts: NotificationFacts, settings: IslandSettings, isNewPost: Boolean): Decision = when {
        !settings.notificationAlertsEnabled -> Decision.Ignore("pop ups are turned off")
        facts.importance < NotificationFacts.IMPORTANCE_HIGH -> Decision.Ignore("not urgent enough to pop up")
        !facts.matchesInterruptionFilter -> Decision.Ignore("silenced by Do Not Disturb")
        facts.alertTitle == null && facts.alertText == null -> Decision.Ignore("nothing to show")
        !isNewPost -> Decision.Ignore("already seen")
        else -> Decision.PopUp
    }
}
