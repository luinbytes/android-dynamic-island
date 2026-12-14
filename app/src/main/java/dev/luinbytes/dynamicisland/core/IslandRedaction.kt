package dev.luinbytes.dynamicisland.core

/** The title a hidden activity gets when not even its app has a name. */
const val PRIVATE_TITLE = "Notification"

/**
 * What may be shown on a locked device: who it is from, and nothing about what it says. The
 * result is small enough that the Island draws it as a widened pill instead of a card.
 */
fun IslandContent.redactedForLock(): IslandContent = copy(
    title = appLabel?.takeIf { it.isNotBlank() } ?: PRIVATE_TITLE,
    subtitle = null,
    // The name is now the title; showing it again as a caption would just repeat it.
    appLabel = null,
    artwork = null,
    actions = emptyList(),
    progress = null,
    // A contact photo or a picture preview is as private as the text.
    icon = when {
        icon !is IslandIcon.Image -> icon
        else -> details?.appIcon?.takeUnless { it is IslandIcon.Image } ?: IslandIcon.Glyph(IslandGlyph.APP)
    },
    accessory = when (accessory) {
        is IslandAccessory.Waveform, is IslandAccessory.Glyph -> accessory
        else -> IslandAccessory.None
    },
    details = null,
)

/** The content as it may be drawn right now. */
fun IslandContent.forDisplay(locked: Boolean): IslandContent =
    if (locked && sensitive) redactedForLock() else this
