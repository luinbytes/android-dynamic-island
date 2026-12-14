package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.IslandLayout

internal enum class StageFamily { COMPACT, EXPANDED, ALERT }

/**
 * What the body is showing: one activity or one pop up, in one size family, with the layout it
 * was resolved against. Two stages with the same [key] are the same thing updating in place;
 * a different key is a different thing and gets a transition.
 */
internal data class Stage(
    val family: StageFamily,
    val id: String,
    /** The activity that buttons and seeking act on. Null for a pop up with no activity behind it. */
    val sourceId: String?,
    val content: IslandContent,
    /** True when [content] had its private details removed for the lock screen. */
    val redacted: Boolean,
    val layout: IslandLayout,
) {
    val key: String get() = "${family.name}:$id"
}

internal const val PRIVATE_TITLE = "Notification"

/** What may be shown on a locked device: who it is from, and nothing about what it says. */
internal fun IslandContent.redactedForLock(): IslandContent = copy(
    title = appLabel?.takeIf { it.isNotBlank() } ?: PRIVATE_TITLE,
    subtitle = null,
    // The name is now the title; showing it again as a caption would just repeat it.
    appLabel = null,
    artwork = null,
    actions = emptyList(),
    progress = null,
    // A contact photo or a picture preview is as private as the text.
    icon = if (icon is IslandIcon.Image) IslandIcon.Glyph(IslandGlyph.APP) else icon,
    accessory = when (accessory) {
        is IslandAccessory.Waveform, is IslandAccessory.Glyph -> accessory
        else -> IslandAccessory.None
    },
)

internal fun IslandContent.forDisplay(locked: Boolean): IslandContent =
    if (locked && sensitive) redactedForLock() else this

internal fun resolveStage(snapshot: IslandSnapshot, target: IslandLayout, locked: Boolean): Stage? {
    if (!target.visible || target.pill.isEmpty) return null
    return when (snapshot.presentation) {
        IslandPresentation.IDLE -> null

        IslandPresentation.ALERT -> snapshot.alert?.let { alert ->
            Stage(
                family = StageFamily.ALERT,
                id = alert.id,
                sourceId = alert.sourceId,
                content = alert.content.forDisplay(locked),
                redacted = locked && alert.content.sensitive,
                layout = target,
            )
        }

        IslandPresentation.COMPACT, IslandPresentation.MULTIPLE, IslandPresentation.EXPANDED -> snapshot.selected?.let { source ->
            Stage(
                family = if (snapshot.presentation == IslandPresentation.EXPANDED) StageFamily.EXPANDED else StageFamily.COMPACT,
                id = source.id,
                sourceId = source.id,
                content = source.content.forDisplay(locked),
                redacted = locked && source.content.sensitive,
                layout = target,
            )
        }
    }
}
