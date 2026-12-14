package dev.luinbytes.dynamicisland.sources.notification

import android.annotation.SuppressLint
import android.app.Notification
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
        /** A lasting activity. [popUp] is set when it should also announce itself once. */
        data class Activity(
            val kind: IslandSourceKind,
            val template: IslandTemplate,
            val popUp: Boolean = false,
        ) : Decision

        /** A short banner that disappears on its own. */
        data object PopUp : Decision

        /** [reason] is shown on the diagnostics screen and never contains notification text. */
        data class Ignore(val reason: String) : Decision
    }

    private val liveCategories = setOf(
        Notification.CATEGORY_NAVIGATION,
        Notification.CATEGORY_STOPWATCH,
        Notification.CATEGORY_WORKOUT,
        Notification.CATEGORY_LOCATION_SHARING,
        Notification.CATEGORY_TRANSPORT,
        Notification.CATEGORY_PROGRESS,
    )

    fun decide(
        facts: NotificationFacts,
        settings: IslandSettings,
        isNewPost: Boolean,
        ownPackage: String,
    ): Decision {
        neverShown(facts, settings, ownPackage)?.let { return Decision.Ignore(it) }

        if (isCall(facts)) {
            if (!settings.callsEnabled) return Decision.Ignore("calls are turned off")
            return Decision.Activity(
                kind = IslandSourceKind.CALL,
                template = IslandTemplate.CALL,
                // Do Not Disturb silences the ringer, so it silences the pop up too.
                popUp = isNewPost && facts.isRinging && facts.matchesInterruptionFilter,
            )
        }

        if (facts.isOngoing || facts.promoted) {
            return liveActivity(facts, settings)
        }
        return popUp(facts, settings, isNewPost)
    }

    /**
     * True when a post should be treated as news: the first time a key is seen after connecting,
     * or an update that says something different and has not asked to stay quiet.
     *
     * @param previousSignature the [NotificationFacts.alertSignature] last seen under this key
     */
    fun isNewPost(previousSignature: Int?, facts: NotificationFacts, fromSnapshot: Boolean): Boolean {
        if (fromSnapshot) return false
        if (previousSignature == null) return true
        val alertsOnce = facts.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        return !alertsOnce && previousSignature != facts.alertSignature
    }

    private fun neverShown(facts: NotificationFacts, settings: IslandSettings, ownPackage: String): String? = when {
        facts.packageName == ownPackage -> "Island's own notification"
        settings.isBlocked(facts.packageName) -> "you blocked this app"
        facts.isSuspended -> "app is paused"
        facts.isGroupSummary -> "group summary"
        facts.hasMediaSession || facts.isMediaStyle -> "media is shown from the player"
        facts.visibility == Notification.VISIBILITY_SECRET -> "marked secret"
        else -> null
    }

    /**
     * A missed-call reminder can carry the call category too. Only something that is happening
     * now may take the highest-priority slot.
     */
    private fun isCall(facts: NotificationFacts): Boolean =
        facts.isCallStyle ||
            (facts.category == Notification.CATEGORY_CALL && (facts.isOngoing || facts.isRinging))

    private fun liveActivity(facts: NotificationFacts, settings: IslandSettings): Decision {
        if (!settings.liveNotificationsEnabled) return Decision.Ignore("live activities are turned off")
        if (!facts.promoted) {
            if (facts.importance in 0..NotificationFacts.IMPORTANCE_MIN) {
                return Decision.Ignore("minimised by the system")
            }
            val live = facts.hasProgress ||
                facts.hasChronometer ||
                facts.category in liveCategories ||
                facts.packageName in settings.alwaysShowPackages
            if (!live) return Decision.Ignore("ongoing, but nothing live to show")
        }
        return when {
            facts.category == Notification.CATEGORY_NAVIGATION ->
                Decision.Activity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS)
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
