package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import android.app.PendingIntent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Icon

/**
 * Everything the admission rules and the card builder need to know about one notification, as
 * plain values. Holds text only for as long as its card is on screen; never persisted or logged.
 */
data class NotificationFacts(
    val key: String,
    val packageName: String,
    /** FLAG_ONGOING_EVENT or FLAG_FOREGROUND_SERVICE. */
    val isOngoing: Boolean = false,
    val isClearable: Boolean = true,
    val flags: Int = 0,
    val category: String? = null,
    /** The style class name from the "android.template" extra. */
    val template: String? = null,
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val conversationTitle: String? = null,
    /** The newest MessagingStyle message, when there is one. */
    val latestMessage: String? = null,
    val progress: Int = 0,
    val progressMax: Int = 0,
    val indeterminate: Boolean = false,
    val showChronometer: Boolean = false,
    val chronometerCountDown: Boolean = false,
    val whenMillis: Long = 0L,
    val showWhen: Boolean = false,
    val isGroupSummary: Boolean = false,
    val hasMediaSession: Boolean = false,
    /** What the posting app declared. Use [effectiveVisibility] to decide what may be shown. */
    val visibility: Int = Notification.VISIBILITY_PRIVATE,
    /** The user's own lock screen choice for this channel, or [VISIBILITY_NO_OVERRIDE]. */
    val lockscreenVisibilityOverride: Int = VISIBILITY_NO_OVERRIDE,
    val color: Int = 0,
    val importance: Int = IMPORTANCE_UNKNOWN,
    val matchesInterruptionFilter: Boolean = true,
    val isSuspended: Boolean = false,
    val isConversation: Boolean = false,
    /** A Notification.CallStyle call type, or 0 when unknown. */
    val callType: Int = CALL_TYPE_UNKNOWN,
    /** The call can be answered from the notification, so it is still ringing. */
    val hasAnswerIntent: Boolean = false,
    /** An Android 16 Live Update: the system granted the notification promoted ongoing status. */
    val promoted: Boolean = false,
    /**
     * The app asked for promotion on a version of Android that cannot grant it. Only a hint that
     * the notification is live; the app wrote it, so it never overrides the other rules.
     */
    val requestsPromotion: Boolean = false,
    val shortCriticalText: String? = null,
    val actionCount: Int = 0,
    val hasContentIntent: Boolean = false,
) {
    val isCallStyle: Boolean get() = template == TEMPLATE_CALL

    val isMessagingStyle: Boolean get() = template == TEMPLATE_MESSAGING

    val isMediaStyle: Boolean get() = template == TEMPLATE_MEDIA || template == TEMPLATE_DECORATED_MEDIA

    val hasProgress: Boolean get() = indeterminate || progressMax > 0

    /** The platform only draws the chronometer when there is a time to count from. */
    val hasChronometer: Boolean get() = showChronometer && whenMillis > 0L

    val isRinging: Boolean get() = callType == CALL_TYPE_INCOMING || hasAnswerIntent

    /**
     * The stricter of what the app declared and what the user chose for the channel. The values
     * are ordered public, private, secret from high to low, so the stricter one is the smaller.
     */
    val effectiveVisibility: Int
        get() = if (lockscreenVisibilityOverride == VISIBILITY_NO_OVERRIDE) {
            visibility
        } else {
            minOf(visibility, lockscreenVisibilityOverride)
        }

    val alertTitle: String? get() = conversationTitle.orNullIfBlank() ?: title.orNullIfBlank()

    val alertText: String? get() = latestMessage.orNullIfBlank() ?: text.orNullIfBlank()

    /**
     * Identifies what a pop up for this notification would say, so an update that repeats the
     * same words is not announced twice. A hash, so no text has to be kept for it.
     */
    val alertSignature: Int get() = 31 * (alertTitle?.hashCode() ?: 0) + (alertText?.hashCode() ?: 0)

    fun withRanking(ranking: RankingFacts): NotificationFacts = copy(
        importance = ranking.importance,
        matchesInterruptionFilter = ranking.matchesInterruptionFilter,
        isSuspended = ranking.isSuspended,
        isConversation = ranking.isConversation,
        lockscreenVisibilityOverride = ranking.lockscreenVisibilityOverride,
    )

    companion object {
        /** NotificationManager.IMPORTANCE_UNSPECIFIED: the ranking was not available. */
        const val IMPORTANCE_UNKNOWN = -1000
        const val IMPORTANCE_MIN = 1
        const val IMPORTANCE_HIGH = 4

        /** NotificationManager.VISIBILITY_NO_OVERRIDE: the user left the channel's lock screen setting alone. */
        const val VISIBILITY_NO_OVERRIDE = -1000

        const val CALL_TYPE_UNKNOWN = 0
        const val CALL_TYPE_INCOMING = 1

        /** Notification.FLAG_PROMOTED_ONGOING, which only has a name from API 36. */
        const val FLAG_PROMOTED_ONGOING = 0x40000

        const val TEMPLATE_CALL = "android.app.Notification\$CallStyle"
        const val TEMPLATE_MESSAGING = "android.app.Notification\$MessagingStyle"
        const val TEMPLATE_MEDIA = "android.app.Notification\$MediaStyle"
        const val TEMPLATE_DECORATED_MEDIA = "android.app.Notification\$DecoratedMediaCustomViewStyle"
        const val TEMPLATE_PROGRESS = "android.app.Notification\$ProgressStyle"
    }
}

/** The part of a notification's facts that the system can change without a new post. */
data class RankingFacts(
    val importance: Int = NotificationFacts.IMPORTANCE_UNKNOWN,
    val matchesInterruptionFilter: Boolean = true,
    val isSuspended: Boolean = false,
    val isConversation: Boolean = false,
    val lockscreenVisibilityOverride: Int = NotificationFacts.VISIBILITY_NO_OVERRIDE,
)

/**
 * What the device allows on its lock screen right now. Notifications are only held back or
 * redacted while [locked]; the two switches are the user's choices in Android's settings.
 */
data class LockScreenFacts(
    val locked: Boolean = false,
    /** Off when the user chose to show no notifications at all on the lock screen. */
    val showNotifications: Boolean = true,
    /** Off when the user chose to hide sensitive content on the lock screen. */
    val allowPrivateContent: Boolean = true,
)

/**
 * The platform objects that belong to one notification: what to draw and what to send when the
 * user taps. Kept beside [NotificationFacts] and dropped the moment the notification goes away.
 */
class NotificationParts(
    val postTimeMillis: Long = 0L,
    val smallIcon: Icon? = null,
    val largeIcon: Icon? = null,
    val personIcon: Icon? = null,
    val contentIntent: PendingIntent? = null,
    /** Indexed exactly like Notification.actions, so "action:<index>" stays unambiguous. */
    val actions: List<Notification.Action?> = emptyList(),
    val answerIntent: PendingIntent? = null,
    val declineIntent: PendingIntent? = null,
    val hangUpIntent: PendingIntent? = null,
    /** The buttons the card may offer, already filtered and labelled. */
    val buttons: List<NotificationButton> = emptyList(),
    /** The posting app as the system described it, which works even when the app is not visible to us. */
    val appInfo: ApplicationInfo? = null,
)

enum class CallActionRole { ANSWER, END, OTHER }

/** One notification action in plain form. */
data class NotificationButton(
    val index: Int,
    val label: String,
    val callRole: CallActionRole = CallActionRole.OTHER,
)

internal fun String?.orNullIfBlank(): String? = this?.takeIf { it.isNotBlank() }
