package dev.luinbytes.dynamicisland.core

/** The title a hidden activity gets when not even its app has a name. */
const val PRIVATE_TITLE = "Notification"

/** What the glance calls an event whose title may not show, as in "Event at 10:30". */
const val PRIVATE_EVENT_TITLE = "Event"

/** The icon, or where it is a picture such as the sender's photo, a phone for a call and the app's logo for the rest. */
val IslandContent.iconWithoutPicture: IslandIcon
    get() = when {
        icon !is IslandIcon.Image -> icon
        template == IslandTemplate.CALL -> IslandIcon.Glyph(IslandGlyph.PHONE)
        else -> details?.appIcon?.takeUnless { it is IslandIcon.Image } ?: IslandIcon.Glyph(IslandGlyph.APP)
    }

/**
 * What may be shown on a locked device: who it is from, and nothing about what it says. The
 * result is small enough that the Island draws it as a widened pill instead of a card. A call
 * is the exception: it loses the caller's name, words and photo and keeps its buttons.
 */
fun IslandContent.redactedForLock(): IslandContent = copy(
    title = appLabel?.takeIf { it.isNotBlank() } ?: PRIVATE_TITLE,
    subtitle = null,
    // The name is now the title; showing it again as a caption would just repeat it.
    appLabel = null,
    artwork = null,
    // A call keeps Decline, Answer and Hang up: they say nothing about who is calling, and a
    // call that cannot be answered from where it is shown is no use to anyone.
    actions = if (template == IslandTemplate.CALL) actions.filterNot { it.needsUnlock } else emptyList(),
    progress = null,
    // A contact photo or a picture preview is as private as the text.
    icon = iconWithoutPicture,
    accessory = when (accessory) {
        is IslandAccessory.Waveform, is IslandAccessory.Glyph -> accessory
        else -> IslandAccessory.None
    },
    details = null,
    output = null,
    level = null,
    reply = null,
    pillLabel = null,
    unread = emptyList(),
)

/**
 * The content as it may be drawn right now. This is the one place that decides it, so what is
 * planned and what is drawn cannot differ.
 *
 * Unlocked, everything shows. Locked with private text, only who it is from. Locked with text
 * that is public anyway, the card stays but loses what a stranger holding the phone should not
 * be able to do: any control that would need the phone unlocked, the level, and the reply. The
 * rows of the unread stack each follow the same rule, as the pop ups they stand for would. The
 * glance keeps its date and batteries, the switches that work locked with their controls and,
 * when its event is private, only the time of it.
 */
fun IslandContent.forDisplay(locked: Boolean): IslandContent = when {
    !locked -> this
    glance != null -> copy(glance = glance.forLock(), actions = actions.filterNot { it.needsUnlock })
    sensitive -> redactedForLock()
    level == null && reply == null && output?.needsUnlock != true && actions.none { it.needsUnlock } && unread.isEmpty() -> this
    else -> copy(
        output = output?.takeUnless { it.needsUnlock },
        actions = actions.filterNot { it.needsUnlock },
        level = null,
        reply = null,
        unread = unread.map { it.copy(content = it.content.forDisplay(locked = true)) },
    )
}

private fun IslandGlance.forLock(): IslandGlance = copy(
    event = event?.let { if (it.private) it.copy(title = PRIVATE_EVENT_TITLE) else it },
    status = status?.copy(panel = status.panel?.forLock()),
)

/** Names of networks and devices, and the way into Settings, wait for the unlock, as in Android's own Quick Settings. */
private fun IslandGlance.Panel.forLock(): IslandGlance.Panel =
    if (needsUnlock) copy(controls = IslandGlance.Controls.Rows(hint = UNLOCK_TO_SEE), value = null, settings = null) else copy(settings = null)

internal const val UNLOCK_TO_SEE = "Unlock to see"
