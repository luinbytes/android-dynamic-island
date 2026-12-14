package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import android.graphics.Bitmap
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandProgress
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

    /** Dark enough that text in this colour would be hard to read on the black Island. */
    private const val MIN_LUMINANCE = 0.22

    /**
     * @param image the loaded contact photo or content image, when this card uses one
     * @param chronometerBase the notification's time as an elapsedRealtime instant, when it
     * shows a chronometer
     * @param hidePrivateContent the user chose to hide sensitive content on the lock screen, so
     * every card is redacted there whatever its notification declares
     */
    fun activity(
        decision: NotificationAdmission.Decision.Activity,
        facts: NotificationFacts,
        parts: NotificationParts,
        appLabel: String?,
        image: Bitmap?,
        chronometerBase: Long?,
        hidePrivateContent: Boolean = false,
    ): IslandContent =
        if (decision.kind == IslandSourceKind.CALL) {
            call(facts, parts, appLabel, image, chronometerBase)
        } else {
            live(decision, facts, parts, appLabel, image, chronometerBase, hidePrivateContent)
        }

    fun popUp(
        facts: NotificationFacts,
        parts: NotificationParts,
        appLabel: String?,
        image: Bitmap?,
        hidePrivateContent: Boolean = false,
    ): IslandContent =
        IslandContent(
            template = IslandTemplate.MESSAGE,
            icon = when {
                image != null -> IslandIcon.Image(image, circular = true)
                else -> appIcon(facts, parts)
            },
            accent = readableOnBlack(facts.color),
            title = facts.alertTitle ?: appLabel ?: facts.packageName,
            subtitle = facts.alertText,
            appLabel = appLabel,
            sensitive = isSensitive(facts, hidePrivateContent),
            canOpen = true,
        )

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
        image: Bitmap?,
        chronometerBase: Long?,
        hidePrivateContent: Boolean,
    ): IslandContent {
        val progress = progressOf(facts)
        return IslandContent(
            template = decision.template,
            icon = if (image != null) IslandIcon.Image(image) else appIcon(facts, parts),
            accent = if (decision.kind == IslandSourceKind.NAVIGATION) {
                IslandPalette.NAVIGATION
            } else {
                readableOnBlack(facts.color)
            },
            title = facts.title.orNullIfBlank() ?: appLabel ?: facts.packageName,
            subtitle = facts.text.orNullIfBlank() ?: facts.subText.orNullIfBlank(),
            appLabel = appLabel,
            accessory = accessoryOf(facts, progress, chronometerBase),
            progress = progress,
            actions = parts.buttons.take(MAX_LIVE_ACTIONS).map { IslandAction(actionId(it), it.label) },
            sensitive = isSensitive(facts, hidePrivateContent),
            canOpen = facts.hasContentIntent,
        )
    }

    private fun isSensitive(facts: NotificationFacts, hidePrivateContent: Boolean): Boolean =
        hidePrivateContent || facts.effectiveVisibility != Notification.VISIBILITY_PUBLIC

    fun progressOf(facts: NotificationFacts): IslandProgress? = when {
        facts.indeterminate -> IslandProgress.Indeterminate
        facts.progressMax > 0 ->
            IslandProgress.Fraction((facts.progress.toFloat() / facts.progressMax).coerceIn(0f, 1f))
        else -> null
    }

    /** The most specific thing wins: what the app says is critical, then a clock, then a ring. */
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

    private fun appIcon(facts: NotificationFacts, parts: NotificationParts): IslandIcon =
        parts.smallIcon?.let { IslandIcon.Platform(it, facts.packageName) } ?: IslandIcon.App(facts.packageName)

    private val ANSWER_WORDS = listOf("answer", "accept", "pick up")
    private val END_WORDS = listOf("decline", "reject", "hang up", "end call", "dismiss", "ignore")
}
