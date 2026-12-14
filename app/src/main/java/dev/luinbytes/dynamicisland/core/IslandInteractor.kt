package dev.luinbytes.dynamicisland.core

import dev.luinbytes.dynamicisland.IslandRuntime

enum class IslandSwipe { LEFT, RIGHT, UP, DOWN }

/**
 * Turns gestures into state changes. The overlay and the in-app preview both call this, so a
 * gesture means the same thing everywhere. Targets are resolved at the moment of the gesture, by
 * source ID, never by slot.
 */
object IslandInteractor {

    /** A tap on the pill, the card background or an alert. */
    fun tap() {
        val snapshot = IslandStateEngine.snapshot
        IslandRuntime.noteInteraction()
        when (snapshot.presentation) {
            IslandPresentation.ALERT -> {
                val alert = snapshot.alert ?: return
                val sourceId = alert.sourceId
                // A card left open under the pop up must not come back over the app being opened.
                if (sourceId != null) IslandStateEngine.collapse()
                IslandStateEngine.dismissAlert(alert.id)
                if (sourceId != null) IslandRuntime.open(sourceId)
            }
            IslandPresentation.EXPANDED -> {
                val id = snapshot.expandedSourceId ?: return
                if (snapshot.sourcesById[id]?.content?.canOpen == true && IslandRuntime.open(id)) {
                    IslandStateEngine.collapse()
                }
            }
            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> {
                val id = snapshot.selectedId ?: return
                when (IslandSettingsStore.settings.tapAction) {
                    IslandTapAction.EXPAND -> expand(id)
                    IslandTapAction.OPEN_APP -> if (!IslandRuntime.open(id)) expand(id)
                }
            }
            IslandPresentation.IDLE -> restoreHidden(snapshot)
        }
    }

    /** Touch and hold: the action that a tap does not do. */
    fun longPress() {
        val snapshot = IslandStateEngine.snapshot
        IslandRuntime.noteInteraction()
        when (snapshot.presentation) {
            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> {
                val id = snapshot.selectedId ?: return
                IslandRuntime.haptic(IslandHaptic.LIGHT)
                when (IslandSettingsStore.settings.tapAction) {
                    IslandTapAction.EXPAND -> if (!IslandRuntime.open(id)) expand(id)
                    IslandTapAction.OPEN_APP -> expand(id)
                }
            }
            IslandPresentation.ALERT -> snapshot.alert?.let { IslandStateEngine.dismissAlert(it.id) }
            else -> Unit
        }
    }

    /** A tap on a detached bubble brings that activity into the pill. */
    fun tapBubble(sourceId: String) {
        IslandRuntime.noteInteraction()
        if (IslandStateEngine.select(sourceId)) IslandRuntime.haptic(IslandHaptic.LIGHT)
    }

    fun swipe(direction: IslandSwipe) {
        val snapshot = IslandStateEngine.snapshot
        IslandRuntime.noteInteraction()
        when (snapshot.presentation) {
            IslandPresentation.ALERT -> snapshot.alert?.let { IslandStateEngine.dismissAlert(it.id) }
            IslandPresentation.EXPANDED -> when (direction) {
                IslandSwipe.UP -> IslandStateEngine.collapse()
                IslandSwipe.LEFT -> IslandStateEngine.cycle(1)
                IslandSwipe.RIGHT -> IslandStateEngine.cycle(-1)
                IslandSwipe.DOWN -> Unit
            }
            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> when (direction) {
                IslandSwipe.LEFT -> if (!IslandStateEngine.cycle(1)) hideSelected(snapshot)
                IslandSwipe.RIGHT -> if (!IslandStateEngine.cycle(-1)) hideSelected(snapshot)
                IslandSwipe.UP -> hideSelected(snapshot)
                IslandSwipe.DOWN -> snapshot.selectedId?.let(::expand)
            }
            IslandPresentation.IDLE -> if (direction == IslandSwipe.DOWN) restoreHidden(snapshot)
        }
    }

    /**
     * A finger went down on the Island ([down] true) or the last one lifted, whatever the gesture
     * turns out to be. Holds the open card open while it is being touched.
     */
    fun touch(down: Boolean) = IslandRuntime.noteTouch(down)

    /** A touch landed outside the Island's window. Closes the open card, also one waiting under a pop up. */
    fun outsideTouch() {
        IslandStateEngine.collapse()
    }

    fun action(sourceId: String, actionId: String): Boolean {
        IslandRuntime.noteInteraction()
        val performed = IslandRuntime.performAction(sourceId, actionId)
        IslandRuntime.haptic(if (performed) IslandHaptic.CONFIRM else IslandHaptic.NONE)
        return performed
    }

    fun seek(sourceId: String, positionMs: Long): Boolean {
        IslandRuntime.noteInteraction()
        return IslandRuntime.seek(sourceId, positionMs)
    }

    private fun expand(sourceId: String) {
        if (IslandStateEngine.setExpanded(sourceId, true)) IslandRuntime.haptic(IslandHaptic.LIGHT)
    }

    /** A tap or pull down on the camera area, while everything is hidden, brings it all back. */
    private fun restoreHidden(snapshot: IslandSnapshot) {
        if (!snapshot.idleBecauseHidden) return
        if (IslandStateEngine.restoreHidden()) IslandRuntime.haptic(IslandHaptic.LIGHT)
    }

    private fun hideSelected(snapshot: IslandSnapshot) {
        val id = snapshot.selectedId ?: return
        if (IslandStateEngine.setHidden(id, true)) IslandRuntime.haptic(IslandHaptic.LIGHT)
    }
}
