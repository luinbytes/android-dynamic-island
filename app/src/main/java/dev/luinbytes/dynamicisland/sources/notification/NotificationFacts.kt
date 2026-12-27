package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.provider.Settings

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
    /** The ID of the channel the app posted to. A name the app's developer chose, never shown. */
    val channelId: String? = null,
    /** The style class name from the "android.template" extra. */
    val template: String? = null,
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    /** BigTextStyle's full text, when the notification has one. */
    val bigText: String? = null,
    val conversationTitle: String? = null,
    /** The newest MessagingStyle message, when there is one. */
    val latestMessage: String? = null,
    val progress: Int = 0,
    val progressMax: Int = 0,
    val indeterminate: Boolean = false,
    /** What a ProgressStyle notification adds to the three values above. Null for every other style. */
    val progressStyle: ProgressStyleFacts? = null,
    val showChronometer: Boolean = false,
    val chronometerCountDown: Boolean = false,
    val whenMillis: Long = 0L,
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
    /** The app asked to take the whole screen for this, as a clock does for an alarm that is going off. */
    val hasFullScreenIntent: Boolean = false,
    /**
     * The app asked for the whole screen and Android took the request away, because the user
     * withdrew that permission. Only a hint: the bit behind it has no public name.
     */
    val fullScreenDenied: Boolean = false,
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
        get() = strictest(visibility, lockscreenVisibilityOverride)

    val alertTitle: String? get() = conversationTitle.orNullIfBlank() ?: title.orNullIfBlank()

    val alertText: String? get() = latestMessage.orNullIfBlank() ?: text.orNullIfBlank()

    /**
     * Identifies what a pop up for this notification would say, so an update that repeats the
     * same words is not announced twice. A hash, so no text has to be kept for it.
     */
    val alertSignature: Int get() = 31 * (alertTitle?.hashCode() ?: 0) + (alertText?.hashCode() ?: 0)

    /**
     * Identifies the stage an activity is at: which part of a ProgressStyle bar it has reached
     * and how many of its points it has passed, plus the wording of its title and of what the
     * app calls critical with every number taken out. A ticking minute or percentage leaves it
     * alone; "Arriving" turning into "Arrived" changes it. The body text is never part of it.
     * A hash, so no text has to be kept for it.
     */
    val stageSignature: Int
        get() {
            var signature = 0
            val style = progressStyle
            if (style != null) {
                var end = 0L
                var index = 0
                for (segment in style.segments) {
                    end += segment.length
                    if (progress < end) break
                    index++
                }
                signature = 31 * index + style.points.count { it.position <= progress }
            }
            signature = 31 * signature + skeletonHash(title)
            return 31 * signature + skeletonHash(shortCriticalText)
        }

    /**
     * Identifies everything that shows an activity is still being kept up to date: how far it
     * is, what it says and where its clock points. Reposting the same thing leaves it alone.
     */
    val freshnessSignature: Int
        get() {
            var signature = 31 * progress + progressMax
            signature = 31 * signature + (title?.hashCode() ?: 0)
            signature = 31 * signature + (text?.hashCode() ?: 0)
            signature = 31 * signature + (shortCriticalText?.hashCode() ?: 0)
            return 31 * signature + if (hasChronometer) whenMillis.hashCode() else 0
        }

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

        /** See [effectiveVisibility]. */
        fun strictest(visibility: Int, override: Int): Int = if (override == VISIBILITY_NO_OVERRIDE) visibility else minOf(visibility, override)

        const val CALL_TYPE_UNKNOWN = 0
        const val CALL_TYPE_INCOMING = 1

        /** NotificationManager.IMPORTANCE_DEFAULT: the notification makes a sound. */
        const val IMPORTANCE_DEFAULT = 3

        /**
         * "Full screen intent requested but denied", a bit Android 14 and newer set on a
         * notification when they strip its full screen request. It has no public name, so the
         * number may change; it is only ever a hint.
         */
        const val FLAG_FSI_REQUESTED_BUT_DENIED = 0x4000

        /** Notification.FLAG_PROMOTED_ONGOING, which only has a name from API 36. */
        const val FLAG_PROMOTED_ONGOING = 0x40000

        const val TEMPLATE_CALL = "android.app.Notification\$CallStyle"
        const val TEMPLATE_MESSAGING = "android.app.Notification\$MessagingStyle"
        const val TEMPLATE_MEDIA = "android.app.Notification\$MediaStyle"
        const val TEMPLATE_DECORATED_MEDIA = "android.app.Notification\$DecoratedMediaCustomViewStyle"
        const val TEMPLATE_PROGRESS = "android.app.Notification\$ProgressStyle"

        /** ProgressStyle's own length for a bar the app did not divide into segments. */
        const val DEFAULT_PROGRESS_MAX = 100
    }
}

/**
 * A Notification.ProgressStyle bar as the app wrote it: nothing merged, clamped or recoloured yet.
 * [NotificationCards.segmentedProgressOf] applies the platform's rules to it.
 */
data class ProgressStyleFacts(
    /** In the app's order. Only segments with a length above zero are kept. */
    val segments: List<ProgressSegmentFacts> = emptyList(),
    /** In the app's order. Only points at zero or beyond are kept. */
    val points: List<ProgressPointFacts> = emptyList(),
    val styledByProgress: Boolean = true,
)

/** [color] is the app's ARGB colour, or 0 when it left the choice to the system. */
data class ProgressSegmentFacts(val length: Int, val color: Int = 0)

/** [color] is the app's ARGB colour, or 0 when it left the choice to the system. */
data class ProgressPointFacts(val position: Int, val color: Int = 0)

/** The part of a notification's facts that the system can change without a new post. */
data class RankingFacts(
    val importance: Int = NotificationFacts.IMPORTANCE_UNKNOWN,
    val matchesInterruptionFilter: Boolean = true,
    val isSuspended: Boolean = false,
    val isConversation: Boolean = false,
    val lockscreenVisibilityOverride: Int = NotificationFacts.VISIBILITY_NO_OVERRIDE,
    /**
     * Up to three answers the phone's own notification assistant suggests for this post. They
     * are handed from the post to the pop up that is built for it and kept nowhere: never in
     * [NotificationFacts], never in the log.
     */
    val smartReplies: List<String> = emptyList(),
) {
    /** How many answers the phone suggested, never which: this is what a log line may print. */
    override fun toString(): String =
        "RankingFacts(importance=$importance, matchesInterruptionFilter=$matchesInterruptionFilter, isSuspended=$isSuspended, " +
            "isConversation=$isConversation, lockscreenVisibilityOverride=$lockscreenVisibilityOverride, smartReplies=${smartReplies.size})"
}

/**
 * The reply button of a notification in plain form: which action it is and what its text input
 * accepts. The ready answers themselves are not copied here. They stay in the action at [index]
 * of [NotificationParts.actions] and are read at the moment a pop up is drawn.
 *
 * @param index the place of the action in Notification.actions
 * @param label the app's own words on the button
 * @param hint what the app wants shown in an empty field
 * @param freeForm true when the app takes typed text and not only one of its choices
 * @param choiceCount how many ready answers the app supplied
 * @param allowGenerated true when the app lets the phone suggest answers for this button
 * @param editBeforeSend true when the app asks that a ready answer is edited before it is sent
 */
data class ReplyFacts(
    val index: Int,
    val label: String,
    val hint: String? = null,
    val freeForm: Boolean = true,
    val choiceCount: Int = 0,
    val allowGenerated: Boolean = true,
    val editBeforeSend: Boolean = false,
    val contextual: Boolean = false,
)

/** The pictures of one notification once they are loaded. Each is null until then, or when there is none. */
data class NotificationImages(
    /** A caller's photo, a navigation app's turn arrow, or the large icon of anything else. */
    val main: Bitmap? = null,
    val progressTracker: Bitmap? = null,
    val progressStart: Bitmap? = null,
    val progressEnd: Bitmap? = null,
)

/**
 * What the device allows on its lock screen right now. Notifications are only held back or
 * redacted while [locked]; the switches are the user's choices in Android's settings.
 */
data class LockScreenFacts(
    val locked: Boolean = false,
    /** Off when the user chose to show no notifications at all on the lock screen. */
    val showNotifications: Boolean = true,
    /** Off when the user chose to hide sensitive content on the lock screen. */
    val allowPrivateContent: Boolean = true,
    /** Off when the lock screen leaves out silent notifications. Asked only where notifications are listed. */
    val showSilent: Boolean = true,
) {
    /** These choices as the device's admins narrow them, see [DevicePolicyManager.getKeyguardDisabledFeatures]. */
    fun under(keyguardDisabled: Int): LockScreenFacts = copy(
        showNotifications = showNotifications && keyguardDisabled and DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS == 0,
        allowPrivateContent = allowPrivateContent && keyguardDisabled and DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS == 0,
    )

    /** The lock screen shows nothing at all of a notification with this [NotificationFacts.effectiveVisibility]. */
    fun hides(effectiveVisibility: Int): Boolean = locked && (!showNotifications || effectiveVisibility == Notification.VISIBILITY_SECRET)

    companion object {
        // Android's own lock screen switches. They have no public names, so reading them may fail.
        private const val SHOW_NOTIFICATIONS = "lock_screen_show_notifications"
        private const val ALLOW_PRIVATE = "lock_screen_allow_private_notifications"
        private const val SHOW_SILENT = "lock_screen_show_silent_notifications"

        /**
         * The user's lock screen choices, with [locked] as given. A choice that cannot be
         * read hides private details, which is the safe side to be wrong on. Silent notifications
         * are left out until the setting says otherwise, as Android's own lock screen reads it.
         */
        fun read(context: Context, locked: Boolean = false): LockScreenFacts = LockScreenFacts(
            locked = locked,
            showNotifications = secureSwitch(context, SHOW_NOTIFICATIONS, missing = true, unreadable = true),
            allowPrivateContent = secureSwitch(context, ALLOW_PRIVATE, missing = false, unreadable = false),
            showSilent = secureSwitch(context, SHOW_SILENT, missing = false, unreadable = false),
        ).under(keyguardPolicy(context))

        /** Everything a device policy can take off a lock screen's notifications. */
        const val POLICY_UNREADABLE =
            DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS or DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS

        /**
         * What the device's admins keep off the lock screen, as `KEYGUARD_DISABLE_*` flags. The
         * user's own switches say nothing of it, and Android's lock screen obeys both. A policy
         * that cannot be read counts as the strictest one.
         */
        private fun keyguardPolicy(context: Context): Int = try {
            context.getSystemService(DevicePolicyManager::class.java)?.getKeyguardDisabledFeatures(null) ?: 0
        } catch (_: RuntimeException) {
            POLICY_UNREADABLE
        }

        private fun secureSwitch(context: Context, name: String, missing: Boolean, unreadable: Boolean): Boolean = try {
            Settings.Secure.getInt(context.contentResolver, name, if (missing) 1 else 0) != 0
        } catch (_: RuntimeException) {
            unreadable
        }
    }
}

/**
 * The platform objects that belong to one notification: what to draw and what to send when the
 * user taps. Kept beside [NotificationFacts] and dropped the moment the notification goes away.
 */
class NotificationParts(
    val postTimeMillis: Long = 0L,
    val smallIcon: Icon? = null,
    val largeIcon: Icon? = null,
    /** Who is calling, or on a conversation who wrote last, as the app pictures them. */
    val personIcon: Icon? = null,
    /** ProgressStyle's tracker, start and end icons. */
    val progressTrackerIcon: Icon? = null,
    val progressStartIcon: Icon? = null,
    val progressEndIcon: Icon? = null,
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
    /** The one action that takes a typed or chosen answer, when the notification has one that can be used. */
    val reply: ReplyFacts? = null,
    /** A one time code in the notification's words, for its pop up to offer for copying. As private as the words. */
    val otpCode: OtpCode? = null,
)

enum class CallActionRole { ANSWER, END, OTHER }

/**
 * One notification action in plain form. The action's own picture stays in
 * [NotificationParts.actions] at [index]; [hasIcon] only says there is one.
 */
data class NotificationButton(
    val index: Int,
    val label: String,
    val callRole: CallActionRole = CallActionRole.OTHER,
    /** What the app says the button does, a Notification.Action semantic number. Zero when it said nothing. */
    val semantic: Int = SEMANTIC_NONE,
    /** The app marked the button as fitting the moment, not as one of its standing buttons. Shown after those. */
    val contextual: Boolean = false,
    val hasIcon: Boolean = false,
) {
    companion object {
        // Notification.Action's semantic numbers, written out: the three newest have no
        // confirmed API level, so they are compared as plain numbers and never by name.
        const val SEMANTIC_NONE = 0
        const val SEMANTIC_REPLY = 1
        const val SEMANTIC_MARK_AS_READ = 2
        const val SEMANTIC_DELETE = 4
        const val SEMANTIC_ARCHIVE = 5
        const val SEMANTIC_MUTE = 6
        const val SEMANTIC_UNMUTE = 7
        const val SEMANTIC_CALL = 10
        const val SEMANTIC_PLAY = 13
        const val SEMANTIC_PAUSE = 14
        const val SEMANTIC_STOP = 15
    }
}

internal fun String?.orNullIfBlank(): String? = this?.takeIf { it.isNotBlank() }

/**
 * A hash of [text] with every run of digits read as one sign and every run of spaces as one
 * space, so "12 min away" and "9 min away" are the same and "Arrived" is something else. A point
 * or comma between two digits is part of the number, so "1.5 km" and "1 km" are the same too.
 */
internal fun skeletonHash(text: String?): Int {
    if (text.isNullOrBlank()) return 0
    var hash = 17
    var last = ' '
    val trimmed = text.trim()
    for ((index, raw) in trimmed.withIndex()) {
        val c = when {
            (raw == '.' || raw == ',') && last == '#' && trimmed.getOrNull(index + 1)?.isDigit() == true -> '#'
            raw.isDigit() -> '#'
            raw.isWhitespace() -> ' '
            else -> raw
        }
        if ((c == '#' || c == ' ') && c == last) continue
        hash = 31 * hash + c.code
        last = c
    }
    return hash
}
