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
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSegmentedProgress
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import kotlin.math.pow

/** Turns a notification's facts into what the Island draws. No platform calls, no state. */
object NotificationCards {
    const val ACTION_ANSWER = "answer"
    const val ACTION_DECLINE = "decline"
    const val ACTION_HANG_UP = "hangup"
    const val ACTION_PREFIX = "action:"

    private const val MAX_LIVE_ACTIONS = 3
    private const val MAX_CALL_ACTIONS = 2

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
    ): IslandContent =
        if (decision.kind == IslandSourceKind.CALL) {
            call(facts, parts, appLabel, images.main, chronometerBase)
        } else {
            live(decision, facts, parts, appLabel, images, chronometerBase, lockScreen)
        }

    /** @param image the sender's photo, when the notification is a conversation and it is loaded */
    fun popUp(
        facts: NotificationFacts,
        parts: NotificationParts,
        appLabel: String?,
        image: Bitmap?,
        lockScreen: LockScreenFacts = LockScreenFacts(),
    ): IslandContent {
        val sensitive = isSensitive(facts, lockScreen)
        val subtitle = facts.alertText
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
     * What [glance], a pop up made by [popUp], shows once it is pulled open: the same card with
     * the notification's buttons, and room for its text to run on. Null when there is neither
     * text nor a button to add, and on a locked device that must not show the text.
     */
    fun popUpDetail(glance: IslandContent, parts: NotificationParts, lockScreen: LockScreenFacts = LockScreenFacts()): IslandContent? {
        if (lockScreen.locked && glance.sensitive) return null
        val actions = parts.buttons.take(MAX_LIVE_ACTIONS).map { actionOf(it, parts, glance.details?.appIcon.packageName()) }
        if (actions.isEmpty() && glance.subtitle.isNullOrBlank() && glance.details?.longText == null) return null
        return glance.copy(actions = actions)
    }

    private fun call(
        facts: NotificationFacts,
        parts: NotificationParts,
        appLabel: String?,
        image: Bitmap?,
        chronometerBase: Long?,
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
        actions = callActions(parts),
        // The phone's own call screen already shows the caller on a locked device.
        sensitive = false,
        canOpen = facts.hasContentIntent,
    )

    private fun callActions(parts: NotificationParts): List<IslandAction> {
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
        if (styled.isNotEmpty()) return styled
        return parts.buttons.take(MAX_CALL_ACTIONS).map { button ->
            when (button.callRole) {
                CallActionRole.ANSWER ->
                    IslandAction(actionId(button), button.label, IslandGlyph.PHONE, IslandActionRole.POSITIVE)
                CallActionRole.END ->
                    IslandAction(actionId(button), button.label, IslandGlyph.PHONE_END, IslandActionRole.DESTRUCTIVE)
                CallActionRole.OTHER -> IslandAction(actionId(button), button.label)
            }
        }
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
        val subtitle = facts.text.orNullIfBlank() ?: bigText ?: subText
        val sensitive = isSensitive(facts, lockScreen)
        // A navigation app's large icon is the next turn, which is what the pill should lead with.
        val turnArrow = images.main.takeIf { navigation }
        return IslandContent(
            template = decision.template,
            icon = if (turnArrow != null) IslandIcon.Image(turnArrow) else appIcon,
            accent = accent,
            title = facts.title.orNullIfBlank() ?: appLabel ?: facts.packageName,
            subtitle = subtitle,
            appLabel = appLabel,
            accessory = when {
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
                    longText = bigText,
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
    private val ANSWER_WORDS = listOf("answer", "accept", "pick up")
    private val END_WORDS = listOf("decline", "reject", "hang up", "end call", "dismiss", "ignore")
}
