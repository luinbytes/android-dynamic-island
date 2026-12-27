package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import android.graphics.Bitmap
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandChronometer
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandReply
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.redactedForLock
import kotlin.math.pow

/** Turns a notification's facts into what the Island draws. No platform calls, no state. */
object NotificationCards {
    const val ACTION_ANSWER = "answer"
    const val ACTION_DECLINE = "decline"
    const val ACTION_HANG_UP = "hangup"
    const val ACTION_PREFIX = "action:"

    /** The Copy button of a pop up with a one time code. Not one of the app's own buttons. */
    const val ACTION_COPY_CODE = "copy-code"

    private const val MAX_LIVE_ACTIONS = 3
    private const val MAX_CALL_ACTIONS = 2

    /** How many of the phone app's own extra buttons a call card shows beside Hang up. */
    private const val MAX_CALL_CONTROLS = 2

    /** The most buttons the card of a call has. */
    private const val MAX_CALL_BUTTONS = 3

    /** What the card of the phone's screen recorder is called. */
    const val RECORDING_TITLE = "Recording"

    // Notification.ProgressStyle draws no more than this, however much the app lists.
    private const val MAX_PROGRESS_SEGMENTS = 10
    private const val MAX_PROGRESS_POINTS = 4

    /** Dark enough that text in this colour would be hard to read on the black Island. */
    private const val MIN_LUMINANCE = 0.22

    /**
     * @param images the notification's pictures, as far as they are loaded
     * @param chronometerBase the notification's time as an elapsedRealtime instant, when it
     * shows a chronometer
     * @param lockScreen what the lock screen allows right now. It decides whether the card is
     * marked sensitive, and while the device is locked a sensitive card is built without its
     * [IslandDetails], so nothing private is even handed to the renderer.
     */
    fun activity(
        decision: NotificationAdmission.Decision.Activity,
        facts: NotificationFacts,
        parts: NotificationParts,
        appLabel: String?,
        images: NotificationImages,
        chronometerBase: Long?,
        lockScreen: LockScreenFacts = LockScreenFacts(),
    ): IslandContent = when {
        decision.recorder -> recording(parts, chronometerBase)
        decision.kind == IslandSourceKind.CALL -> call(facts, parts, appLabel, images.main, chronometerBase, lockScreen)
        else -> live(decision, facts, parts, appLabel, images, chronometerBase, lockScreen)
    }

    /**
     * A message pop up. One with a one time code ([NotificationParts.otpCode]) also shows the
     * code beside the camera and a Copy button, already at a glance, and is private whatever
     * its app says: on a locked phone neither the code nor the button is shown.
     *
     * @param image the sender's photo, when the notification is a conversation and it is loaded
     */
    fun popUp(
        facts: NotificationFacts,
        parts: NotificationParts,
        appLabel: String?,
        image: Bitmap?,
        lockScreen: LockScreenFacts = LockScreenFacts(),
    ): IslandContent {
        val sensitive = isSensitive(facts, parts, lockScreen)
        val subtitle = facts.alertText
        val code = parts.otpCode
        return IslandContent(
            template = IslandTemplate.MESSAGE,
            icon = when {
                image != null -> IslandIcon.Image(image, circular = true)
                else -> appIcon(facts, parts)
            },
            accent = readableOnBlack(facts.color),
            title = facts.alertTitle ?: appLabel ?: facts.packageName,
            subtitle = subtitle,
            appLabel = appLabel,
            accessory = code?.let { IslandAccessory.Label(it.shown, keep = true) } ?: IslandAccessory.None,
            actions = listOfNotNull(code?.let { copyButton("Copy", IslandGlyph.COPY) }),
            sensitive = sensitive,
            canOpen = true,
            details = if (lockScreen.locked && sensitive) {
                null
            } else {
                IslandDetails(
                    appIcon = appIcon(facts, parts),
                    headerText = facts.subText.orNullIfBlank().takeIf { it != subtitle },
                    longText = facts.bigText.orNullIfBlank(),
                    postedAtMillis = parts.postTimeMillis.takeIf { it > 0L },
                )
            },
        )
    }

    /**
     * A notification as a row of the notifications card: its pop up, with the app's own icon, as the
     * status bar shows it, and not the one it draws for this notification.
     *
     * On a locked phone the row follows the phone's own lock screen, see [hiddenOnLockScreen], and
     * not the stricter rule of the pop ups: the card stands in for the list that lock screen shows
     * in full. One whose words are hidden is redacted here already, so nothing it says is handed
     * to the renderer.
     */
    fun listed(facts: NotificationFacts, parts: NotificationParts, appLabel: String?, image: Bitmap?, lockScreen: LockScreenFacts): IslandContent {
        val app = IslandIcon.App(facts.packageName)
        if (lockScreen.locked && hiddenOnLockScreen(facts, parts, lockScreen)) {
            // Redacted once more as it is drawn, which takes the name from the label.
            return popUp(facts, parts, appLabel, image, lockScreen).redactedForLock().copy(icon = app, appLabel = appLabel)
        }
        val said = popUp(facts, parts, appLabel, image, lockScreen.copy(locked = false))
        return said.copy(
            // A row's buttons are its answers, see [answers], and the shade decides which row has them.
            actions = emptyList(),
            icon = said.icon as? IslandIcon.Image ?: app,
            details = said.details?.copy(appIcon = app),
            sensitive = said.sensitive && !lockScreen.locked,
        )
    }

    /**
     * Whether the phone's own lock screen hides what this notification says: it carries a one
     * time code, the user chose to hide this notification's channel there, or chose to hide
     * sensitive content and the app did not mark it public. An app's own "private" is Android's
     * default and hides nothing where the phone shows all content.
     *
     * What has its words hidden is not cleared from a locked phone either, as on Android's lock
     * screen: nobody clears a message they were not let to read.
     */
    fun hiddenOnLockScreen(facts: NotificationFacts, parts: NotificationParts, lockScreen: LockScreenFacts): Boolean =
        parts.otpCode != null ||
            facts.lockscreenVisibilityOverride == Notification.VISIBILITY_PRIVATE ||
            (lockScreen.hidesPrivateContent && facts.effectiveVisibility != Notification.VISIBILITY_PUBLIC)

    private fun copyButton(label: String, glyph: IslandGlyph) =
        IslandAction(ACTION_COPY_CODE, label, glyph, IslandActionRole.PRIMARY, needsUnlock = true)

    /** [content], a pop up with a code, once the code is on the clipboard: its Copy button says so. */
    fun copied(content: IslandContent): IslandContent = content.copy(
        actions = content.actions.map { if (it.id == ACTION_COPY_CODE) copyButton("Copied", IslandGlyph.CHECK) else it },
    )

    /** [content] with its code and Copy taken off, for when "Copy codes from pop ups" is switched off. */
    fun withoutCode(content: IslandContent): IslandContent = content.copy(
        actions = content.actions.filterNot { it.id == ACTION_COPY_CODE },
        accessory = content.accessory.takeUnless { it is IslandAccessory.Label && it.keep } ?: IslandAccessory.None,
    )

    /**
     * What [glance], a pop up made by [popUp], shows once it is pulled open: the same card with
     * the notification's buttons after its own, and room for its text to run on. Null when there
     * is neither text nor a button to add, and on a locked device that must not show the text.
     *
     * A notification that takes an answer also gets its [IslandContent.reply], see [replyOf],
     * and its Reply button stands among the others at the place the app gave it. That button is
     * only drawn where the app takes typed text: an app that takes nothing but its own ready
     * answers is answered through those.
     */
    fun popUpDetail(
        glance: IslandContent,
        parts: NotificationParts,
        lockScreen: LockScreenFacts = LockScreenFacts(),
        replies: ReplyOptions = ReplyOptions(),
    ): IslandContent? {
        if (lockScreen.locked && glance.sensitive) return null
        val packageName = glance.details?.appIcon.packageName()
        val facts = parts.reply?.takeIf { replies.enabled }
        val replyButton = facts?.takeIf { it.freeForm }?.let {
            Triple(it.contextual, it.index, IslandAction(id = ACTION_PREFIX + it.index, label = it.label, glyph = IslandGlyph.REPLY))
        }
        val appActions = (parts.buttons.map { Triple(it.contextual, it.index, actionOf(it, parts, packageName)) } + listOfNotNull(replyButton))
            // The app's order, with the buttons it marked as fitting the moment after the others.
            .sortedWith(compareBy({ it.first }, { it.second }))
            .map { it.third }
        val actions = (glance.actions + appActions).take(MAX_LIVE_ACTIONS)
        val reply = replyOf(parts, lockScreen, replies)
        if (actions.isEmpty() && reply?.suggestions.isNullOrEmpty() && glance.subtitle.isNullOrBlank() && glance.details?.longText == null) {
            return null
        }
        return glance.copy(actions = actions, reply = reply)
    }

    /**
     * What decides whether a pop up offers answers.
     *
     * @param enabled the user's "Reply from pop ups" switch
     * @param phoneSuggestions the user's "Show the phone's suggested replies" switch
     * @param smartReplies what the phone's notification assistant suggests for this very post
     */
    class ReplyOptions(
        val enabled: Boolean = true,
        val phoneSuggestions: Boolean = true,
        val smartReplies: List<String> = emptyList(),
        /** The phone was locked when the message arrived: it carries no answers, whatever the card is built for. */
        val arrivedLocked: Boolean = false,
    )

    /**
     * The answers a pulled open pop up offers, or null when it offers none.
     *
     * - Never on a locked phone, private or not: an answer is sent in the user's name.
     * - Never with the switch off, or for a notification without a usable reply button.
     * - The app's own ready answers come first, as the app wrote them. The phone's suggestions
     *   follow, only when the app allows generated replies on that button and the user left
     *   the second switch on.
     * - Short ones only ([MAX_SUGGESTION_CHARS]), each once, at most [MAX_SUGGESTIONS].
     * - An app that asks for a ready answer to be edited before it is sent has its answers
     *   shown only where it also takes typed text: a tap then puts the answer into the reply
     *   field to be changed, and never sends it. Without typed text there is no field, and it
     *   gets no ready answers.
     */
    internal fun replyOf(parts: NotificationParts, lockScreen: LockScreenFacts, replies: ReplyOptions): IslandReply? {
        val facts = parts.reply ?: return null
        if (lockScreen.locked || replies.arrivedLocked || !replies.enabled) return null
        var ownShown = 0
        val suggestions = if (facts.editBeforeSend && !facts.freeForm) {
            emptyList()
        } else {
            val usable = { answers: List<String> ->
                answers.map { it.trim() }.filter { it.isNotEmpty() && it.length <= MAX_SUGGESTION_CHARS && '\n' !in it }
            }
            val own = usable(NotificationExtractor.replyChoices(parts.actions.getOrNull(facts.index))).distinct()
            val phone = if (facts.allowGenerated && replies.phoneSuggestions) usable(replies.smartReplies) else emptyList()
            ownShown = own.size.coerceAtMost(MAX_SUGGESTIONS)
            (own + phone).distinct().take(MAX_SUGGESTIONS)
        }
        // Nothing to type into yet and nothing to tap: no reply at all.
        if (!facts.freeForm && suggestions.isEmpty()) return null
        return IslandReply(
            actionId = ACTION_PREFIX + facts.index,
            hint = facts.hint,
            freeForm = facts.freeForm,
            suggestions = suggestions,
            editBeforeSend = facts.editBeforeSend,
            // So the phone's can be taken off again when their switch is turned off.
            fromPhone = suggestions.size - ownShown,
        )
    }

    /**
     * The same answers as buttons on a row of the notifications card, the app's Reply button first
     * where it takes typed text. Ready answers that want editing first are left to the pop up,
     * which has the field for it.
     */
    internal fun answers(parts: NotificationParts, lockScreen: LockScreenFacts, replies: ReplyOptions): List<NotificationShade.Answer> {
        val reply = replyOf(parts, lockScreen, replies) ?: return emptyList()
        return listOfNotNull(parts.reply?.takeIf { reply.freeForm }?.let { NotificationShade.Answer(it.label, ready = false) }) +
            reply.suggestions.filterNot { reply.editBeforeSend }.map { NotificationShade.Answer(it, ready = true) }
    }

    /** The most ready answers a pop up offers. */
    const val MAX_SUGGESTIONS = 3

    /** A ready answer longer than this is a sentence to read, not a button to tap. */
    const val MAX_SUGGESTION_CHARS = 40

    private fun call(
        facts: NotificationFacts,
        parts: NotificationParts,
        appLabel: String?,
        image: Bitmap?,
        chronometerBase: Long?,
        lockScreen: LockScreenFacts,
    ): IslandContent = IslandContent(
        template = IslandTemplate.CALL,
        icon = if (image != null) IslandIcon.Image(image, circular = true) else IslandIcon.Glyph(IslandGlyph.PHONE),
        accent = IslandPalette.CALL,
        title = facts.title.orNullIfBlank() ?: appLabel ?: facts.packageName,
        subtitle = facts.text.orNullIfBlank(),
        appLabel = appLabel,
        accessory = if (chronometerBase != null && !facts.chronometerCountDown) {
            IslandAccessory.Stopwatch(chronometerBase)
        } else {
            IslandAccessory.Glyph(IslandGlyph.PHONE)
        },
        actions = callActions(facts, parts),
        // Who is calling is as private as any other notification's words: where the app or the
        // user keeps it off the lock screen, a locked phone shows the app's name and the call's
        // buttons, and not the caller. See [redactedForLock], which keeps a call's buttons.
        sensitive = isSensitive(facts, lockScreen),
        canOpen = facts.hasContentIntent,
    )

    /**
     * The phone's own screen recorder while it records: a red dot, how long it has been going
     * and the recorder's own stop button. None of the notification's words are shown, so there
     * is nothing private in it. Tapping the card does nothing: the only control is the button.
     *
     * Nothing is made up. The button is there only when the notification has exactly one, which
     * on the recorder is the one that stops it; with none, or with several that cannot be told
     * apart without reading their labels, the card has no button.
     */
    private fun recording(parts: NotificationParts, chronometerBase: Long?): IslandContent = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.RECORD),
        accent = IslandPalette.DANGER,
        title = RECORDING_TITLE,
        accessory = if (chronometerBase != null) IslandAccessory.Stopwatch(chronometerBase) else IslandAccessory.Glyph(IslandGlyph.RECORD),
        actions = listOfNotNull(parts.buttons.singleOrNull()?.let { IslandAction(actionId(it), it.label) }),
        sensitive = false,
        canOpen = false,
    )

    /**
     * The buttons of a call card. While it rings: Decline and Answer, and nothing else. Once it
     * is answered: Hang up at the trailing edge, and before it up to [MAX_CALL_CONTROLS] of the
     * buttons the phone app itself put on its call notification, such as Speaker and Mute.
     * Those do exactly what the notification's buttons do. A phone app that offers only Hang up
     * gets only Hang up.
     */
    private fun callActions(facts: NotificationFacts, parts: NotificationParts): List<IslandAction> {
        val styled = buildList {
            if (parts.declineIntent != null) {
                add(IslandAction(ACTION_DECLINE, "Decline", IslandGlyph.PHONE_END, IslandActionRole.DESTRUCTIVE))
            }
            if (parts.hangUpIntent != null) {
                add(IslandAction(ACTION_HANG_UP, "Hang up", IslandGlyph.PHONE_END, IslandActionRole.DESTRUCTIVE))
            }
            if (parts.answerIntent != null) {
                add(IslandAction(ACTION_ANSWER, "Answer", IslandGlyph.PHONE, IslandActionRole.POSITIVE))
            }
        }
        if (styled.isNotEmpty()) {
            if (facts.isRinging) return styled
            return callControls(parts, facts.packageName).take(MAX_CALL_CONTROLS) + styled
        }
        // No CallStyle: which button answers and which one ends is a guess from its label.
        val guessed = parts.buttons.filter { it.callRole != CallActionRole.OTHER }
        if (facts.isRinging || guessed.any { it.callRole == CallActionRole.ANSWER }) {
            return guessed.take(MAX_CALL_ACTIONS).map(::guessedCallAction)
        }
        val end = guessed.take(1).map(::guessedCallAction)
        return callControls(parts, facts.packageName).take(MAX_CALL_BUTTONS - end.size) + end
    }

    private fun guessedCallAction(button: NotificationButton): IslandAction =
        if (button.callRole == CallActionRole.ANSWER) {
            IslandAction(actionId(button), button.label, IslandGlyph.PHONE, IslandActionRole.POSITIVE)
        } else {
            IslandAction(actionId(button), button.label, IslandGlyph.PHONE_END, IslandActionRole.DESTRUCTIVE)
        }

    /**
     * The phone app's own buttons beside answering and ending, in its order. A button that
     * sends the very intent CallStyle already answers, declines or hangs up with is the same
     * button again under another label, in whatever language, and is left out.
     */
    private fun callControls(parts: NotificationParts, packageName: String): List<IslandAction> =
        parts.buttons.mapNotNull { button ->
            if (button.callRole != CallActionRole.OTHER) return@mapNotNull null
            val intent = parts.actions.getOrNull(button.index)?.actionIntent
            val styled = intent != null && (intent == parts.hangUpIntent || intent == parts.answerIntent || intent == parts.declineIntent)
            if (styled) null else callControl(button, parts, packageName)
        }

    /**
     * One of the phone app's own call buttons as a round button, which has no room for words.
     * So it is only shown when it can be drawn: with the Island's drawing where the label is an
     * English word it knows (see [guessCallControl]), else with the picture the app put on the
     * button. A button with neither is left off the card, and tapping the card still opens the
     * call screen. The label is kept word for word for screen readers.
     *
     * The button is filled only where its label proves the state: "Unmute" can only be offered
     * while muted, "Resume" only while on hold. Everything else is tonal, and nothing is ever
     * filled because it was pressed: the phone app posts the new state itself.
     */
    internal fun callControl(button: NotificationButton, parts: NotificationParts, packageName: String?): IslandAction? {
        val known = guessCallControl(button.label)
        val picture = if (known == null && button.hasIcon && packageName != null) {
            parts.actions.getOrNull(button.index)?.getIcon()?.let { IslandIcon.Platform(it, packageName) }
        } else {
            null
        }
        if (known == null && picture == null) return null
        return IslandAction(
            id = actionId(button),
            label = button.label,
            glyph = known?.glyph,
            role = if (known?.active == true) IslandActionRole.PRIMARY else IslandActionRole.NORMAL,
            icon = picture,
        )
    }

    /** What a call button is drawn with, and whether its label proves that the state it names is on. */
    internal data class CallControl(val glyph: IslandGlyph, val active: Boolean = false)

    /**
     * Reads a call button's label for the handful of English words every phone app uses. Whole
     * words only. Only a drawing is chosen from it, and the two labels that can only be offered
     * in one state mark that state: "Speaker off" could name the state or the action, so it
     * marks nothing.
     */
    internal fun guessCallControl(label: String): CallControl? {
        val words = label.lowercase().split(NOT_A_LETTER).filter { it.isNotEmpty() }
        fun has(vararg any: String) = any.any { it in words }
        return when {
            has("unmute") -> CallControl(IslandGlyph.MIC_OFF, active = true)
            has("mute") -> CallControl(IslandGlyph.MIC_OFF)
            has("resume") -> CallControl(IslandGlyph.PAUSE, active = true)
            has("hold") -> CallControl(IslandGlyph.PAUSE)
            has("speaker", "speakerphone") -> CallControl(IslandGlyph.SPEAKER)
            has("keypad", "dialpad") || (has("dial") && has("pad")) -> CallControl(IslandGlyph.KEYPAD)
            has("video") -> CallControl(IslandGlyph.VIDEO)
            else -> null
        }
    }

    /**
     * True when the button [actionId] names on [shown] is still the button at that place in
     * [parts]. An app that posts again may put another button there; a press must never reach a
     * button other than the one that was drawn. IDs that do not name a place, such as the three
     * of CallStyle, are always the same button.
     */
    fun isSameButton(shown: IslandContent, actionId: String, parts: NotificationParts): Boolean {
        if (!actionId.startsWith(ACTION_PREFIX)) return true
        val index = actionId.removePrefix(ACTION_PREFIX).toIntOrNull() ?: return false
        val drawn = shown.actions.firstOrNull { it.id == actionId } ?: return false
        val there = parts.buttons.firstOrNull { it.index == index }?.label ?: parts.reply?.takeIf { it.index == index }?.label
        return there == drawn.label
    }

    private fun live(
        decision: NotificationAdmission.Decision.Activity,
        facts: NotificationFacts,
        parts: NotificationParts,
        appLabel: String?,
        images: NotificationImages,
        chronometerBase: Long?,
        lockScreen: LockScreenFacts,
    ): IslandContent {
        val navigation = decision.kind == IslandSourceKind.NAVIGATION
        // Directions lead with what to do and keep the distance for the pill.
        val cue = if (navigation) NavigationCues.parse(facts) else null
        // Something going off: an alarm, or a clock's timer that has run out.
        val goingOff = decision.sticky
        val accent = when {
            navigation -> IslandPalette.NAVIGATION
            goingOff -> IslandPalette.TIMER
            else -> readableOnBlack(facts.color)
        }
        val appIcon = appIcon(facts, parts)
        val progress = progressOf(facts)
        val bigText = facts.bigText.orNullIfBlank()
        val subText = facts.subText.orNullIfBlank()
        val subtitle = if (cue != null) cue.eta else facts.text.orNullIfBlank() ?: bigText ?: subText
        val distance = cue?.distance
        val sensitive = isSensitive(facts, lockScreen)
        // A navigation app's large icon is the next turn, which is what the pill should lead with.
        val turnArrow = images.main.takeIf { navigation }
        return IslandContent(
            template = decision.template,
            icon = if (turnArrow != null) IslandIcon.Image(turnArrow) else appIcon,
            accent = accent,
            title = cue?.instruction ?: facts.title.orNullIfBlank() ?: appLabel ?: facts.packageName,
            subtitle = subtitle,
            appLabel = appLabel,
            accessory = when {
                distance != null -> IslandAccessory.Label(distance)
                !goingOff -> accessoryOf(facts, progress, chronometerBase)
                // How long it has been going off, when the clock app counts that. A bell otherwise.
                // A timer that ran out counts down to a moment that has passed, so the time
                // since that moment is the one that still moves.
                chronometerBase != null -> IslandAccessory.Stopwatch(chronometerBase)
                else -> IslandAccessory.Glyph(IslandGlyph.BELL)
            },
            progress = progress,
            actions = parts.buttons.take(MAX_LIVE_ACTIONS).map {
                if (goingOff) alarmActionOf(it, parts, facts.packageName) else actionOf(it, parts, facts.packageName)
            },
            sensitive = sensitive,
            canOpen = facts.hasContentIntent,
            details = if (lockScreen.locked && sensitive) {
                null
            } else {
                IslandDetails(
                    appIcon = appIcon,
                    // Nothing is said twice: sub text that had to stand in for the text stays there.
                    headerText = subText.takeIf { it != subtitle },
                    // Drawn in place of the subtitle, so it would hide the time of arrival.
                    longText = bigText.takeUnless { navigation },
                    largeIcon = images.main.takeUnless { navigation },
                    chronometer = chronometerBase?.let { IslandChronometer(it, facts.chronometerCountDown && !goingOff) },
                    segmentedProgress = segmentedProgressOf(facts, accent, images),
                )
            },
        )
    }

    /** Sensitive unless the app and the user both allow the content on the lock screen. */
    fun isSensitive(facts: NotificationFacts, lockScreen: LockScreenFacts): Boolean =
        lockScreen.hidesPrivateContent || facts.effectiveVisibility != Notification.VISIBILITY_PUBLIC

    /** A pop up with a one time code is sensitive whatever its app says: the code opens an account. */
    fun isSensitive(facts: NotificationFacts, parts: NotificationParts, lockScreen: LockScreenFacts): Boolean =
        parts.otpCode != null || isSensitive(facts, lockScreen)

    fun progressOf(facts: NotificationFacts): IslandProgress? = when {
        facts.indeterminate -> IslandProgress.Indeterminate
        facts.progressMax > 0 ->
            IslandProgress.Fraction((facts.progress.toFloat() / facts.progressMax).coerceIn(0f, 1f))
        else -> null
    }

    /**
     * A Notification.ProgressStyle bar as the platform would draw it, or null for any other
     * notification. The rules are the platform's own:
     *
     * - The bar is as long as its segments, or 100 when the app listed none.
     * - More than ten segments become one, in their shared colour when they have one.
     * - Points at either end of the bar or outside it are dropped, and only the first four count.
     * - The position is held inside the bar.
     * - An indeterminate bar is one segment in the first segment's colour, with no points.
     *
     * A colour the app left unset becomes [accent]; any other is lifted until it reads on black.
     */
    fun segmentedProgressOf(
        facts: NotificationFacts,
        accent: Int,
        images: NotificationImages = NotificationImages(),
    ): IslandSegmentedProgress? {
        val style = facts.progressStyle ?: return null
        val max = facts.progressMax.takeIf { it > 0 } ?: NotificationFacts.DEFAULT_PROGRESS_MAX
        val colour = { color: Int -> if (color ushr 24 == 0) accent else readableOnBlack(color) }
        val listed = style.segments.filter { it.length > 0 }
        val undivided = { color: Int -> listOf(IslandSegmentedProgress.Segment(max, colour(color))) }
        if (facts.indeterminate) {
            return IslandSegmentedProgress(
                segments = undivided(listed.firstOrNull()?.color ?: 0),
                max = max,
                indeterminate = true,
                styledByProgress = style.styledByProgress,
                trackerIcon = images.progressTracker,
                startIcon = images.progressStart,
                endIcon = images.progressEnd,
            )
        }
        // Segments that do not add up to the bar are not all of them, so they cannot be drawn to scale.
        val drawable = listed.isNotEmpty() &&
            listed.size <= MAX_PROGRESS_SEGMENTS &&
            listed.sumOf { it.length.toLong() } == max.toLong()
        return IslandSegmentedProgress(
            segments = if (drawable) {
                listed.map { IslandSegmentedProgress.Segment(it.length, colour(it.color)) }
            } else {
                val first = listed.firstOrNull()?.color ?: 0
                undivided(if (listed.all { it.color == first }) first else 0)
            },
            points = style.points
                .filter { it.position in 1 until max }
                .take(MAX_PROGRESS_POINTS)
                .map { IslandSegmentedProgress.Point(it.position, colour(it.color)) },
            progress = facts.progress.coerceIn(0, max),
            max = max,
            styledByProgress = style.styledByProgress,
            trackerIcon = images.progressTracker,
            startIcon = images.progressStart,
            endIcon = images.progressEnd,
        )
    }

    /**
     * The compact pill's trailing element, chosen the way Android 16's status bar chip chooses:
     * what the app says is critical, then its running clock, then a ring for its progress.
     */
    fun accessoryOf(facts: NotificationFacts, progress: IslandProgress?, chronometerBase: Long?): IslandAccessory {
        val critical = facts.shortCriticalText.orNullIfBlank()
        return when {
            critical != null -> IslandAccessory.Label(critical)
            chronometerBase != null && facts.chronometerCountDown -> IslandAccessory.Countdown(chronometerBase)
            chronometerBase != null -> IslandAccessory.Stopwatch(chronometerBase)
            progress != null -> IslandAccessory.Ring(progress)
            else -> IslandAccessory.None
        }
    }

    /**
     * Makes a notification colour usable as a foreground on black: opaque, and lifted towards
     * white until it is bright enough to read. An unset colour becomes white.
     */
    fun readableOnBlack(color: Int): Int {
        if (color == 0) return IslandPalette.WHITE
        var r = (color shr 16) and 0xFF
        var g = (color shr 8) and 0xFF
        var b = color and 0xFF
        var steps = 0
        while (luminance(r, g, b) < MIN_LUMINANCE && steps < 16) {
            r += (255 - r + 5) / 6
            g += (255 - g + 5) / 6
            b += (255 - b + 5) / 6
            steps++
        }
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun luminance(color: Int): Double =
        luminance((color shr 16) and 0xFF, (color shr 8) and 0xFF, color and 0xFF)

    private fun luminance(r: Int, g: Int, b: Int): Double =
        0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)

    private fun linear(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    /**
     * Guesses what a button on a call notification does when the app did not use CallStyle. Only
     * the label is used: the "call" semantic action means placing a call, such as "Call back",
     * which is the opposite of answering one.
     */
    fun guessCallRole(label: String): CallActionRole {
        val words = label.lowercase()
        return when {
            END_WORDS.any { it in words } -> CallActionRole.END
            ANSWER_WORDS.any { it in words } -> CallActionRole.ANSWER
            else -> CallActionRole.OTHER
        }
    }

    fun actionId(button: NotificationButton): String = ACTION_PREFIX + button.index

    /**
     * One of the other app's own buttons as the Island shows it: the app's label word for word,
     * and a small drawing where the app said what the button does. Nothing is read out of the
     * label, in any language, so the button is never filled or coloured on a guess: every one is
     * [IslandActionRole.NORMAL].
     *
     * The app's own picture for the button rides along as [IslandAction.icon] for the round
     * buttons that have no room for a label. It needs [packageName], whose resources it comes
     * from, and is left out without one.
     *
     * TODO: Notification.Action has an emphasis hint and a style hint on newer SDKs than the one
     * this is compiled against. Read them here once compileSdk has them, and never through a
     * guessed extras key.
     */
    internal fun actionOf(button: NotificationButton, parts: NotificationParts, packageName: String?): IslandAction {
        val glyph = glyphFor(button.semantic)
        val picture = if (glyph == null && button.hasIcon && packageName != null) {
            parts.actions.getOrNull(button.index)?.getIcon()?.let { IslandIcon.Platform(it, packageName) }
        } else {
            null
        }
        return IslandAction(id = actionId(button), label = button.label, glyph = glyph, icon = picture)
    }

    /**
     * A button of an alarm that is going off. It is the clock app's own button with its own
     * words, like every other. The one that stops the alarm is filled, but only when the app
     * itself says that is what it does; a label is never trusted with that. A label is only
     * read for the small snooze drawing, which changes nothing about how the button ranks.
     */
    internal fun alarmActionOf(button: NotificationButton, parts: NotificationParts, packageName: String?): IslandAction {
        val action = actionOf(button, parts, packageName)
        return when {
            button.semantic == NotificationButton.SEMANTIC_STOP -> action.copy(role = IslandActionRole.PRIMARY)
            action.glyph == null && SNOOZE_WORD in button.label.lowercase() -> action.copy(glyph = IslandGlyph.SNOOZE, icon = null)
            else -> action
        }
    }

    /** The drawing for what the app says a button does. Null for a number that is not known here. */
    internal fun glyphFor(semantic: Int): IslandGlyph? = when (semantic) {
        NotificationButton.SEMANTIC_REPLY -> IslandGlyph.REPLY
        NotificationButton.SEMANTIC_MARK_AS_READ -> IslandGlyph.CHECK
        NotificationButton.SEMANTIC_DELETE -> IslandGlyph.TRASH
        NotificationButton.SEMANTIC_ARCHIVE -> IslandGlyph.ARCHIVE
        // Silencing a conversation or what is playing, not the microphone of a call.
        NotificationButton.SEMANTIC_MUTE -> IslandGlyph.BELL_OFF
        NotificationButton.SEMANTIC_UNMUTE -> IslandGlyph.BELL
        NotificationButton.SEMANTIC_CALL -> IslandGlyph.PHONE
        NotificationButton.SEMANTIC_PLAY -> IslandGlyph.PLAY
        NotificationButton.SEMANTIC_PAUSE -> IslandGlyph.PAUSE
        NotificationButton.SEMANTIC_STOP -> IslandGlyph.CLOSE
        else -> null
    }

    private fun IslandIcon?.packageName(): String? = when (this) {
        is IslandIcon.Platform -> packageName
        is IslandIcon.App -> packageName
        else -> null
    }

    private fun appIcon(facts: NotificationFacts, parts: NotificationParts): IslandIcon =
        parts.smallIcon?.let { IslandIcon.Platform(it, facts.packageName) } ?: IslandIcon.App(facts.packageName)

    private const val SNOOZE_WORD = "snooze"
    private val NOT_A_LETTER = Regex("[^a-z]+")
    private val ANSWER_WORDS = listOf("answer", "accept", "pick up")
    private val END_WORDS = listOf("decline", "reject", "hang up", "end call", "dismiss", "ignore")
}
