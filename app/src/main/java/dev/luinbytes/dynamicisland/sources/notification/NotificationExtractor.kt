package dev.luinbytes.dynamicisland.sources.notification

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** A notification split into plain [facts] and the platform objects in [parts]. */
class ExtractedNotification(val facts: NotificationFacts, val parts: NotificationParts) {
    /**
     * What the post says, for telling news from a repost: its words, and its code, which may sit
     * further into the text than the words kept for the card. Only a hash, kept in memory.
     */
    val alertSignature: Int get() = 31 * facts.alertSignature + (parts.otpCode?.value?.hashCode() ?: 0)
}

/** Reads a [StatusBarNotification]. Another app wrote it, so nothing in it is trusted. */
object NotificationExtractor {
    private const val MAX_TEXT = 240

    /** How much of each text a code is looked for in. */
    private const val MAX_CODE_TEXT = 4_000
    private const val LIVE_FLAGS = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE

    // Extras that have a public name only on newer API levels, or none at all.
    private const val EXTRA_REQUEST_PROMOTED = "android.requestPromotedOngoing"
    private const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    private const val EXTRA_PROGRESS_SEGMENTS = "android.progressSegments"
    private const val EXTRA_PROGRESS_POINTS = "android.progressPoints"
    private const val EXTRA_STYLED_BY_PROGRESS = "android.styledByProgress"
    private const val EXTRA_PROGRESS_TRACKER_ICON = "android.progressTrackerIcon"
    private const val EXTRA_PROGRESS_START_ICON = "android.progressStartIcon"
    private const val EXTRA_PROGRESS_END_ICON = "android.progressEndIcon"
    private const val EXTRA_CALL_TYPE = "android.callType"
    private const val EXTRA_CALL_PERSON = "android.callPerson"
    private const val EXTRA_ANSWER_INTENT = "android.answerIntent"
    private const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    private const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"
    private const val EXTRA_APP_INFO = "android.appInfo"

    // The keys ProgressStyle uses inside each segment and point bundle.
    private const val SEGMENT_LENGTH = "length"
    private const val POINT_POSITION = "position"
    private const val ELEMENT_COLOR = "colorInt"
    private const val MESSAGE_TEXT = "text"
    private const val MESSAGE_SENDER = "sender_person"

    /**
     * How many segments or points of one bar are kept. The platform draws at most ten segments
     * and four points, so anything near this is already past what it would show.
     */
    private const val MAX_PROGRESS_ELEMENTS = 32

    /**
     * Returns null when the notification cannot be read, for example a bundle that fails to
     * unparcel. [findCode] looks for a one time code in its words, see [otpCodeOf].
     */
    fun extract(sbn: StatusBarNotification, ranking: RankingFacts, findCode: Boolean = false): ExtractedNotification? = try {
        read(sbn, ranking, findCode)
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
                smartReplies = smartReplies(ranking),
            )
        } catch (_: RuntimeException) {
            RankingFacts()
        }
    }

    /**
     * The answers the phone's notification assistant suggests, where it has one (Android 10 on).
     * Read fresh with every ranking and only ever handed to the pop up being built.
     */
    private fun smartReplies(ranking: NotificationListenerService.Ranking): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        return try {
            ranking.smartReplies.asSequence().mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }.take(MAX_REPLIES).toList()
        } catch (_: RuntimeException) {
            emptyList()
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

    private fun read(sbn: StatusBarNotification, ranking: RankingFacts, findCode: Boolean): ExtractedNotification {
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

        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val progressBar = if (template == NotificationFacts.TEMPLATE_PROGRESS) progressBar(extras) else null
        val progressMax = when {
            // The bar is as long as its segments, whatever the app wrote beside them.
            progressBar != null -> progressBar.max
            template == NotificationFacts.TEMPLATE_PROGRESS ->
                extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0).takeIf { it > 0 }
                    ?: NotificationFacts.DEFAULT_PROGRESS_MAX
            else -> extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        }

        val facts = NotificationFacts(
            key = sbn.key,
            packageName = sbn.packageName,
            isOngoing = live,
            isClearable = sbn.isClearable,
            flags = n.flags,
            category = n.category,
            channelId = n.channelId,
            template = template,
            title = callerName ?: extras.text(Notification.EXTRA_TITLE),
            text = extras.text(Notification.EXTRA_TEXT),
            subText = extras.text(Notification.EXTRA_SUB_TEXT),
            bigText = extras.text(Notification.EXTRA_BIG_TEXT),
            conversationTitle = extras.text(Notification.EXTRA_CONVERSATION_TITLE),
            latestMessage = latestMessage(extras),
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0),
            progressMax = progressMax,
            indeterminate = indeterminate,
            progressStyle = progressBar?.style,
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
            hasFullScreenIntent = n.fullScreenIntent != null,
            // Android 14 is the first version that strips the request and leaves this bit behind.
            fullScreenDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                n.flags and NotificationFacts.FLAG_FSI_REQUESTED_BUT_DENIED != 0,
        )
        val parts = NotificationParts(
            postTimeMillis = sbn.postTime,
            smallIcon = n.smallIcon,
            largeIcon = largeIcon(n),
            personIcon = callerIcon ?: if (template == NotificationFacts.TEMPLATE_MESSAGING) senderIcon(extras) else null,
            progressTrackerIcon = if (progressBar != null) extras.icon(EXTRA_PROGRESS_TRACKER_ICON) else null,
            progressStartIcon = if (progressBar != null) extras.icon(EXTRA_PROGRESS_START_ICON) else null,
            progressEndIcon = if (progressBar != null) extras.icon(EXTRA_PROGRESS_END_ICON) else null,
            contentIntent = n.contentIntent,
            actions = actions,
            answerIntent = answer,
            declineIntent = decline,
            hangUpIntent = hangUp,
            buttons = buttons,
            appInfo = extras.parcelable<ApplicationInfo>(EXTRA_APP_INFO),
            reply = replyOf(actions),
            otpCode = if (findCode) otpCodeOf(facts, extras) else null,
        )
        return ExtractedNotification(facts, parts)
    }

    /**
     * A one time code in the notification's words. Not read from one that is ongoing or that
     * reports a state, such as a call, a route or playback, where a number is a time, a
     * distance or a track.
     *
     * The message is read before its title, because the title of a text is often the sender's
     * short number, which would otherwise stand closer to the word "code" than the code does.
     * The title only counts when the message alone holds no code, such as a title that says
     * "Your verification code" above a message that is just the digits.
     */
    private fun otpCodeOf(facts: NotificationFacts, extras: Bundle): OtpCode? {
        if (facts.isOngoing || facts.category in noCodeCategories) return null
        // Read before [clean] cuts the words short for the card, which could cut a code in two.
        val message = listOfNotNull(
            extras.getCharSequence(Notification.EXTRA_TEXT).codeText(),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT).codeText(),
            latestMessageText(extras).codeText(),
        ).distinct()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE).codeText()
        return OtpExtractor.extract(message.joinToString("\n"))
            ?: OtpExtractor.extract((listOfNotNull(title) + message).joinToString("\n"))
    }

    /**
     * Words to look for a code in. Bounded like [clean], but far longer than a card shows, and
     * cut only between words, so no code is ever read half.
     */
    private fun CharSequence?.codeText(): String? {
        val text = this?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.length <= MAX_CODE_TEXT) return text
        return text.take(MAX_CODE_TEXT + 1).substringBeforeLast(' ').trim().takeIf { it.isNotEmpty() }
    }

    @SuppressLint("InlinedApi")
    private val noCodeCategories = setOf(
        Notification.CATEGORY_CALL,
        Notification.CATEGORY_TRANSPORT,
        Notification.CATEGORY_PROGRESS,
        Notification.CATEGORY_NAVIGATION,
        Notification.CATEGORY_ALARM,
        Notification.CATEGORY_STOPWATCH,
        Notification.CATEGORY_SERVICE,
        Notification.CATEGORY_SYSTEM,
        Notification.CATEGORY_STATUS,
        Notification.CATEGORY_WORKOUT,
        Notification.CATEGORY_PROMO,
    )

    /**
     * Buttons that work with one tap. One that wants an answer is read apart, see [replyOf].
     *
     * Only the notification's own visible actions are read. The actions an app adds for a watch
     * or a car, its invisible actions and the actions the phone itself suggests in the ranking
     * are never read: the app did not offer those as buttons on this notification.
     *
     * The app's order is kept, with the buttons it marked as contextual after the others, the
     * way the shade shows them. Each button keeps its place in Notification.actions as its index.
     */
    private fun buttons(actions: List<Notification.Action?>): List<NotificationButton> =
        actions.mapIndexedNotNull { index, action ->
            if (action?.actionIntent == null || !action.remoteInputs.isNullOrEmpty()) return@mapIndexedNotNull null
            val label = action.title.clean() ?: return@mapIndexedNotNull null
            NotificationButton(
                index = index,
                label = label,
                callRole = NotificationCards.guessCallRole(label),
                semantic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) action.semanticAction else NotificationButton.SEMANTIC_NONE,
                contextual = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && action.isContextual,
                hasIcon = action.getIcon() != null,
            )
            // A stable sort: each half keeps the order the app gave it.
        }.sortedBy { it.contextual }

    /**
     * The notification's reply button: the first visible action with a text input that takes
     * typed text or offers ready answers. Any further such action stays unread, as before.
     *
     * An answer travels as an addition to the action's intent. An intent the app made immutable
     * ignores additions, so the answer would vanish without a word: such a button is not used
     * (Android 12 on, where this can be asked).
     */
    internal fun replyOf(actions: List<Notification.Action?>): ReplyFacts? {
        for ((index, action) in actions.withIndex()) {
            val intent = action?.actionIntent ?: continue
            val input = replyInput(action) ?: continue
            val label = action.title.clean() ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && intent.isImmutable) return null
            return ReplyFacts(
                index = index,
                label = label,
                hint = input.label.clean()?.take(MAX_HINT),
                freeForm = input.allowFreeFormInput,
                choiceCount = input.choices?.size ?: 0,
                allowGenerated = action.allowGeneratedReplies,
                editBeforeSend = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    input.editChoicesBeforeSending == RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED,
                semantic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) action.semanticAction else NotificationButton.SEMANTIC_NONE,
                contextual = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && action.isContextual,
            )
        }
        return null
    }

    /** The text input of [action] an answer goes into: one that takes typed text or has ready answers. */
    internal fun replyInput(action: Notification.Action?): RemoteInput? = try {
        action?.remoteInputs?.firstOrNull { it != null && (it.allowFreeFormInput || !it.choices.isNullOrEmpty()) }
    } catch (_: RuntimeException) {
        null
    }

    /**
     * The ready answers the app put on its reply input, as it wrote them. Read when a pop up is
     * drawn and kept nowhere else.
     */
    internal fun replyChoices(action: Notification.Action?): List<String> = try {
        replyInput(action)?.choices?.mapNotNull { it?.toString() }.orEmpty()
    } catch (_: RuntimeException) {
        emptyList()
    }

    private const val MAX_REPLIES = 3
    private const val MAX_HINT = 60

    private fun largeIcon(n: Notification): Icon? {
        n.getLargeIcon()?.let { return it }
        // Apps built against very old SDKs still fill only the bitmap field.
        @Suppress("DEPRECATION")
        return n.largeIcon?.let(Icon::createWithBitmap)
    }

    /** The picture MessagingStyle has of whoever wrote the last message that is not the user's own, which has no sender. */
    private fun senderIcon(extras: Bundle): Icon? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        @Suppress("DEPRECATION")
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        return messages.reversed().firstNotNullOfOrNull { (it as? Bundle)?.parcelable<Person>(MESSAGE_SENDER) }?.icon
    }

    private fun latestMessage(extras: Bundle): String? = latestMessageText(extras).clean()

    private fun latestMessageText(extras: Bundle): CharSequence? {
        @Suppress("DEPRECATION")
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        return (messages.lastOrNull() as? Bundle)?.getCharSequence(MESSAGE_TEXT)
    }

    /** A ProgressStyle bar and its full length, which also counts the segments past the kept ones. */
    private class ProgressBar(val style: ProgressStyleFacts, val max: Int)

    /**
     * Reads what Notification.ProgressStyle wrote into the extras, the way the platform reads it
     * back: segments without a length and points before the start are dropped, and the bar is as
     * long as its segments. Returns null when it cannot be read, which leaves the plain bar.
     */
    private fun progressBar(extras: Bundle): ProgressBar? = try {
        var total = 0L
        val segments = ArrayList<ProgressSegmentFacts>()
        for (bundle in extras.bundles(EXTRA_PROGRESS_SEGMENTS)) {
            val length = bundle.int(SEGMENT_LENGTH)
            if (length <= 0) continue
            total += length
            if (segments.size < MAX_PROGRESS_ELEMENTS) segments += ProgressSegmentFacts(length, bundle.int(ELEMENT_COLOR))
        }
        val points = ArrayList<ProgressPointFacts>()
        for (bundle in extras.bundles(EXTRA_PROGRESS_POINTS)) {
            val position = bundle.int(POINT_POSITION, -1)
            if (position < 0) continue
            points += ProgressPointFacts(position, bundle.int(ELEMENT_COLOR))
            if (points.size == MAX_PROGRESS_ELEMENTS) break
        }
        // A total past what an int holds is the platform's cue to draw an undivided bar.
        val fits = total in 1L..Int.MAX_VALUE
        ProgressBar(
            style = ProgressStyleFacts(
                segments = if (fits) segments else emptyList(),
                points = points,
                styledByProgress = extras.getBoolean(EXTRA_STYLED_BY_PROGRESS, true),
            ),
            max = if (fits) total.toInt() else NotificationFacts.DEFAULT_PROGRESS_MAX,
        )
    } catch (_: RuntimeException) {
        null
    }

    /** The bundles of a list extra. Anything that is not a list of bundles reads as empty. */
    private fun Bundle.bundles(key: String): List<Bundle> {
        @Suppress("DEPRECATION")
        return (get(key) as? List<*>)?.filterIsInstance<Bundle>().orEmpty()
    }

    /** An int that is only believed when the value really is one. */
    private fun Bundle.int(key: String, missing: Int = 0): Int {
        @Suppress("DEPRECATION")
        return get(key) as? Int ?: missing
    }

    /** An icon the card can do without, so one that cannot be read is simply absent. */
    private fun Bundle.icon(key: String): Icon? = try {
        parcelable<Icon>(key)
    } catch (_: RuntimeException) {
        null
    }

    private fun Bundle.text(key: String): String? = getCharSequence(key).clean()

    /** Bounded, so a pathological notification cannot make the Island hold megabytes of text. */
    private fun CharSequence?.clean(): String? =
        this?.toString()?.trim()?.take(MAX_TEXT)?.takeIf { it.isNotEmpty() }

    @Suppress("DEPRECATION")
    private inline fun <reified T : android.os.Parcelable> Bundle.parcelable(key: String): T? = get(key) as? T
}
