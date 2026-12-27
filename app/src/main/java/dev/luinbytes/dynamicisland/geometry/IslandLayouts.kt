package dev.luinbytes.dynamicisland.geometry

import android.os.SystemClock
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.core.iconWithoutPicture
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.StatusBarPlan

/** Resolves a snapshot to the layout the renderer should animate towards. */
object IslandLayouts {

    /**
     * The content the pill or card is showing for this snapshot, or null when idle. On a [locked]
     * device this is the redacted content, which is also what the layout is sized for.
     */
    fun primaryContent(snapshot: IslandSnapshot, locked: Boolean = false): IslandContent? = when (snapshot.presentation) {
        IslandPresentation.ALERT -> snapshot.alertContent
        IslandPresentation.IDLE -> null
        else -> snapshot.selected?.content
    }?.forDisplay(locked)

    /**
     * @param locked whether the device is locked. Pass the same value the scene is given: a
     * redacted card is a different size from the full one.
     * @param status the phone's status bar for the Island to carry, or null while the phone shows its own. Cards and pop ups do without it.
     */
    fun target(
        snapshot: IslandSnapshot,
        display: DisplaySpec,
        settings: IslandSettings,
        locked: Boolean = false,
        nowElapsedRealtime: Long = SystemClock.elapsedRealtime(),
        status: BarFacts? = null,
    ): IslandLayout {
        val tuning = GeometryTuning.from(settings).let { tuning ->
            // With everything swiped away the resting pill stays up as the place to pull it back
            // from, and with the phone's status bar on it there is always something to show.
            if (snapshot.idleBecauseHidden || status != null) tuning.copy(showIdlePill = true) else tuning
        }
        // Beside a side camera there is one shape, whatever is showing: no card and no pop up.
        if (snapshot.presentation != IslandPresentation.IDLE && IslandGeometry.isSlim(display, tuning)) {
            return IslandGeometry.layout(display, tuning, LayoutRequest(IslandPresentation.COMPACT, bubbleCount = 0))
        }
        val mode = snapshot.presentation
        val content = primaryContent(snapshot, locked)
        val card = mode == IslandPresentation.EXPANDED || mode == IslandPresentation.ALERT
        // The pill of a still Island says "5 min" where it said "4:59", and needs the room for it.
        val minutes = settings.motion.still
        val request = IslandSizing.request(
            mode = mode,
            content = content,
            bubbleCount = snapshot.bubbleIds.size,
            bodyWidthDp = if (card) IslandGeometry.cardBodyWidthDp(display, tuning, mode) else 0f,
            fontScale = display.fontScale,
            redacted = locked && content?.sensitive == true,
            nowElapsedRealtime = nowElapsedRealtime,
            opened = snapshot.alertOpened,
            headerWidthDp = if (card) IslandGeometry.cardHeaderWidthDp(display, tuning, mode) else Float.MAX_VALUE,
            headerValueWidthDp = if (card) IslandGeometry.cardHeaderValueWidthDp(display, tuning, mode) else Float.MAX_VALUE,
            bodyRoomDp = if (card) IslandGeometry.cardBodyRoomDp(display, tuning, mode) else Float.MAX_VALUE,
            // Measured, not estimated: a pop up is cut to the width of its longest line.
            measure = if (card) PlatformTextWidth.at(display.density) else TextWidth.Estimate,
            firstBubbleWidthDp = if (card) 0f else firstBubbleWidthDp(snapshot, locked, display.fontScale, nowElapsedRealtime, minutes),
            // Never on a locked phone, whatever the snapshot says: there is no field to lay out there.
            composing = snapshot.composing && !locked,
            minutes = minutes,
            unreadFaces = snapshot.unreadStack?.content?.unread?.size ?: 0,
        )
        return IslandGeometry.layout(display, tuning, request.carrying(status, display))
    }

    /**
     * How wide the first bubble would like to be to show what its activity is doing, in dp, or
     * zero for a circle. It reads the content as it is drawn, so a private activity on a locked
     * phone, whose reading is taken out, stays a circle. A bubble that has to carry the count of
     * the activities that got no place stays a circle too: the count sits where the reading would.
     */
    fun firstBubbleWidthDp(
        snapshot: IslandSnapshot,
        locked: Boolean,
        fontScale: Float,
        nowElapsedRealtime: Long,
        minutes: Boolean = false,
    ): Float {
        val ids = snapshot.bubbleIds
        val first = ids.firstOrNull()?.let(snapshot.sourcesById::get) ?: return 0f
        if (ids.size == 1 && snapshot.queuedCount > 0) return 0f
        return IslandSizing.bubbleCapsuleWidthDp(first.content.forDisplay(locked).accessory, fontScale, nowElapsedRealtime, minutes)
    }

    /**
     * Where a drag can take the Island from this snapshot's [target], worked out with the same
     * display, settings and lock state so the three layouts belong together.
     */
    fun reach(
        snapshot: IslandSnapshot,
        display: DisplaySpec,
        settings: IslandSettings,
        locked: Boolean = false,
        nowElapsedRealtime: Long = SystemClock.elapsedRealtime(),
        status: BarFacts? = null,
    ): IslandReach {
        // The slim capsule answers a tap only: a drag leads nowhere, so there is nowhere to preview.
        if (IslandGeometry.isSlim(display, GeometryTuning.from(settings))) return IslandReach.None
        fun preview(of: IslandSnapshot?): IslandPreview? = of
            ?.let { IslandPreview(it, target(it, display, settings, locked, nowElapsedRealtime, status)) }
            ?.takeIf { it.layout.visible && !it.layout.pill.isEmpty }
        return IslandReach(
            opened = preview(snapshot.pulledOpen(locked)),
            closed = preview(snapshot.pushedClosed()),
        )
    }

    /**
     * True when the Island shows nothing and still answers a finger at the camera: the resting
     * pill that carries the phone's status bar or stands in for what the user hid, or the camera with a glance to pull open
     * ([IslandReach.opened] of an idle snapshot), whether a resting pill is drawn there or not.
     */
    fun restsAnswering(snapshot: IslandSnapshot, target: IslandLayout, reach: IslandReach): Boolean =
        snapshot.presentation == IslandPresentation.IDLE && !target.pill.isEmpty &&
            (((snapshot.idleBecauseHidden || target.status != null) && target.visible) || reach.opened != null)

    /** Where the Island rests when nothing is shown; entrances grow out of this rectangle. */
    fun home(display: DisplaySpec, settings: IslandSettings, status: BarFacts? = null): IslandLayout {
        val tuning = GeometryTuning.from(settings).let { if (status != null) it.copy(showIdlePill = true) else it }
        return IslandGeometry.layout(display, tuning, LayoutRequest(IslandPresentation.IDLE).carrying(status, display))
    }

    private fun LayoutRequest.carrying(status: BarFacts?, display: DisplaySpec): LayoutRequest = when {
        status == null -> this
        mode == IslandPresentation.IDLE -> copy(status = StatusBarPlan.request(status, activity = false, display.fontScale))
        mode == IslandPresentation.COMPACT || mode == IslandPresentation.MULTIPLE ->
            copy(status = StatusBarPlan.request(status, activity = true, display.fontScale))
        else -> this
    }

    /** The apps whose activity or unread messages the Island shows, so the pill does not show them twice. */
    fun shownPackages(snapshot: IslandSnapshot): Set<String> = buildSet {
        val ids = listOfNotNull(snapshot.selected?.id) + snapshot.bubbleIds
        for (id in ids) snapshot.sourcesById[id]?.let { add(it.publisherId) }
        for (row in snapshot.unreadStack?.content?.unread.orEmpty()) when (val icon = row.content.iconWithoutPicture) {
            is IslandIcon.App -> add(icon.packageName)
            is IslandIcon.Platform -> add(icon.packageName)
            else -> Unit
        }
    }
}

/** A snapshot the Island is not showing yet, with the layout it would have. */
data class IslandPreview(val snapshot: IslandSnapshot, val layout: IslandLayout)

/**
 * Where the finger can take the Island before anything has changed, so the body can follow a
 * drag and the host can make room for it.
 *
 * @property opened what a pull down opens, or null when a pull leads nowhere and only stretches
 * @property closed the pill an open card shrinks back to on a swipe up, or null when a swipe up
 * takes what is showing away and the body shrinks towards its resting place instead
 */
data class IslandReach(val opened: IslandPreview? = null, val closed: IslandPreview? = null) {
    companion object {
        val None = IslandReach()
    }
}
