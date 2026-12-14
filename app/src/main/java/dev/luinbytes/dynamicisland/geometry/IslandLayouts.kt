package dev.luinbytes.dynamicisland.geometry

import android.os.SystemClock
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.forDisplay

/** Resolves a snapshot to the layout the renderer should animate towards. */
object IslandLayouts {

    /**
     * The content the pill or card is showing for this snapshot, or null when idle. On a [locked]
     * device this is the redacted content, which is also what the layout is sized for.
     */
    fun primaryContent(snapshot: IslandSnapshot, locked: Boolean = false): IslandContent? = when (snapshot.presentation) {
        IslandPresentation.ALERT -> snapshot.alert?.content
        IslandPresentation.IDLE -> null
        else -> snapshot.selected?.content
    }?.forDisplay(locked)

    /**
     * @param locked whether the device is locked. Pass the same value the scene is given: a
     * redacted card is a different size from the full one.
     */
    fun target(
        snapshot: IslandSnapshot,
        display: DisplaySpec,
        settings: IslandSettings,
        locked: Boolean = false,
        nowElapsedRealtime: Long = SystemClock.elapsedRealtime(),
    ): IslandLayout {
        val tuning = GeometryTuning.from(settings).let { tuning ->
            // With everything swiped away the resting pill stays up as the place to pull it back from.
            if (snapshot.idleBecauseHidden) tuning.copy(showIdlePill = true) else tuning
        }
        val mode = snapshot.presentation
        val content = primaryContent(snapshot, locked)
        val card = mode == IslandPresentation.EXPANDED || mode == IslandPresentation.ALERT
        val request = IslandSizing.request(
            mode = mode,
            content = content,
            bubbleCount = snapshot.bubbleIds.size,
            bodyWidthDp = if (card) IslandGeometry.cardBodyWidthDp(display, tuning, mode) else 0f,
            fontScale = display.fontScale,
            redacted = locked && content?.sensitive == true,
            nowElapsedRealtime = nowElapsedRealtime,
        )
        return IslandGeometry.layout(display, tuning, request)
    }

    /** Where the Island rests when nothing is shown; entrances grow out of this rectangle. */
    fun home(display: DisplaySpec, settings: IslandSettings): IslandLayout =
        IslandGeometry.layout(display, GeometryTuning.from(settings), LayoutRequest(IslandPresentation.IDLE))
}
