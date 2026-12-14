package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** A notification split into plain [facts] and the platform objects in [parts]. */
class ExtractedNotification(val facts: NotificationFacts, val parts: NotificationParts)

/** Reads a [StatusBarNotification]. Another app wrote it, so nothing in it is trusted. */
object NotificationExtractor {
    private const val MAX_TEXT = 240
    private const val LIVE_FLAGS = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE

    // Extras that have a public name only on newer API levels, or none at all.
    private const val EXTRA_REQUEST_PROMOTED = "android.requestPromotedOngoing"
    private const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    private const val EXTRA_PROGRESS_SEGMENTS = "android.progressSegments"
    private const val EXTRA_CALL_TYPE = "android.callType"
    private const val EXTRA_CALL_PERSON = "android.callPerson"
    private const val EXTRA_ANSWER_INTENT = "android.answerIntent"
    private const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    private const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"
    private const val EXTRA_APP_INFO = "android.appInfo"
    private const val SEGMENT_LENGTH = "length"
    private const val MESSAGE_TEXT = "text"

    /** ProgressStyle's own default when an app sets a position but no segments. */
    private const val DEFAULT_PROGRESS_MAX = 100

    /** Returns null when the notification cannot be read, for example a bundle that fails to unparcel. */
    fun extract(sbn: StatusBarNotification, ranking: RankingFacts): ExtractedNotification? = try {
        read(sbn, ranking)
    } catch (_: RuntimeException) {
        null
    }

    fun ranking(map: NotificationListenerService.RankingMap?, key: String): RankingFacts {
        if (map == null) return RankingFacts()
        return try {
            val ranking = NotificationListenerService.Ranking()
            if (!map.getRanking(key, ranking)) return RankingFacts()
            RankingFacts(
                importance = ranking.importance,
                matchesInterruptionFilter = ranking.matchesInterruptionFilter(),
                isSuspended = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && ranking.isSuspended,
                isConversation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ranking.isConversation,
                lockscreenVisibilityOverride = lockscreenOverride(ranking),
            )
        } catch (_: RuntimeException) {
            RankingFacts()
        }
    }

    /** The user's lock screen choice for the notification's channel. */
    private fun lockscreenOverride(ranking: NotificationListenerService.Ranking): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return ranking.lockscreenVisibilityOverride
        // Before Android 12 the same value went by an older name, which the current SDK no longer declares.
        return try {
            NotificationListenerService.Ranking::class.java.getMethod("getVisibilityOverride").invoke(ranking) as? Int
        } catch (_: ReflectiveOperationException) {
            null
        } ?: NotificationFacts.VISIBILITY_NO_OVERRIDE
    }

    private fun read(sbn: StatusBarNotification, ranking: RankingFacts): ExtractedNotification {
        val n = sbn.notification
        val extras = n.extras ?: Bundle.EMPTY
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val callStyle = template == NotificationFacts.TEMPLATE_CALL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        var callerName: String? = null
        var callerIcon: Icon? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && callStyle) {
            val person = extras.parcelable<Person>(EXTRA_CALL_PERSON)
            callerName = person?.name.clean()
            callerIcon = person?.icon
        }
        val answer = if (callStyle) extras.parcelable<PendingIntent>(EXTRA_ANSWER_INTENT) else null
        val decline = if (callStyle) extras.parcelable<PendingIntent>(EXTRA_DECLINE_INTENT) else null
        val hangUp = if (callStyle) extras.parcelable<PendingIntent>(EXTRA_HANG_UP_INTENT) else null
        val actions = n.actions?.toList().orEmpty()
        val buttons = buttons(actions)
        val live = n.flags and LIVE_FLAGS != 0

        var progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        if (progressMax <= 0 && template == NotificationFacts.TEMPLATE_PROGRESS) {
            progressMax = segmentTotal(extras).takeIf { it > 0 } ?: DEFAULT_PROGRESS_MAX
        }

        val facts = NotificationFacts(
            key = sbn.key,
            packageName = sbn.packageName,
            isOngoing = live,
            isClearable = sbn.isClearable,
            flags = n.flags,
            category = n.category,
            template = template,
            title = callerName ?: extras.text(Notification.EXTRA_TITLE),
            text = extras.text(Notification.EXTRA_TEXT),
            subText = extras.text(Notification.EXTRA_SUB_TEXT),
            conversationTitle = extras.text(Notification.EXTRA_CONVERSATION_TITLE),
            latestMessage = latestMessage(extras),
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0),
            progressMax = progressMax,
            indeterminate = indeterminate,
            showChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false),
            chronometerCountDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false),
            whenMillis = n.`when`,
            showWhen = extras.getBoolean(Notification.EXTRA_SHOW_WHEN, false),
            isGroupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            hasMediaSession = extras.containsKey(Notification.EXTRA_MEDIA_SESSION) &&
                extras.parcelable<android.os.Parcelable>(Notification.EXTRA_MEDIA_SESSION) != null,
            visibility = n.visibility,
            color = n.color,
            importance = ranking.importance,
            matchesInterruptionFilter = ranking.matchesInterruptionFilter,
            isSuspended = ranking.isSuspended,
            isConversation = ranking.isConversation,
            lockscreenVisibilityOverride = ranking.lockscreenVisibilityOverride,
            callType = if (callStyle) extras.getInt(EXTRA_CALL_TYPE, 0) else NotificationFacts.CALL_TYPE_UNKNOWN,
            // Without CallStyle an answer button is a guess from its label, so the notification
            // also has to behave like a call that is happening: ongoing, or shown full screen.
            hasAnswerIntent = answer != null ||
                (!callStyle && n.category == Notification.CATEGORY_CALL &&
                    (live || n.fullScreenIntent != null) &&
                    buttons.any { it.callRole == CallActionRole.ANSWER }),
            // From Android 16 the system decides, and the user can refuse it per app. Before that
            // the flag bit means nothing and the app's own request is only a hint.
            promoted = Build.VERSION.SDK_INT >= 36 && n.flags and NotificationFacts.FLAG_PROMOTED_ONGOING != 0,
            requestsPromotion = Build.VERSION.SDK_INT < 36 && extras.getBoolean(EXTRA_REQUEST_PROMOTED, false),
            shortCriticalText = extras.text(EXTRA_SHORT_CRITICAL_TEXT),
            actionCount = actions.size,
            hasContentIntent = n.contentIntent != null,
        )
        val parts = NotificationParts(
            postTimeMillis = sbn.postTime,
            smallIcon = n.smallIcon,
            largeIcon = largeIcon(n),
            personIcon = callerIcon,
            contentIntent = n.contentIntent,
            actions = actions,
            answerIntent = answer,
            declineIntent = decline,
            hangUpIntent = hangUp,
            buttons = buttons,
            appInfo = extras.parcelable<ApplicationInfo>(EXTRA_APP_INFO),
        )
        return ExtractedNotification(facts, parts)
    }

    /** Buttons that work with one tap. Anything that wants typed input belongs in the app. */
    private fun buttons(actions: List<Notification.Action?>): List<NotificationButton> =
        actions.mapIndexedNotNull { index, action ->
            if (action?.actionIntent == null || !action.remoteInputs.isNullOrEmpty()) return@mapIndexedNotNull null
            val label = action.title.clean() ?: return@mapIndexedNotNull null
            NotificationButton(index, label, NotificationCards.guessCallRole(label))
        }

    private fun largeIcon(n: Notification): Icon? {
        n.getLargeIcon()?.let { return it }
        // Apps built against very old SDKs still fill only the bitmap field.
        @Suppress("DEPRECATION")
        return n.largeIcon?.let(Icon::createWithBitmap)
    }

    private fun latestMessage(extras: Bundle): String? {
        @Suppress("DEPRECATION")
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        return (messages.lastOrNull() as? Bundle)?.getCharSequence(MESSAGE_TEXT).clean()
    }

    private fun segmentTotal(extras: Bundle): Int {
        @Suppress("DEPRECATION")
        val segments = extras.get(EXTRA_PROGRESS_SEGMENTS) as? List<*> ?: return 0
        return segments.fold(0) { total, segment ->
            total + ((segment as? Bundle)?.getInt(SEGMENT_LENGTH, 0)?.coerceAtLeast(0) ?: 0)
        }
    }

    private fun Bundle.text(key: String): String? = getCharSequence(key).clean()

    /** Bounded, so a pathological notification cannot make the Island hold megabytes of text. */
    private fun CharSequence?.clean(): String? =
        this?.toString()?.trim()?.take(MAX_TEXT)?.takeIf { it.isNotEmpty() }

    @Suppress("DEPRECATION")
    private inline fun <reified T : android.os.Parcelable> Bundle.parcelable(key: String): T? = get(key) as? T
}
