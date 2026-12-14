package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot

/** Resolves a snapshot to the layout the renderer should animate towards. */
object IslandLayouts {

    /** The content the pill or card is showing for this snapshot, or null when idle. */
    fun primaryContent(snapshot: IslandSnapshot): IslandContent? = when (snapshot.presentation) {
        IslandPresentation.ALERT -> snapshot.alert?.content
        IslandPresentation.IDLE -> null
        else -> snapshot.selected?.content
    }

    fun target(snapshot: IslandSnapshot, display: DisplaySpec, settings: IslandSettings): IslandLayout {
        val request = IslandSizing.request(
            mode = snapshot.presentation,
            content = primaryContent(snapshot),
            bubbleCount = snapshot.bubbleIds.size,
        )
        val tuning = GeometryTuning.from(settings).let { tuning ->
            // With everything swiped away the resting pill stays up as the place to pull it back from.
            if (snapshot.idleBecauseHidden) tuning.copy(showIdlePill = true) else tuning
        }
        return IslandGeometry.layout(display, tuning, request)
    }

    /** Where the Island rests when nothing is shown; entrances grow out of this rectangle. */
    fun home(display: DisplaySpec, settings: IslandSettings): IslandLayout =
        IslandGeometry.layout(display, GeometryTuning.from(settings), LayoutRequest(IslandPresentation.IDLE))
}
